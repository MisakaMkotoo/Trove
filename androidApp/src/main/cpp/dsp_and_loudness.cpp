#include "dsp_and_loudness.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <string>
#include <vector>

namespace tune::player {

Biquad make_bs1770_stage1(int sample_rate) {
    const double fs = std::max(8'000, sample_rate);
    constexpr double f0 = 1681.974450955533;
    constexpr double g_db = 3.999843853973347;
    constexpr double q = 0.7071752369554196;
    const double vh = std::pow(10.0, g_db / 20.0);
    const double vb = std::pow(vh, 0.4996667741545416);
    const double k = std::tan(M_PI * f0 / fs);
    const double a0 = 1.0 + k / q + k * k;
    Biquad b{};
    b.active = true;
    b.b0 = static_cast<float>((vh + vb * k / q + k * k) / a0);
    b.b1 = static_cast<float>(2.0 * (k * k - vh) / a0);
    b.b2 = static_cast<float>((vh - vb * k / q + k * k) / a0);
    b.a1 = static_cast<float>(2.0 * (k * k - 1.0) / a0);
    b.a2 = static_cast<float>((1.0 - k / q + k * k) / a0);
    return b;
}

Biquad make_bs1770_stage2(int sample_rate) {
    const double fs = std::max(8'000, sample_rate);
    constexpr double f0 = 38.13547087602444;
    constexpr double q = 0.5003270373238773;
    const double k = std::tan(M_PI * f0 / fs);
    const double a0 = 1.0 + k / q + k * k;
    Biquad b{};
    b.active = true;
    b.b0 = static_cast<float>(1.0 / a0);
    b.b1 = static_cast<float>(-2.0 / a0);
    b.b2 = static_cast<float>(1.0 / a0);
    b.a1 = static_cast<float>(2.0 * (k * k - 1.0) / a0);
    b.a2 = static_cast<float>((1.0 - k / q + k * k) / a0);
    return b;
}

void LiveLoudnessMeter::init(int sample_rate) {
    stage1 = make_bs1770_stage1(sample_rate);
    stage2 = make_bs1770_stage2(sample_rate);
    block_energy = 0.0;
    block_peak = 0.0f;
    block_frames = 0;
    est_energy = 0.0;
    audible_blocks = 0;
    tracked_peak = 0.0f;
    cached_gain_db = 0.0f;
    cached_gain_linear = 1.0f;
}

void LiveLoudnessMeter::reset_filters() {
    stage1.reset_state();
    stage2.reset_state();
    block_energy = 0.0;
    block_peak = 0.0f;
    block_frames = 0;
}

float LiveLoudnessMeter::process_frame(float raw_l, float raw_r, float target_lufs, bool prevent_clip) {
    float kl = filter_sample(raw_l, stage1.left_z1, stage1.left_z2, stage1);
    kl = filter_sample(kl, stage2.left_z1, stage2.left_z2, stage2);
    float kr = filter_sample(raw_r, stage1.right_z1, stage1.right_z2, stage1);
    kr = filter_sample(kr, stage2.right_z1, stage2.right_z2, stage2);
    block_energy += static_cast<double>(kl) * kl + static_cast<double>(kr) * kr;
    const float frame_peak = std::max(std::abs(raw_l), std::abs(raw_r));
    if (frame_peak > block_peak) block_peak = frame_peak;
    block_frames += 1;
    if (block_frames >= 512) {
        const double mean_sq = block_energy / static_cast<double>(block_frames);
        const double block_lufs = -0.691 + 10.0 * std::log10(std::max(1e-10, mean_sq));
        tracked_peak = std::max(block_peak, tracked_peak * 0.996f);
        if (block_lufs > -55.0) {
            audible_blocks += 1;
            // Fast initial cumulative lock-in (~1s), then very slow (~8.5s) EMA
            // so internal song dynamics (verses vs choruses) remain intact.
            const double alpha = audible_blocks <= 100
                ? (1.0 / static_cast<double>(audible_blocks))
                : (1.0 / 800.0);
            est_energy += alpha * (mean_sq - est_energy);
            const double est_lufs = -0.691 + 10.0 * std::log10(std::max(1e-10, est_energy));
            float gain_db = std::clamp(target_lufs - static_cast<float>(est_lufs), -12.0f, 6.0f);
            if (prevent_clip && tracked_peak > 1e-4f) {
                const float peak_db = 20.0f * std::log10(tracked_peak);
                gain_db = std::min(gain_db, -peak_db - 0.5f);
            }
            if (gain_db != cached_gain_db) {
                cached_gain_db = gain_db;
                cached_gain_linear = std::pow(10.0f, gain_db / 20.0f);
            }
        }
        block_energy = 0.0;
        block_peak = 0.0f;
        block_frames = 0;
    }
    return cached_gain_linear;
}

void configure_eq(PlaybackEngine &engine, const GlobalDspConfig *config) {
    engine.applied_dsp_generation = config == nullptr ? 0 : config->generation;
    constexpr float q = 1.0f;
    for (int i = 0; i < kEqBands; ++i) {
        auto &filter = engine.eq_filters[i];
        filter = Biquad{};
        const float gain = config == nullptr ? 0.0f : config->eq_band_gains_db[i];
        if (gain == 0.0f) continue;
        filter.active = true;
        const float omega = 2.0f * static_cast<float>(M_PI) * kEqFrequenciesHz[i] / static_cast<float>(engine.output_rate);
        const float alpha = std::sin(omega) / (2.0f * q);
        const float a = std::pow(10.0f, gain / 40.0f);
        const float a0 = 1.0f + alpha / a;
        filter.b0 = (1.0f + alpha * a) / a0;
        filter.b1 = (-2.0f * std::cos(omega)) / a0;
        filter.b2 = (1.0f - alpha * a) / a0;
        filter.a1 = (-2.0f * std::cos(omega)) / a0;
        filter.a2 = (1.0f - alpha / a) / a0;
    }
}

bool analyze_loudness_internal(
        int fd,
        CustomIoBridge *custom_io,
        float &out_lufs,
        float &out_true_peak_db,
        std::atomic<bool> *cancel_flag) {
    constexpr int kAnalyzeRate = 48'000;
    constexpr int kSubBlockFrames = 4'800; // 100ms at 48 kHz
    constexpr int64_t kMaxAnalyzeFrames = static_cast<int64_t>(kAnalyzeRate) * 60 * 30; // 30 min safety bound

    AVFormatContext *format = nullptr;
    AVCodecContext *codec = nullptr;
    AVPacket *packet = nullptr;
    AVFrame *frame = nullptr;
    SwrContext *resampler = nullptr;
    std::atomic<bool> local_stopping{false};
    std::atomic<bool> *effective_stop = cancel_flag != nullptr ? cancel_flag : &local_stopping;
    int open_result = -1;

    auto is_cancelled = [&]() -> bool {
        if (effective_stop->load(std::memory_order_acquire)) return true;
        return custom_io != nullptr && is_io_cancelled(custom_io);
    };

    auto cleanup = [&]() {
        swr_free(&resampler);
        av_frame_free(&frame);
        av_packet_free(&packet);
        avcodec_free_context(&codec);
        avformat_close_input(&format);
        free_custom_io(custom_io);
    };

    if (custom_io != nullptr) {
        if (custom_io->stopping == nullptr || cancel_flag != nullptr) {
            custom_io->stopping = effective_stop;
        }
        format = avformat_alloc_context();
        if (format == nullptr) {
            cleanup();
            return false;
        }
        format->pb = custom_io->avio;
        format->flags |= AVFMT_FLAG_CUSTOM_IO;
        format->interrupt_callback.callback = avio_interrupt_cb;
        format->interrupt_callback.opaque = custom_io;
        open_result = avformat_open_input(&format, nullptr, nullptr, nullptr);
    } else {
        const std::string path = "/proc/self/fd/" + std::to_string(fd);
        open_result = avformat_open_input(&format, path.c_str(), nullptr, nullptr);
    }
    if (open_result < 0 || avformat_find_stream_info(format, nullptr) < 0) {
        cleanup();
        return false;
    }
    const int audio_stream = av_find_best_stream(format, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (audio_stream < 0) {
        cleanup();
        return false;
    }
    const AVCodecParameters *parameters = format->streams[audio_stream]->codecpar;
    const AVCodec *decoder = avcodec_find_decoder(parameters->codec_id);
    if (decoder == nullptr) {
        cleanup();
        return false;
    }
    codec = avcodec_alloc_context3(decoder);
    if (codec == nullptr || avcodec_parameters_to_context(codec, parameters) < 0 || avcodec_open2(codec, decoder, nullptr) < 0) {
        cleanup();
        return false;
    }
    AVChannelLayout stereo = AV_CHANNEL_LAYOUT_STEREO;
    if (swr_alloc_set_opts2(&resampler, &stereo, AV_SAMPLE_FMT_FLT, kAnalyzeRate,
            &codec->ch_layout, codec->sample_fmt, codec->sample_rate, 0, nullptr) < 0 ||
            swr_init(resampler) < 0) {
        cleanup();
        return false;
    }
    packet = av_packet_alloc();
    frame = av_frame_alloc();
    if (packet == nullptr || frame == nullptr) {
        cleanup();
        return false;
    }

    Biquad s1 = make_bs1770_stage1(kAnalyzeRate);
    Biquad s2 = make_bs1770_stage2(kAnalyzeRate);

    std::vector<double> sub_block_energies;
    double current_sub_energy = 0.0;
    int current_sub_frames = 0;
    float max_true_peak = 1e-6f;
    float prev1_l = 0.0f, prev2_l = 0.0f, prev3_l = 0.0f;
    float prev1_r = 0.0f, prev2_r = 0.0f, prev3_r = 0.0f;
    int64_t total_frames = 0;
    std::vector<float> pcm;

    auto process_pcm = [&](const float *data, int frames_count) {
        for (int i = 0; i < frames_count; ++i) {
            const float l = data[i * 2];
            const float r = data[i * 2 + 1];
            max_true_peak = std::max(max_true_peak, std::max(std::abs(l), std::abs(r)));
            // 4x Catmull-Rom oversampled inter-sample peak estimation
            if (total_frames >= 3) {
                auto eval_cubic = [](float p0, float p1, float p2, float p3, float t) -> float {
                    const float t2 = t * t;
                    const float t3 = t2 * t;
                    return 0.5f * ((2.0f * p1) +
                        (-p0 + p2) * t +
                        (2.0f * p0 - 5.0f * p1 + 4.0f * p2 - p3) * t2 +
                        (-p0 + 3.0f * p1 - 3.0f * p2 + p3) * t3);
                };
                for (float t : {0.25f, 0.5f, 0.75f}) {
                    max_true_peak = std::max(max_true_peak, std::abs(eval_cubic(prev3_l, prev2_l, prev1_l, l, t)));
                    max_true_peak = std::max(max_true_peak, std::abs(eval_cubic(prev3_r, prev2_r, prev1_r, r, t)));
                }
            }
            prev3_l = prev2_l; prev2_l = prev1_l; prev1_l = l;
            prev3_r = prev2_r; prev2_r = prev1_r; prev1_r = r;

            float kl = filter_sample(l, s1.left_z1, s1.left_z2, s1);
            kl = filter_sample(kl, s2.left_z1, s2.left_z2, s2);
            float kr = filter_sample(r, s1.right_z1, s1.right_z2, s1);
            kr = filter_sample(kr, s2.right_z1, s2.right_z2, s2);
            current_sub_energy += static_cast<double>(kl) * kl + static_cast<double>(kr) * kr;
            current_sub_frames += 1;
            if (current_sub_frames >= kSubBlockFrames) {
                sub_block_energies.push_back(current_sub_energy / static_cast<double>(kSubBlockFrames));
                current_sub_energy = 0.0;
                current_sub_frames = 0;
            }
            total_frames += 1;
        }
    };

    auto drain_codec = [&]() {
        while (!is_cancelled() && avcodec_receive_frame(codec, frame) >= 0) {
            const int out_frames = swr_get_out_samples(resampler, frame->nb_samples);
            pcm.resize(static_cast<size_t>(out_frames) * kOutputChannels);
            uint8_t *out_data[] = {reinterpret_cast<uint8_t *>(pcm.data())};
            const int converted = swr_convert(resampler, out_data, out_frames,
                const_cast<const uint8_t **>(frame->extended_data), frame->nb_samples);
            if (converted > 0) process_pcm(pcm.data(), converted);
            if (total_frames >= kMaxAnalyzeFrames) break;
        }
    };

    while (total_frames < kMaxAnalyzeFrames && !is_cancelled()) {
        const int read = av_read_frame(format, packet);
        if (read < 0) {
            av_packet_unref(packet);
            break;
        }
        if (packet->stream_index == audio_stream && avcodec_send_packet(codec, packet) >= 0) {
            drain_codec();
        }
        av_packet_unref(packet);
    }
    if (is_cancelled()) {
        cleanup();
        return false;
    }
    if (total_frames < kMaxAnalyzeFrames && avcodec_send_packet(codec, nullptr) >= 0) {
        drain_codec();
    }
    while (total_frames < kMaxAnalyzeFrames && !is_cancelled()) {
        const int out_frames = std::max(256, swr_get_out_samples(resampler, 0));
        pcm.resize(static_cast<size_t>(out_frames) * kOutputChannels);
        uint8_t *out_data[] = {reinterpret_cast<uint8_t *>(pcm.data())};
        const int flushed = swr_convert(resampler, out_data, out_frames, nullptr, 0);
        if (flushed <= 0) break;
        process_pcm(pcm.data(), flushed);
    }

    const bool cancelled = is_cancelled();
    cleanup();
    if (cancelled || total_frames == 0) return false;

    out_true_peak_db = 20.0f * std::log10(std::max(1e-6f, max_true_peak));
    if (sub_block_energies.size() < 4) {
        const double mean_e = current_sub_frames > 0
            ? (current_sub_energy / static_cast<double>(current_sub_frames))
            : 1e-10;
        out_lufs = static_cast<float>(std::max(-70.0, -0.691 + 10.0 * std::log10(std::max(1e-10, mean_e))));
        return true;
    }

    // BS.1770-4 400ms overlapping blocks (75% overlap = step 100ms)
    std::vector<double> blocks;
    blocks.reserve(sub_block_energies.size() - 3);
    for (size_t i = 0; i + 3 < sub_block_energies.size(); ++i) {
        const double e = (sub_block_energies[i] + sub_block_energies[i + 1] +
            sub_block_energies[i + 2] + sub_block_energies[i + 3]) * 0.25;
        const double l = -0.691 + 10.0 * std::log10(std::max(1e-12, e));
        if (l > -70.0) blocks.push_back(e);
    }
    if (blocks.empty()) {
        out_lufs = -70.0f;
        return true;
    }
    double abs_sum = 0.0;
    for (double e : blocks) abs_sum += e;
    const double abs_mean = abs_sum / static_cast<double>(blocks.size());
    const double rel_threshold_db = -0.691 + 10.0 * std::log10(std::max(1e-12, abs_mean)) - 10.0;
    double rel_sum = 0.0;
    size_t rel_count = 0;
    for (double e : blocks) {
        const double l = -0.691 + 10.0 * std::log10(std::max(1e-12, e));
        if (l > rel_threshold_db) {
            rel_sum += e;
            rel_count += 1;
        }
    }
    if (rel_count == 0) {
        out_lufs = -70.0f;
        return true;
    }
    const double gated_mean = rel_sum / static_cast<double>(rel_count);
    out_lufs = static_cast<float>(std::clamp(-0.691 + 10.0 * std::log10(std::max(1e-12, gated_mean)), -70.0, 0.0));
    return true;
}

}  // namespace tune::player
