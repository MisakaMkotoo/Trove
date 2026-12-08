// Whole-track PCM extraction for lyric alignment: 16 kHz mono float32.
// Decoding stays local (FFmpeg); the alignment models never touch the network.
#include <jni.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <string>
#include <vector>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libswresample/swresample.h>
}

namespace {
    constexpr int kTargetRate = 16000;
    // 20 minutes of 16 kHz mono float ≈ 77 MB; refuse anything longer.
    constexpr int64_t kMaxSamples = static_cast<int64_t>(kTargetRate) * 60 * 20;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_exodidio_tune_lyrics_autosync_AutoSyncPcmKt_nativeDecodePcm16k(
        JNIEnv *env, jclass, jstring source, jobject cancel_flag) {
    if (source == nullptr) return nullptr;
    const char *raw = env->GetStringUTFChars(source, nullptr);
    if (raw == nullptr) return nullptr;
    std::string path(raw);
    env->ReleaseStringUTFChars(source, raw);

    // 切歌/换歌词时置位 AtomicBoolean，FFmpeg 通过 interrupt_callback 尽快退出整轨解码。
    struct CancelGuard {
        JNIEnv *env = nullptr;
        jobject flag = nullptr;
        jmethodID get = nullptr;
    } guard;
    guard.env = env;
    guard.flag = cancel_flag;
    if (cancel_flag != nullptr) {
        jclass atomic_cls = env->GetObjectClass(cancel_flag);
        if (atomic_cls != nullptr) {
            guard.get = env->GetMethodID(atomic_cls, "get", "()Z");
            env->DeleteLocalRef(atomic_cls);
        }
    }
    auto is_cancelled = [&guard]() -> bool {
        if (guard.flag == nullptr || guard.get == nullptr) return false;
        const jboolean value = guard.env->CallBooleanMethod(guard.flag, guard.get);
        if (guard.env->ExceptionCheck()) {
            guard.env->ExceptionClear();
            return false;
        }
        return value == JNI_TRUE;
    };

    AVFormatContext *format = nullptr;
    if (avformat_open_input(&format, path.c_str(), nullptr, nullptr) < 0) return nullptr;
    format->interrupt_callback.callback = [](void *opaque) -> int {
        auto *g = static_cast<CancelGuard *>(opaque);
        return g != nullptr && g->flag != nullptr && g->get != nullptr && [g]() {
            const jboolean value = g->env->CallBooleanMethod(g->flag, g->get);
            if (g->env->ExceptionCheck()) {
                g->env->ExceptionClear();
                return false;
            }
            return value == JNI_TRUE;
        }() ? 1 : 0;
    };
    format->interrupt_callback.opaque = &guard;
    if (avformat_find_stream_info(format, nullptr) < 0) {
        avformat_close_input(&format);
        return nullptr;
    }
    const int stream_index = av_find_best_stream(format, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (stream_index < 0) {
        avformat_close_input(&format);
        return nullptr;
    }
    AVStream *stream = format->streams[stream_index];
    const AVCodec *codec = avcodec_find_decoder(stream->codecpar->codec_id);
    AVCodecContext *context = codec ? avcodec_alloc_context3(codec) : nullptr;
    if (context == nullptr || avcodec_parameters_to_context(context, stream->codecpar) < 0 ||
        avcodec_open2(context, codec, nullptr) < 0) {
        avcodec_free_context(&context);
        avformat_close_input(&format);
        return nullptr;
    }

    AVChannelLayout mono = AV_CHANNEL_LAYOUT_MONO;
    SwrContext *resampler = nullptr;
    if (swr_alloc_set_opts2(&resampler, &mono, AV_SAMPLE_FMT_FLT, kTargetRate,
                            &context->ch_layout, context->sample_fmt, context->sample_rate, 0,
                            nullptr) < 0 ||
        swr_init(resampler) < 0) {
        swr_free(&resampler);
        avcodec_free_context(&context);
        avformat_close_input(&format);
        return nullptr;
    }

    // 按 256KB 分块累积 PCM，避免单次大 vector 扩容及与 jfloatArray 并存造成的双倍 154MB 峰值内存。
    constexpr size_t kChunkFloats = 65536;
    std::vector<std::vector<float>> chunks;
    std::vector<float> scratch;
    size_t total_samples = 0;
    auto append_samples = [&](const float *data, int count) -> bool {
        int remaining = count;
        int src_offset = 0;
        while (remaining > 0) {
            if (static_cast<int64_t>(total_samples) >= kMaxSamples) {
                return false;
            }
            if (chunks.empty() || chunks.back().size() >= kChunkFloats) {
                chunks.emplace_back();
                chunks.back().reserve(kChunkFloats);
            }
            auto &tail = chunks.back();
            const size_t chunk_room = kChunkFloats - tail.size();
            const size_t max_room = static_cast<size_t>(kMaxSamples - static_cast<int64_t>(total_samples));
            const size_t to_copy = std::min(static_cast<size_t>(remaining), std::min(chunk_room, max_room));
            tail.insert(tail.end(), data + src_offset, data + src_offset + to_copy);
            total_samples += to_copy;
            src_offset += static_cast<int>(to_copy);
            remaining -= static_cast<int>(to_copy);
        }
        return static_cast<int64_t>(total_samples) < kMaxSamples;
    };

    AVPacket *packet = av_packet_alloc();
    AVFrame *frame = av_frame_alloc();
    bool too_long = false;
    while (packet != nullptr && frame != nullptr && !too_long) {
        if (is_cancelled()) break;
        if (av_read_frame(format, packet) < 0) break;
        if (packet->stream_index != stream_index) {
            av_packet_unref(packet);
            continue;
        }
        if (avcodec_send_packet(context, packet) < 0) {
            av_packet_unref(packet);
            continue;
        }
        av_packet_unref(packet);
        while (true) {
            const int ret = avcodec_receive_frame(context, frame);
            if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) break;
            if (ret < 0) break;
            const int out_capacity = swr_get_out_samples(resampler, frame->nb_samples);
            if (out_capacity <= 0) continue;
            if (scratch.size() < static_cast<size_t>(out_capacity)) {
                scratch.resize(static_cast<size_t>(out_capacity));
            }
            uint8_t *out_ptr = reinterpret_cast<uint8_t *>(scratch.data());
            const int converted = swr_convert(resampler, &out_ptr, out_capacity,
                                              const_cast<const uint8_t **>(frame->extended_data),
                                              frame->nb_samples);
            if (converted > 0) {
                if (!append_samples(scratch.data(), converted)) {
                    too_long = true;
                    break;
                }
            } else {
                break;
            }
        }
    }

    av_frame_free(&frame);
    av_packet_free(&packet);
    swr_free(&resampler);
    avcodec_free_context(&context);
    avformat_close_input(&format);
    std::vector<float>().swap(scratch);

    if (is_cancelled() || total_samples == 0) return nullptr;
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(total_samples));
    if (result != nullptr) {
        size_t copied = 0;
        for (auto &chunk : chunks) {
            if (!chunk.empty()) {
                env->SetFloatArrayRegion(
                    result,
                    static_cast<jsize>(copied),
                    static_cast<jsize>(chunk.size()),
                    chunk.data());
                copied += chunk.size();
            }
            std::vector<float>().swap(chunk);
        }
    }
    return result;
}
