#include "slot_decoder.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <string>
#include <vector>

#include "wsola_stretcher.h"

namespace tune::player {
namespace {

bool push_raw_samples(
        SourceSlot &slot,
        const float *samples,
        size_t frames,
        int64_t start_pts_us,
        uint64_t expected_gen) {
    const size_t raw_cap = std::min(kRingFrames - 1, kMaxDecodeAheadFrames);
    size_t i = 0;
    while (i < frames) {
        if (slot.stopping.load(std::memory_order_acquire)) return false;
        if (slot.seek_generation.load(std::memory_order_acquire) != expected_gen) return true;
        const size_t avail = available_raw(slot);
        if (avail >= raw_cap) {
            std::unique_lock<std::mutex> lock(slot.state_mutex);
            slot.state_cv.wait(lock, [&]() {
                return slot.stopping.load(std::memory_order_acquire) ||
                    slot.seek_generation.load(std::memory_order_acquire) != expected_gen ||
                    available_raw(slot) < raw_cap;
            });
            continue;
        }
        const size_t batch = std::min(frames - i, raw_cap - avail);
        size_t write = slot.raw_write_frame.load(std::memory_order_relaxed);
        for (size_t k = 0; k < batch; ++k) {
            const size_t idx = i + k;
            slot.raw_ring[write * kOutputChannels] = samples[idx * kOutputChannels];
            slot.raw_ring[write * kOutputChannels + 1] = samples[idx * kOutputChannels + 1];
            slot.raw_ring_pts_us[write] = start_pts_us + av_rescale(static_cast<int64_t>(idx), AV_TIME_BASE, slot.output_rate);
            write = (write + 1) % kRingFrames;
        }
        slot.raw_write_frame.store(write, std::memory_order_seq_cst);
        notify_slot_state(slot);
        notify_slot_out(slot, true);
        i += batch;
    }
    return true;
}

bool push_out_samples_with_pts(
        SourceSlot &slot,
        const float *samples,
        size_t frames,
        const int64_t *pts_us,
        uint64_t expected_gen) {
    const size_t out_cap = std::min(kOutRingFrames - 1, slot.max_out_ahead_frames.load(std::memory_order_relaxed));
    size_t i = 0;
    while (i < frames) {
        if (slot.stopping.load(std::memory_order_acquire)) return false;
        if (slot.seek_generation.load(std::memory_order_acquire) != expected_gen) return true;
        const size_t avail = available_out(slot);
        if (avail >= out_cap) {
            wait_for_out_event(slot, 25, [&]() {
                return slot.stopping.load(std::memory_order_acquire) ||
                    slot.seek_generation.load(std::memory_order_acquire) != expected_gen ||
                    available_out(slot) < out_cap;
            });
            continue;
        }
        const size_t batch = std::min(frames - i, out_cap - avail);
        size_t write = slot.write_frame.load(std::memory_order_relaxed);
        for (size_t k = 0; k < batch; ++k) {
            const size_t idx = i + k;
            slot.ring[write * kOutputChannels] = samples[idx * kOutputChannels];
            slot.ring[write * kOutputChannels + 1] = samples[idx * kOutputChannels + 1];
            slot.ring_pts_us[write] = pts_us[idx];
            write = (write + 1) % kOutRingFrames;
        }
        slot.write_frame.store(write, std::memory_order_release);
        i += batch;
    }
    return true;
}

void stretch_loop(SourceSlot &slot) {
    WsolaStretcher wsola;
    constexpr size_t kChunkFrames = 1024;
    std::array<float, kChunkFrames * kOutputChannels> chunk{};
    std::array<int64_t, kChunkFrames> chunk_pts{};
    uint64_t stretch_gen = 0;
    bool awaiting_prefill = false;
    while (!slot.stopping.load(std::memory_order_acquire)) {
        const uint64_t target_gen = slot.seek_generation.load(std::memory_order_acquire);
        if (stretch_gen != target_gen) {
            wait_for_audio_reader_idle(slot);
            if (slot.stopping.load(std::memory_order_acquire)) return;
            wsola.reset();
            slot.read_frame.store(0, std::memory_order_release);
            slot.write_frame.store(0, std::memory_order_release);
            slot.input_exhausted.store(false, std::memory_order_release);
            slot.finished.store(false, std::memory_order_release);
            slot.rebuffering.store(false, std::memory_order_release);
            slot.rebuffer_fade_in_rem.store(0, std::memory_order_release);
            slot.steady_play_frames.store(0, std::memory_order_release);
            {
                std::unique_lock<std::mutex> lock(slot.state_mutex);
                slot.state_cv.wait(lock, [&]() {
                    return slot.stopping.load(std::memory_order_acquire) ||
                        slot.seek_generation.load(std::memory_order_acquire) != target_gen ||
                        slot.decode_active_generation.load(std::memory_order_acquire) == target_gen;
                });
            }
            if (slot.stopping.load(std::memory_order_acquire)) return;
            if (slot.seek_generation.load(std::memory_order_acquire) != target_gen) continue;
            stretch_gen = target_gen;
            awaiting_prefill = true;
            continue;
        }
        const size_t out_cap = std::min(kOutRingFrames - 1, slot.max_out_ahead_frames.load(std::memory_order_relaxed));
        const size_t burst = slot.output_burst.load(std::memory_order_relaxed);
        const size_t prefill_frames = std::min<size_t>(out_cap / 2, std::max<size_t>(burst * 2, 4'096));
        const bool is_stream = slot.custom_io != nullptr;
        const bool is_decode_current =
            slot.seek_generation.load(std::memory_order_acquire) == stretch_gen &&
            slot.decode_active_generation.load(std::memory_order_acquire) == stretch_gen;
        auto check_and_finish_buffering = [&]() {
            if (!is_decode_current) return;
            const size_t avail_out = available_out(slot);
            const size_t avail_raw = available_raw(slot);
            const bool raw_eof = slot.raw_input_exhausted.load(std::memory_order_acquire);
            if (awaiting_prefill) {
                const size_t target_frames = is_stream
                    ? compute_rebuffer_target_frames(slot.output_rate, slot.underrun_count.load(std::memory_order_acquire))
                    : 0;
                const bool stream_ready = !is_stream ||
                    (avail_raw + avail_out >= target_frames) ||
                    raw_eof;
                if (avail_out >= prefill_frames && stream_ready) {
                    slot.active_seek_generation.store(stretch_gen, std::memory_order_release);
                    awaiting_prefill = false;
                }
            }
            if (is_stream && slot.rebuffering.load(std::memory_order_acquire)) {
                const size_t target_frames = std::max(
                    prefill_frames,
                    slot.rebuffer_target_frames.load(std::memory_order_acquire));
                const bool ready =
                    (avail_out >= prefill_frames && avail_raw + avail_out >= target_frames) ||
                    (raw_eof && (avail_out >= prefill_frames || avail_raw == 0));
                if (ready) {
                    const uint32_t fade_frames = std::max<uint32_t>(1, static_cast<uint32_t>(slot.output_rate / 200));
                    slot.rebuffer_fade_in_total.store(fade_frames, std::memory_order_release);
                    slot.rebuffer_fade_in_rem.store(fade_frames, std::memory_order_release);
                    slot.rebuffering.store(false, std::memory_order_release);
                }
            }
        };
        check_and_finish_buffering();
        const bool hold_out_push =
            is_stream &&
            (awaiting_prefill || slot.rebuffering.load(std::memory_order_acquire)) &&
            available_out(slot) + kChunkFrames > out_cap &&
            !slot.raw_input_exhausted.load(std::memory_order_acquire);
        if (hold_out_push) {
            const size_t prev_raw = available_raw(slot);
            wait_for_out_event(slot, 25, [&]() {
                return slot.stopping.load(std::memory_order_acquire) ||
                    slot.seek_generation.load(std::memory_order_acquire) != stretch_gen ||
                    slot.raw_input_exhausted.load(std::memory_order_acquire) ||
                    available_out(slot) + kChunkFrames <= out_cap ||
                    available_raw(slot) != prev_raw;
            });
            continue;
        }
        size_t pulled = 0;
        {
            ScopedRawReaderFlag raw_guard(slot);
            if (slot.seek_generation.load(std::memory_order_acquire) == stretch_gen &&
                    slot.decode_active_generation.load(std::memory_order_acquire) == stretch_gen) {
                size_t raw_read = slot.raw_read_frame.load(std::memory_order_relaxed);
                const size_t raw_write = slot.raw_write_frame.load(std::memory_order_acquire);
                while (raw_read != raw_write && pulled < kChunkFrames) {
                    chunk[pulled * kOutputChannels] = slot.raw_ring[raw_read * kOutputChannels];
                    chunk[pulled * kOutputChannels + 1] = slot.raw_ring[raw_read * kOutputChannels + 1];
                    chunk_pts[pulled] = slot.raw_ring_pts_us[raw_read];
                    raw_read = (raw_read + 1) % kRingFrames;
                    pulled++;
                }
                if (pulled > 0) {
                    slot.raw_read_frame.store(raw_read, std::memory_order_seq_cst);
                }
            }
        }
        if (pulled > 0) {
            notify_slot_state(slot);
        }
        auto emit_out = [&slot, stretch_gen](const float *s, size_t f, const int64_t *pts) -> bool {
            return push_out_samples_with_pts(slot, s, f, pts, stretch_gen);
        };
        const float speed = std::clamp(slot.speed.load(std::memory_order_acquire), 0.5f, 2.0f);
        if (pulled > 0) {
            if (std::abs(speed - 1.0f) < 0.01f) {
                if (!wsola.in_pts.empty()) {
                    if (!wsola.process(1.0f, true, emit_out)) return;
                    if (slot.seek_generation.load(std::memory_order_acquire) != stretch_gen) continue;
                }
                if (!push_out_samples_with_pts(slot, chunk.data(), pulled, chunk_pts.data(), stretch_gen)) return;
            } else {
                wsola.append_with_pts(chunk.data(), chunk_pts.data(), pulled);
                if (!wsola.process(speed, false, emit_out)) return;
            }
            check_and_finish_buffering();
            continue;
        }
        const bool exhausted =
            slot.raw_input_exhausted.load(std::memory_order_acquire) &&
            slot.decode_active_generation.load(std::memory_order_acquire) == stretch_gen &&
            slot.seek_generation.load(std::memory_order_acquire) == stretch_gen &&
            available_raw(slot) == 0;
        if (exhausted) {
            if (!wsola.in_pts.empty()) {
                if (!wsola.process(speed, true, emit_out)) return;
                if (slot.seek_generation.load(std::memory_order_acquire) != stretch_gen) continue;
            }
            slot.input_exhausted.store(true, std::memory_order_release);
            if (awaiting_prefill && slot.seek_generation.load(std::memory_order_acquire) == stretch_gen) {
                slot.active_seek_generation.store(stretch_gen, std::memory_order_release);
                awaiting_prefill = false;
            }
            if (slot.rebuffering.load(std::memory_order_acquire) &&
                    slot.seek_generation.load(std::memory_order_acquire) == stretch_gen) {
                const uint32_t fade_frames = std::max<uint32_t>(1, static_cast<uint32_t>(slot.output_rate / 200));
                slot.rebuffer_fade_in_total.store(fade_frames, std::memory_order_release);
                slot.rebuffer_fade_in_rem.store(fade_frames, std::memory_order_release);
                slot.rebuffering.store(false, std::memory_order_release);
            }
            std::unique_lock<std::mutex> lock(slot.state_mutex);
            slot.state_cv.wait(lock, [&]() {
                return slot.stopping.load(std::memory_order_acquire) ||
                    slot.seek_generation.load(std::memory_order_acquire) != stretch_gen;
            });
        } else {
            std::unique_lock<std::mutex> lock(slot.state_mutex);
            slot.state_cv.wait(lock, [&]() {
                return slot.stopping.load(std::memory_order_acquire) ||
                    slot.seek_generation.load(std::memory_order_acquire) != stretch_gen ||
                    available_raw(slot) > 0 ||
                    (slot.raw_input_exhausted.load(std::memory_order_acquire) &&
                     slot.decode_active_generation.load(std::memory_order_acquire) == stretch_gen);
            });
        }
    }
}

void decoder_loop(SourceSlot &slot) {
    ScopedJniThreadAttachment jni_attachment(slot.custom_io != nullptr ? slot.custom_io->jvm : nullptr);
    std::vector<float> output;
    int64_t discard_before_us = -1;
    int64_t decode_cursor_us = slot.position_base_us.load(std::memory_order_acquire);
    uint64_t current_gen = 0;
    bool eof_drained = false;
    while (!slot.stopping.load(std::memory_order_acquire)) {
        if (slot.seek_pending.exchange(false, std::memory_order_acq_rel) ||
                current_gen != slot.seek_generation.load(std::memory_order_acquire)) {
            if (slot.raw_reader_active.load(std::memory_order_acquire) &&
                    !slot.stopping.load(std::memory_order_acquire)) {
                slot.raw_reader_waiters.fetch_add(1, std::memory_order_seq_cst);
                std::unique_lock<std::mutex> lock(slot.state_mutex);
                slot.state_cv.wait(lock, [&]() {
                    return !slot.raw_reader_active.load(std::memory_order_acquire) ||
                        slot.stopping.load(std::memory_order_acquire);
                });
                slot.raw_reader_waiters.fetch_sub(1, std::memory_order_release);
            }
            if (slot.stopping.load(std::memory_order_acquire)) return;
            eof_drained = false;
            const uint64_t target_gen = slot.seek_generation.load(std::memory_order_acquire);
            const int64_t target_us = slot.seek_us.load(std::memory_order_acquire);
            slot.raw_read_frame.store(0, std::memory_order_release);
            slot.raw_write_frame.store(0, std::memory_order_release);
            slot.raw_input_exhausted.store(false, std::memory_order_release);
            begin_custom_io_seek(slot.custom_io, target_gen);
            if (slot.format != nullptr && slot.format->pb != nullptr) {
                slot.format->pb->eof_reached = 0;
                slot.format->pb->error = 0;
            }
            av_packet_unref(slot.packet);
            const AVRational stream_tb = slot.format->streams[slot.audio_stream]->time_base;
            const int64_t target = av_rescale_q(target_us, AVRational{1, AV_TIME_BASE}, stream_tb);
            int seek_ret = av_seek_frame(slot.format, slot.audio_stream, target, AVSEEK_FLAG_BACKWARD);
            if (slot.seek_generation.load(std::memory_order_acquire) != target_gen) {
                continue;
            }
            if (seek_ret < 0 &&
                    (slot.format->pb == nullptr || slot.format->pb->error == 0) &&
                    slot.format->duration > 0 &&
                    target_us > slot.format->duration - 1'000'000) {
                const int64_t fallback_us = std::max<int64_t>(0, slot.format->duration - 1'000'000);
                const int64_t fallback = av_rescale_q(fallback_us, AV_TIME_BASE_Q, stream_tb);
                if (slot.format->pb != nullptr) {
                    slot.format->pb->eof_reached = 0;
                    slot.format->pb->error = 0;
                }
                seek_ret = av_seek_frame(slot.format, slot.audio_stream, fallback, AVSEEK_FLAG_BACKWARD);
                if (slot.seek_generation.load(std::memory_order_acquire) != target_gen) {
                    continue;
                }
            }
            end_custom_io_seek(slot.custom_io, target_gen);
            avcodec_flush_buffers(slot.codec);
            swr_close(slot.resampler);
            swr_init(slot.resampler);
            if (seek_ret < 0) {
                slot.raw_input_exhausted.store(true, std::memory_order_release);
                if (slot.seek_generation.load(std::memory_order_acquire) == target_gen) {
                    slot.decode_active_generation.store(target_gen, std::memory_order_release);
                    current_gen = target_gen;
                    notify_slot_state(slot);
                    notify_slot_out(slot, true);
                } else {
                    continue;
                }
                {
                    std::unique_lock<std::mutex> lock(slot.state_mutex);
                    slot.state_cv.wait(lock, [&]() {
                        return slot.stopping.load(std::memory_order_acquire) ||
                            slot.seek_pending.load(std::memory_order_acquire) ||
                            slot.seek_generation.load(std::memory_order_acquire) != current_gen;
                    });
                }
                continue;
            }
            decode_cursor_us = target_us;
            discard_before_us = target_us;
            if (slot.seek_generation.load(std::memory_order_acquire) == target_gen) {
                slot.decode_active_generation.store(target_gen, std::memory_order_release);
                current_gen = target_gen;
                notify_slot_state(slot);
            } else {
                continue;
            }
        }
        const int read = av_read_frame(slot.format, slot.packet);
        if (read < 0) {
            av_packet_unref(slot.packet);
            if (slot.seek_pending.load(std::memory_order_acquire) ||
                    slot.seek_generation.load(std::memory_order_acquire) != current_gen) {
                continue;
            }
            if (!eof_drained) {
                eof_drained = true;
                if (avcodec_send_packet(slot.codec, nullptr) >= 0) {
                    while (avcodec_receive_frame(slot.codec, slot.frame) >= 0) {
                        if (slot.seek_generation.load(std::memory_order_acquire) != current_gen ||
                                slot.stopping.load(std::memory_order_acquire)) break;
                        const int out_frames = swr_get_out_samples(slot.resampler, slot.frame->nb_samples);
                        output.resize(static_cast<size_t>(out_frames) * kOutputChannels);
                        uint8_t *out_data[] = {reinterpret_cast<uint8_t *>(output.data())};
                        const int converted = swr_convert(slot.resampler, out_data, out_frames,
                                const_cast<const uint8_t **>(slot.frame->extended_data), slot.frame->nb_samples);
                        if (converted > 0) {
                            int skip_frames = 0;
                            const int64_t frame_pts = slot.frame->best_effort_timestamp;
                            int64_t chunk_start_us = decode_cursor_us;
                            if (frame_pts != AV_NOPTS_VALUE) {
                                const int64_t frame_start_us = av_rescale_q(
                                        frame_pts,
                                        slot.format->streams[slot.audio_stream]->time_base,
                                        AVRational{1, AV_TIME_BASE});
                                const int64_t frame_duration_us = av_rescale(
                                        slot.frame->nb_samples, AV_TIME_BASE, slot.codec->sample_rate);
                                if (discard_before_us >= 0) {
                                    if (frame_start_us + frame_duration_us <= discard_before_us) continue;
                                    if (frame_start_us < discard_before_us) {
                                        skip_frames = static_cast<int>(std::min<int64_t>(
                                                converted,
                                                av_rescale(discard_before_us - frame_start_us, slot.output_rate, AV_TIME_BASE)));
                                    }
                                    discard_before_us = -1;
                                }
                                chunk_start_us = frame_start_us + av_rescale(skip_frames, AV_TIME_BASE, slot.output_rate);
                            }
                            const int valid_frames = converted - skip_frames;
                            if (valid_frames > 0) {
                                decode_cursor_us = chunk_start_us + av_rescale(valid_frames, AV_TIME_BASE, slot.output_rate);
                                const float *pcm = output.data() + static_cast<size_t>(skip_frames) * kOutputChannels;
                                if (!push_raw_samples(slot, pcm, static_cast<size_t>(valid_frames), chunk_start_us, current_gen)) return;
                            }
                        }
                    }
                }
                while (slot.seek_generation.load(std::memory_order_acquire) == current_gen &&
                        !slot.stopping.load(std::memory_order_acquire)) {
                    const int out_frames = std::max(256, swr_get_out_samples(slot.resampler, 0));
                    output.resize(static_cast<size_t>(out_frames) * kOutputChannels);
                    uint8_t *out_data[] = {reinterpret_cast<uint8_t *>(output.data())};
                    const int flushed = swr_convert(slot.resampler, out_data, out_frames, nullptr, 0);
                    if (flushed <= 0) break;
                    const int64_t chunk_start_us = decode_cursor_us;
                    decode_cursor_us += av_rescale(flushed, AV_TIME_BASE, slot.output_rate);
                    if (!push_raw_samples(slot, output.data(), static_cast<size_t>(flushed), chunk_start_us, current_gen)) return;
                }
                if (slot.seek_pending.load(std::memory_order_acquire) ||
                        slot.seek_generation.load(std::memory_order_acquire) != current_gen) {
                    continue;
                }
            }
            slot.raw_input_exhausted.store(true, std::memory_order_release);
            notify_slot_state(slot);
            notify_slot_out(slot, true);
            {
                std::unique_lock<std::mutex> lock(slot.state_mutex);
                slot.state_cv.wait(lock, [&]() {
                    return slot.stopping.load(std::memory_order_acquire) ||
                        slot.seek_pending.load(std::memory_order_acquire) ||
                        slot.seek_generation.load(std::memory_order_acquire) != current_gen;
                });
            }
            continue;
        }
        if (slot.packet->stream_index == slot.audio_stream && avcodec_send_packet(slot.codec, slot.packet) >= 0) {
            while (avcodec_receive_frame(slot.codec, slot.frame) >= 0) {
                if (slot.seek_generation.load(std::memory_order_acquire) != current_gen) break;
                const int out_frames = swr_get_out_samples(slot.resampler, slot.frame->nb_samples);
                output.resize(static_cast<size_t>(out_frames) * kOutputChannels);
                uint8_t *out_data[] = {reinterpret_cast<uint8_t *>(output.data())};
                const int converted = swr_convert(slot.resampler, out_data, out_frames,
                        const_cast<const uint8_t **>(slot.frame->extended_data), slot.frame->nb_samples);
                if (converted > 0) {
                    int skip_frames = 0;
                    const int64_t frame_pts = slot.frame->best_effort_timestamp;
                    int64_t chunk_start_us = decode_cursor_us;
                    if (frame_pts != AV_NOPTS_VALUE) {
                        const int64_t frame_start_us = av_rescale_q(
                                frame_pts,
                                slot.format->streams[slot.audio_stream]->time_base,
                                AVRational{1, AV_TIME_BASE});
                        const int64_t frame_duration_us = av_rescale(
                                slot.frame->nb_samples, AV_TIME_BASE, slot.codec->sample_rate);
                        if (discard_before_us >= 0) {
                            if (frame_start_us + frame_duration_us <= discard_before_us) {
                                continue;
                            }
                            if (frame_start_us < discard_before_us) {
                                skip_frames = static_cast<int>(std::min<int64_t>(
                                        converted,
                                        av_rescale(discard_before_us - frame_start_us, slot.output_rate, AV_TIME_BASE)));
                            }
                            discard_before_us = -1;
                        }
                        chunk_start_us = frame_start_us + av_rescale(skip_frames, AV_TIME_BASE, slot.output_rate);
                    }
                    const int valid_frames = converted - skip_frames;
                    if (valid_frames > 0) {
                        decode_cursor_us = chunk_start_us + av_rescale(valid_frames, AV_TIME_BASE, slot.output_rate);
                        const float *pcm = output.data() + static_cast<size_t>(skip_frames) * kOutputChannels;
                        if (!push_raw_samples(slot, pcm, static_cast<size_t>(valid_frames), chunk_start_us, current_gen)) return;
                        if (slot.seek_generation.load(std::memory_order_acquire) != current_gen) break;
                    }
                }
            }
        }
        av_packet_unref(slot.packet);
    }
}

}  // namespace

void free_media(SourceSlot &slot) {
    swr_free(&slot.resampler);
    av_frame_free(&slot.frame);
    av_packet_free(&slot.packet);
    avcodec_free_context(&slot.codec);
    avformat_close_input(&slot.format);
    free_custom_io(slot.custom_io);
    slot.audio_stream = -1;
}

void release_slot(SourceSlot &slot) {
    slot.stopping.store(true, std::memory_order_seq_cst);
    notify_slot_state(slot);
    notify_slot_out(slot, true);
    notify_slot_reader_done(slot);
    cancel_custom_io(slot.custom_io);
    if (slot.decode_thread.joinable()) slot.decode_thread.join();
    if (slot.stretch_thread.joinable()) slot.stretch_thread.join();
    free_media(slot);
    slot.raw_read_frame.store(0, std::memory_order_release);
    slot.raw_write_frame.store(0, std::memory_order_release);
    slot.raw_input_exhausted.store(false, std::memory_order_release);
    slot.raw_reader_active.store(false, std::memory_order_release);
    slot.decode_active_generation.store(0, std::memory_order_release);
    slot.read_frame.store(0, std::memory_order_release);
    slot.write_frame.store(0, std::memory_order_release);
    slot.opened.store(false, std::memory_order_release);
    slot.input_exhausted.store(false, std::memory_order_release);
    slot.finished.store(false, std::memory_order_release);
    slot.seek_pending.store(false, std::memory_order_release);
    slot.seek_generation.store(0, std::memory_order_release);
    slot.active_seek_generation.store(0, std::memory_order_release);
    slot.reader_active.store(false, std::memory_order_release);
    slot.seek_us.store(0, std::memory_order_release);
    slot.rebuffering.store(false, std::memory_order_release);
    slot.underrun_count.store(0, std::memory_order_release);
    slot.rebuffer_target_frames.store(0, std::memory_order_release);
    slot.rebuffer_fade_in_rem.store(0, std::memory_order_release);
    slot.rebuffer_fade_in_total.store(0, std::memory_order_release);
    slot.steady_play_frames.store(0, std::memory_order_release);
}

bool open_slot(
        SourceSlot &slot,
        int fd,
        int output_rate,
        float normalization_gain_db,
        bool has_static_analysis,
        std::string &error,
        CustomIoBridge *custom_io) {
    release_slot(slot);
    slot.stopping.store(false, std::memory_order_release);
    slot.custom_io = custom_io;
    int open_result = -1;
    if (custom_io != nullptr) {
        custom_io->stopping = &slot.stopping;
        slot.format = avformat_alloc_context();
        if (slot.format == nullptr) {
            error = "FFmpeg could not allocate format context";
            free_media(slot);
            return false;
        }
        slot.format->pb = custom_io->avio;
        slot.format->flags |= AVFMT_FLAG_CUSTOM_IO;
        slot.format->interrupt_callback.callback = avio_interrupt_cb;
        slot.format->interrupt_callback.opaque = custom_io;
        open_result = avformat_open_input(&slot.format, nullptr, nullptr, nullptr);
    } else {
        const std::string path = "/proc/self/fd/" + std::to_string(fd);
        open_result = avformat_open_input(&slot.format, path.c_str(), nullptr, nullptr);
    }
    if (open_result < 0 || avformat_find_stream_info(slot.format, nullptr) < 0) {
        error = "FFmpeg could not open this audio file";
        free_media(slot);
        return false;
    }
    slot.audio_stream = av_find_best_stream(slot.format, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (slot.audio_stream < 0) {
        error = "No audio stream in file";
        free_media(slot);
        return false;
    }
    const AVCodecParameters *parameters = slot.format->streams[slot.audio_stream]->codecpar;
    const AVCodec *decoder = avcodec_find_decoder(parameters->codec_id);
    if (decoder == nullptr) {
        error = "This FFmpeg build has no decoder for the audio stream";
        free_media(slot);
        return false;
    }
    slot.codec = avcodec_alloc_context3(decoder);
    if (slot.codec == nullptr || avcodec_parameters_to_context(slot.codec, parameters) < 0 || avcodec_open2(slot.codec, decoder, nullptr) < 0) {
        error = "FFmpeg could not initialize the decoder";
        free_media(slot);
        return false;
    }
    AVChannelLayout stereo = AV_CHANNEL_LAYOUT_STEREO;
    if (swr_alloc_set_opts2(&slot.resampler, &stereo, AV_SAMPLE_FMT_FLT, output_rate,
            &slot.codec->ch_layout, slot.codec->sample_fmt, slot.codec->sample_rate, 0, nullptr) < 0 ||
            swr_init(slot.resampler) < 0) {
        error = "FFmpeg could not configure PCM output";
        free_media(slot);
        return false;
    }
    slot.packet = av_packet_alloc();
    slot.frame = av_frame_alloc();
    if (slot.packet == nullptr || slot.frame == nullptr) {
        error = "FFmpeg could not allocate decode buffers";
        free_media(slot);
        return false;
    }
    slot.output_rate = output_rate;
    slot.stopping.store(false, std::memory_order_release);
    slot.normalization_gain_db.store(normalization_gain_db, std::memory_order_release);
    slot.cached_norm_db = normalization_gain_db;
    slot.cached_norm_linear = std::pow(10.0f, normalization_gain_db / 20.0f);
    slot.has_static_analysis.store(has_static_analysis, std::memory_order_release);
    slot.reset_meter_filters.store(false, std::memory_order_release);
    slot.meter.init(output_rate);
    slot.current_applied_gain = 1.0f;
    slot.gain_smooth_alpha = 1.0f - std::exp(-1.0f / (0.04f * static_cast<float>(std::max(8'000, output_rate))));
    slot.position_base_us.store(0, std::memory_order_release);
    slot.current_pts_us.store(0, std::memory_order_release);
    slot.has_rendered_pts.store(false, std::memory_order_release);
    slot.rendered_frames.store(0, std::memory_order_release);
    slot.raw_read_frame.store(0, std::memory_order_release);
    slot.raw_write_frame.store(0, std::memory_order_release);
    slot.raw_input_exhausted.store(false, std::memory_order_release);
    slot.raw_reader_active.store(false, std::memory_order_release);
    slot.decode_active_generation.store(0, std::memory_order_release);
    slot.seek_pending.store(false, std::memory_order_release);
    slot.seek_generation.store(0, std::memory_order_release);
    slot.active_seek_generation.store(0, std::memory_order_release);
    slot.reader_active.store(false, std::memory_order_release);
    slot.seek_us.store(0, std::memory_order_release);
    slot.underrun_count.store(0, std::memory_order_release);
    slot.rebuffer_fade_in_rem.store(0, std::memory_order_release);
    slot.rebuffer_fade_in_total.store(0, std::memory_order_release);
    slot.steady_play_frames.store(0, std::memory_order_release);
    const bool is_stream = custom_io != nullptr;
    slot.rebuffer_target_frames.store(
        is_stream ? compute_rebuffer_target_frames(output_rate, 0) : 0,
        std::memory_order_release);
    slot.rebuffering.store(is_stream, std::memory_order_release);
    slot.opened.store(true, std::memory_order_release);
    slot.decode_thread = std::thread(decoder_loop, std::ref(slot));
    slot.stretch_thread = std::thread(stretch_loop, std::ref(slot));
    return true;
}

bool read_frame(PlaybackEngine &engine, SourceSlot &slot, float &left, float &right) {
    ScopedAudioReaderFlag guard(slot);
    if (slot.seek_pending.load(std::memory_order_acquire) ||
            slot.active_seek_generation.load(std::memory_order_acquire) !=
                    slot.seek_generation.load(std::memory_order_acquire)) {
        left = right = 0.0f;
        return false;
    }
    const bool is_stream = slot.custom_io != nullptr;
    const bool in_crossfade = engine.crossfading.load(std::memory_order_acquire);
    const size_t read = slot.read_frame.load(std::memory_order_relaxed);
    const size_t write = slot.write_frame.load(std::memory_order_acquire);
    if (is_stream && !in_crossfade && slot.rebuffering.load(std::memory_order_acquire)) {
        if (read == write && slot.input_exhausted.load(std::memory_order_acquire) &&
                !slot.seek_pending.load(std::memory_order_acquire) &&
                slot.active_seek_generation.load(std::memory_order_acquire) ==
                        slot.seek_generation.load(std::memory_order_acquire)) {
            slot.finished.store(true, std::memory_order_release);
        }
        left = right = 0.0f;
        return false;
    }
    if (read == write) {
        if (slot.input_exhausted.load(std::memory_order_acquire) &&
                !slot.seek_pending.load(std::memory_order_acquire) &&
                slot.active_seek_generation.load(std::memory_order_acquire) ==
                        slot.seek_generation.load(std::memory_order_acquire)) {
            slot.finished.store(true, std::memory_order_release);
        } else if (is_stream && !in_crossfade &&
                available_raw(slot) == 0 &&
                !slot.raw_input_exhausted.load(std::memory_order_acquire)) {
            const uint32_t next_underruns = slot.underrun_count.fetch_add(1, std::memory_order_acq_rel) + 1;
            slot.steady_play_frames.store(0, std::memory_order_release);
            slot.rebuffer_target_frames.store(
                compute_rebuffer_target_frames(slot.output_rate, next_underruns),
                std::memory_order_release);
            slot.rebuffering.store(true, std::memory_order_release);
        }
        left = right = 0.0f;
        return false;
    }
    const float raw_l = slot.ring[read * kOutputChannels];
    const float raw_r = slot.ring[read * kOutputChannels + 1];
    if (slot.reset_meter_filters.exchange(false, std::memory_order_acq_rel)) {
        slot.meter.reset_filters();
    }
    const bool norm_on = engine.norm_enabled.load(std::memory_order_relaxed);
    float target_linear = 1.0f;
    if (norm_on) {
        if (slot.has_static_analysis.load(std::memory_order_relaxed)) {
            const float target_gain_db = slot.normalization_gain_db.load(std::memory_order_relaxed);
            if (target_gain_db != slot.cached_norm_db) {
                slot.cached_norm_db = target_gain_db;
                slot.cached_norm_linear = std::pow(10.0f, target_gain_db / 20.0f);
            }
            target_linear = slot.cached_norm_linear;
        } else {
            target_linear = slot.meter.process_frame(
                raw_l,
                raw_r,
                engine.norm_target_lufs.load(std::memory_order_relaxed),
                engine.norm_prevent_clip.load(std::memory_order_relaxed)
            );
        }
    }
    slot.current_applied_gain += slot.gain_smooth_alpha * (target_linear - slot.current_applied_gain);
    float fade_env = 1.0f;
    const uint32_t fade_rem = slot.rebuffer_fade_in_rem.load(std::memory_order_relaxed);
    if (fade_rem > 0) {
        const uint32_t fade_total = std::max<uint32_t>(1, slot.rebuffer_fade_in_total.load(std::memory_order_relaxed));
        fade_env = static_cast<float>(fade_total - fade_rem + 1) / static_cast<float>(fade_total);
        slot.rebuffer_fade_in_rem.store(fade_rem - 1, std::memory_order_relaxed);
    }
    left = raw_l * slot.current_applied_gain * fade_env;
    right = raw_r * slot.current_applied_gain * fade_env;
    slot.current_pts_us.store(slot.ring_pts_us[read], std::memory_order_release);
    slot.has_rendered_pts.store(true, std::memory_order_release);
    slot.read_frame.store((read + 1) % kOutRingFrames, std::memory_order_seq_cst);
    notify_slot_out(slot);
    slot.rendered_frames.fetch_add(1, std::memory_order_relaxed);
    if (is_stream) {
        const int64_t steady = slot.steady_play_frames.fetch_add(1, std::memory_order_relaxed) + 1;
        const int64_t decay_frames = static_cast<int64_t>(std::max(8'000, slot.output_rate)) * 20;
        if (steady >= decay_frames && slot.underrun_count.load(std::memory_order_relaxed) > 0) {
            slot.underrun_count.store(0, std::memory_order_release);
            slot.steady_play_frames.store(0, std::memory_order_release);
        }
    }
    return true;
}

}  // namespace tune::player
