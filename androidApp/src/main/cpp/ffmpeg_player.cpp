#include <aaudio/AAudio.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <iterator>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "custom_io_bridge.h"
#include "dsp_and_loudness.h"
#include "player_engine.h"
#include "slot_decoder.h"

namespace tune::player {
namespace {

void throw_java(JNIEnv *env, const char *message) {
    jclass exception = env->FindClass("java/lang/IllegalStateException");
    if (exception != nullptr) env->ThrowNew(exception, message);
}

void wait_for_callback_quiescence(PlaybackEngine &engine) {
    if (engine.callback_depth.load(std::memory_order_acquire) == 0) return;
    engine.callback_waiters.fetch_add(1, std::memory_order_seq_cst);
    while (engine.callback_depth.load(std::memory_order_seq_cst) != 0) {
        const uint32_t seq = engine.callback_wake_seq.load(std::memory_order_acquire);
        if (engine.callback_depth.load(std::memory_order_acquire) == 0) break;
        futex_wait_uint32(engine.callback_wake_seq, seq, 5);
    }
    engine.callback_waiters.fetch_sub(1, std::memory_order_release);
}

void promote_gapless(PlaybackEngine &engine) {
    const int incoming = engine.preloaded_slot.exchange(kNoSlot, std::memory_order_acq_rel);
    if (incoming == kNoSlot) return;
    const int outgoing = engine.active_slot.exchange(incoming, std::memory_order_acq_rel);
    // Unlike a crossfade, the old source has already exhausted its ring.
    // It can be retired now and reclaimed by the subsequent preload.
    if (outgoing != kNoSlot) engine.slots[outgoing].stopping.store(true, std::memory_order_release);
    engine.transition_event.store(kTransitionGaplessPromoted, std::memory_order_release);
}

void finish_fade_in_callback(PlaybackEngine &engine) {
    const int outgoing = engine.outgoing_slot.exchange(kNoSlot, std::memory_order_acq_rel);
    if (outgoing != kNoSlot) engine.slots[outgoing].stopping.store(true, std::memory_order_release);
    engine.crossfading.store(false, std::memory_order_release);
}

aaudio_data_callback_result_t audio_callback(AAudioStream *, void *user, void *audio_data, int32_t frames) {
    auto &engine = *static_cast<PlaybackEngine *>(user);
    engine.callback_depth.fetch_add(1, std::memory_order_seq_cst);
    auto *output = static_cast<float *>(audio_data);
    const GlobalDspConfig *dsp = engine.dsp_config.load(std::memory_order_acquire);
    const uint64_t dsp_gen = dsp == nullptr ? 0 : dsp->generation;
    if (dsp_gen != engine.applied_dsp_generation) configure_eq(engine, dsp);
    const float preamp = dsp == nullptr ? 1.0f : dsp->preamp_linear;
    const float width = dsp == nullptr ? 1.0f : dsp->stereo_width;
    const bool limit_output = engine.norm_enabled.load(std::memory_order_relaxed) &&
        engine.norm_prevent_clip.load(std::memory_order_relaxed);
    float sum_sq_l = 0.0f;
    float sum_sq_r = 0.0f;
    float peak_l = 0.0f;
    float peak_r = 0.0f;
    float sum_low = 0.0f;
    float sum_mid = 0.0f;
    float sum_high = 0.0f;
    const float meter_sr = static_cast<float>(std::max(8'000, engine.output_rate));
    const float meter_alpha_low = std::min(1.0f, 2.0f * static_cast<float>(M_PI) * 240.0f / meter_sr);
    const float meter_alpha_high = meter_sr / (meter_sr + 2.0f * static_cast<float>(M_PI) * 2600.0f);
    for (int32_t i = 0; i < frames; ++i) {
        float left = 0.0f;
        float right = 0.0f;
        if (engine.playing.load(std::memory_order_relaxed)) {
            const int active = engine.active_slot.load(std::memory_order_acquire);
            if (active != kNoSlot) {
                if (engine.crossfading.load(std::memory_order_acquire)) {
                    const int outgoing = engine.outgoing_slot.load(std::memory_order_acquire);
                    float in_left, in_right, out_left, out_right;
                    read_frame(engine, engine.slots[active], in_left, in_right);
                    if (outgoing != kNoSlot) read_frame(engine, engine.slots[outgoing], out_left, out_right); else out_left = out_right = 0.0f;
                    const int64_t total = std::max<int64_t>(1, engine.fade_frames_total.load(std::memory_order_relaxed));
                    const int64_t at = std::min(engine.fade_frames_rendered.fetch_add(1, std::memory_order_relaxed), total);
                    const float phase = static_cast<float>(at) / static_cast<float>(total) * static_cast<float>(M_PI_2);
                    left = out_left * std::cos(phase) + in_left * std::sin(phase);
                    right = out_right * std::cos(phase) + in_right * std::sin(phase);
                    if (at + 1 >= total) finish_fade_in_callback(engine);
                } else if (!read_frame(engine, engine.slots[active], left, right)) {
                    const bool active_seek_settled =
                        !engine.slots[active].seek_pending.load(std::memory_order_acquire) &&
                        engine.slots[active].active_seek_generation.load(std::memory_order_acquire) ==
                            engine.slots[active].seek_generation.load(std::memory_order_acquire);
                    const bool active_finished =
                        active_seek_settled && engine.slots[active].finished.load(std::memory_order_acquire);
                    if (should_promote_gapless(
                            active_finished,
                            engine.preloaded_slot.load(std::memory_order_acquire) != kNoSlot)) {
                        promote_gapless(engine);
                        const int promoted = engine.active_slot.load(std::memory_order_acquire);
                        if (promoted != kNoSlot) read_frame(engine, engine.slots[promoted], left, right);
                    } else if (active_finished) {
                        engine.playing.store(false, std::memory_order_release);
                    }
                }
            }
        }
        const bool cassette_on = engine.cassette_mode_enabled.load(std::memory_order_relaxed);
        if (cassette_on && engine.playing.load(std::memory_order_relaxed)) {
            const size_t w = engine.cassette_delay_write;
            engine.cassette_delay_ring[w * kOutputChannels] = left;
            engine.cassette_delay_ring[w * kOutputChannels + 1] = right;
            const int spin_rem = engine.cassette_spindown_remaining.load(std::memory_order_relaxed);
            const bool scrub_on = engine.cassette_scrub_active.load(std::memory_order_relaxed);
            if (scrub_on || spin_rem > 0) {
                float target_pitch = 1.0f;
                float env_gain = 1.0f;
                float hiss_level = 0.0075f;
                if (spin_rem > 0) {
                    const int total = std::max(1, engine.cassette_spindown_total.load(std::memory_order_relaxed));
                    const float t = std::clamp(1.0f - static_cast<float>(spin_rem) / static_cast<float>(total), 0.0f, 1.0f);
                    target_pitch = 1.0f - 0.62f * t;
                    env_gain = std::cos(t * static_cast<float>(M_PI_2));
                    hiss_level = 0.0055f * (1.0f - 0.5f * t);
                    engine.cassette_spindown_remaining.fetch_sub(1, std::memory_order_relaxed);
                } else {
                    target_pitch = std::clamp(engine.cassette_scrub_pitch.load(std::memory_order_relaxed), 0.65f, 1.85f);
                }
                engine.cassette_active_pitch += 0.006f * (target_pitch - engine.cassette_active_pitch);
                constexpr double kGrainFrames = 2048.0;
                engine.cassette_phase_u += (1.0 - static_cast<double>(engine.cassette_active_pitch)) / kGrainFrames;
                engine.cassette_phase_u -= std::floor(engine.cassette_phase_u);
                const double u1 = engine.cassette_phase_u;
                double u2 = u1 + 0.5;
                if (u2 >= 1.0) u2 -= 1.0;
                const double d1 = 16.0 + u1 * kGrainFrames;
                const double d2 = 16.0 + u2 * kGrainFrames;
                const float w1 = 1.0f - static_cast<float>(std::abs(2.0 * u1 - 1.0));
                const float w2 = 1.0f - w1;
                float l1 = 0.0f, r1 = 0.0f, l2 = 0.0f, r2 = 0.0f;
                sample_cassette_delay(engine, w, d1, l1, r1);
                sample_cassette_delay(engine, w, d2, l2, r2);
                const float shifted_l = l1 * w1 + l2 * w2;
                const float shifted_r = r1 * w1 + r2 * w2;
                engine.cassette_tone_lp_l += 0.34f * (shifted_l - engine.cassette_tone_lp_l);
                engine.cassette_tone_lp_r += 0.34f * (shifted_r - engine.cassette_tone_lp_r);
                const float n1 = next_white_noise(engine.fun_rng);
                const float n2 = next_white_noise(engine.fun_rng);
                engine.cassette_hiss_lp_l += 0.28f * (n1 - engine.cassette_hiss_lp_l);
                engine.cassette_hiss_lp_r += 0.28f * (n2 - engine.cassette_hiss_lp_r);
                left = engine.cassette_tone_lp_l * env_gain + engine.cassette_hiss_lp_l * hiss_level;
                right = engine.cassette_tone_lp_r * env_gain + engine.cassette_hiss_lp_r * hiss_level;
            } else {
                engine.cassette_active_pitch = 1.0f;
                engine.cassette_phase_u = 0.0;
                engine.cassette_tone_lp_l = left;
                engine.cassette_tone_lp_r = right;
            }
            engine.cassette_delay_write = (w + 1) % PlaybackEngine::kCassetteDelayFrames;
        }
        for (auto &filter : engine.eq_filters) {
            if (!filter.active) continue;
            left = filter_sample(left, filter.left_z1, filter.left_z2, filter);
            right = filter_sample(right, filter.right_z1, filter.right_z2, filter);
        }
        const float mid = (left + right) * 0.5f;
        const float side = (left - right) * 0.5f * width;
        engine.applied_focus_gain = next_focus_gain(
            engine.applied_focus_gain,
            engine.focus_gain.load(std::memory_order_relaxed),
            engine.output_rate
        );
        float out_l = (mid + side) * preamp * engine.applied_focus_gain;
        float out_r = (mid - side) * preamp * engine.applied_focus_gain;
        const int radio_rem = engine.radio_crosstalk_remaining.load(std::memory_order_relaxed);
        if (radio_rem > 0 && engine.playing.load(std::memory_order_relaxed)) {
            const int radio_total = std::max(1, engine.radio_crosstalk_total.load(std::memory_order_relaxed));
            const float t = std::clamp(1.0f - static_cast<float>(radio_rem) / static_cast<float>(radio_total), 0.0f, 1.0f);
            const float static_env = std::sin(static_cast<float>(M_PI) * t);
            const float music_mix = std::clamp((t - 0.14f) / 0.60f, 0.0f, 1.0f);
            const float nl = next_white_noise(engine.fun_rng);
            const float nr = next_white_noise(engine.fun_rng);
            const float hpl = nl - engine.radio_prev_noise_l;
            const float hpr = nr - engine.radio_prev_noise_r;
            engine.radio_prev_noise_l = nl;
            engine.radio_prev_noise_r = nr;
            engine.radio_bp_l += 0.22f * (hpl - engine.radio_bp_l);
            engine.radio_bp_r += 0.22f * (hpr - engine.radio_bp_r);
            const float carrier_hz = 1550.0f + 780.0f * t;
            engine.radio_carrier_phase += 2.0f * static_cast<float>(M_PI) * carrier_hz / static_cast<float>(std::max(8'000, engine.output_rate));
            if (engine.radio_carrier_phase > 2.0f * static_cast<float>(M_PI)) {
                engine.radio_carrier_phase -= 2.0f * static_cast<float>(M_PI);
            }
            const float carrier = std::sin(engine.radio_carrier_phase) * 0.0042f * static_env;
            const float radio_l = engine.radio_bp_l * 0.018f * static_env + carrier;
            const float radio_r = engine.radio_bp_r * 0.018f * static_env + carrier * 0.85f;
            out_l = out_l * music_mix + radio_l;
            out_r = out_r * music_mix + radio_r;
            engine.radio_crosstalk_remaining.fetch_sub(1, std::memory_order_relaxed);
        }
        if (limit_output) {
            out_l = soft_knee_limit(out_l);
            out_r = soft_knee_limit(out_r);
        }
        output[i * kOutputChannels] = out_l;
        output[i * kOutputChannels + 1] = out_r;
        sum_sq_l += out_l * out_l;
        sum_sq_r += out_r * out_r;
        const float abs_l = std::abs(out_l);
        const float abs_r = std::abs(out_r);
        if (abs_l > peak_l) peak_l = abs_l;
        if (abs_r > peak_r) peak_r = abs_r;
        const float mono = 0.5f * (out_l + out_r);
        engine.meter_lp_state += meter_alpha_low * (mono - engine.meter_lp_state);
        const float band_low = engine.meter_lp_state;
        const float band_high = meter_alpha_high * (engine.meter_hp_state + mono - engine.meter_hp_prev_in);
        engine.meter_hp_prev_in = mono;
        engine.meter_hp_state = band_high;
        const float band_mid = mono - band_low - band_high;
        sum_low += band_low * band_low;
        sum_mid += band_mid * band_mid;
        sum_high += band_high * band_high;
    }
    if (frames > 0) {
        const float inv_n = 1.0f / static_cast<float>(frames);
        engine.meter_rms_l.store(std::sqrt(sum_sq_l * inv_n), std::memory_order_relaxed);
        engine.meter_rms_r.store(std::sqrt(sum_sq_r * inv_n), std::memory_order_relaxed);
        engine.meter_peak_l.store(peak_l, std::memory_order_relaxed);
        engine.meter_peak_r.store(peak_r, std::memory_order_relaxed);
        engine.meter_band_low.store(std::sqrt(sum_low * inv_n), std::memory_order_relaxed);
        engine.meter_band_mid.store(std::sqrt(sum_mid * inv_n), std::memory_order_relaxed);
        engine.meter_band_high.store(std::sqrt(sum_high * inv_n), std::memory_order_relaxed);
    }
    engine.callback_depth.fetch_sub(1, std::memory_order_seq_cst);
    if (engine.callback_waiters.load(std::memory_order_seq_cst) > 0) {
        engine.callback_wake_seq.fetch_add(1, std::memory_order_release);
        futex_wake_all(engine.callback_wake_seq);
    }
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void error_callback(AAudioStream *, void *user, aaudio_result_t error) {
    auto &engine = *static_cast<PlaybackEngine *>(user);
    if (error == AAUDIO_ERROR_DISCONNECTED) {
        engine.output_disconnected.store(true, std::memory_order_release);
        engine.playing.store(false, std::memory_order_release);
    }
}

bool open_output(PlaybackEngine &engine, std::string &error) {
    if (engine.stream != nullptr) return true;
    AAudioStreamBuilder *builder = nullptr;
    AAudio_createStreamBuilder(&builder);
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(builder, kOutputChannels);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_POWER_SAVING);
    AAudioStreamBuilder_setDataCallback(builder, audio_callback, &engine);
    AAudioStreamBuilder_setErrorCallback(builder, error_callback, &engine);
    const aaudio_result_t result = AAudioStreamBuilder_openStream(builder, &engine.stream);
    AAudioStreamBuilder_delete(builder);
    if (result != AAUDIO_OK) {
        error = "AAudio output is unavailable";
        return false;
    }
    engine.output_rate = AAudioStream_getSampleRate(engine.stream);
    const int32_t burst = AAudioStream_getFramesPerBurst(engine.stream);
    const size_t safe_burst = burst > 0 ? static_cast<size_t>(burst) : 1'024;
    const size_t out_ahead = burst > 0
        ? std::clamp<size_t>(safe_burst * 6, kDefaultMaxOutAheadFrames, 32'768)
        : kDefaultMaxOutAheadFrames;
    engine.slots[0].output_burst.store(safe_burst, std::memory_order_relaxed);
    engine.slots[1].output_burst.store(safe_burst, std::memory_order_relaxed);
    engine.slots[0].max_out_ahead_frames.store(out_ahead, std::memory_order_relaxed);
    engine.slots[1].max_out_ahead_frames.store(out_ahead, std::memory_order_relaxed);
    return true;
}

void close_output(PlaybackEngine &engine) {
    if (engine.stream != nullptr) {
        AAudioStream_requestStop(engine.stream);
        AAudioStream_close(engine.stream);
        engine.stream = nullptr;
    }
}

void snap_fade(PlaybackEngine &engine) {
    if (!engine.crossfading.exchange(false, std::memory_order_acq_rel)) return;
    const int outgoing = engine.outgoing_slot.exchange(kNoSlot, std::memory_order_acq_rel);
    if (outgoing != kNoSlot) engine.slots[outgoing].stopping.store(true, std::memory_order_release);
}

void quiesce_and_clear_all_slots(PlaybackEngine &engine) {
    snap_fade(engine);
    engine.playing.store(false, std::memory_order_release);
    engine.active_slot.store(kNoSlot, std::memory_order_release);
    engine.preloaded_slot.store(kNoSlot, std::memory_order_release);
    engine.outgoing_slot.store(kNoSlot, std::memory_order_release);
    wait_for_callback_quiescence(engine);
    release_slot(engine.slots[0]);
    release_slot(engine.slots[1]);
}

void destroy_engine(PlaybackEngine &engine) {
    engine.playing.store(false, std::memory_order_release);
    engine.active_slot.store(kNoSlot, std::memory_order_release);
    engine.preloaded_slot.store(kNoSlot, std::memory_order_release);
    engine.outgoing_slot.store(kNoSlot, std::memory_order_release);
    for (auto &slot : engine.slots) slot.stopping.store(true, std::memory_order_release);
    close_output(engine);
    wait_for_callback_quiescence(engine);
    for (auto &slot : engine.slots) release_slot(slot);
}

int idle_slot_for_preload(PlaybackEngine &engine) {
    const int active = engine.active_slot.load(std::memory_order_acquire);
    const int preloaded = engine.preloaded_slot.load(std::memory_order_acquire);
    const int outgoing = engine.outgoing_slot.load(std::memory_order_acquire);
    // The outgoing slot remains readable for the entire fade. It must not
    // be selected for another preload until the callback has retired it.
    for (int i = 0; i < 2; ++i) if (i != active && i != preloaded && i != outgoing) return i;
    return kNoSlot;
}

}  // namespace
}  // namespace tune::player

using namespace tune::player;

extern "C" JNIEXPORT jlong JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeCreate(JNIEnv *, jclass) {
    auto *engine = new PlaybackEngine();
    auto config = std::make_unique<GlobalDspConfig>();
    config->generation = ++engine->next_dsp_generation;
    engine->dsp_config.store(config.get(), std::memory_order_release);
    engine->dsp_configs.push_back(std::move(config));
    return reinterpret_cast<jlong>(engine);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeDestroy(JNIEnv *, jclass, jlong value) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr) return;
    destroy_engine(*engine);
    delete engine;
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePrepare(
        JNIEnv *env, jclass, jlong value, jint fd, jfloat gain, jboolean has_static_analysis) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr) {
        close(fd);
        throw_java(env, "Player is closed");
        return;
    }
    std::string error;
    if (!open_output(*engine, error)) {
        close(fd);
        throw_java(env, error.empty() ? "AAudio output is unavailable" : error.c_str());
        return;
    }
    quiesce_and_clear_all_slots(*engine);
    if (!open_slot(engine->slots[0], fd, engine->output_rate, gain, has_static_analysis == JNI_TRUE, error)) {
        close(fd);
        throw_java(env, error.empty() ? "Player is closed" : error.c_str());
        return;
    }
    close(fd);
    engine->active_slot.store(0, std::memory_order_release);
    engine->output_disconnected.store(false, std::memory_order_release);
    engine->transition_event.store(kTransitionNone, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePrepareStream(
        JNIEnv *env, jclass, jlong value, jobject source, jobject direct_buffer, jfloat gain, jboolean has_static_analysis) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr) {
        throw_java(env, "Player is closed");
        return;
    }
    std::string error;
    if (!open_output(*engine, error)) {
        throw_java(env, error.empty() ? "AAudio output is unavailable" : error.c_str());
        return;
    }
    quiesce_and_clear_all_slots(*engine);
    CustomIoBridge *bridge = create_custom_io(env, source, direct_buffer, &engine->slots[0].stopping, error);
    if (bridge == nullptr ||
            !open_slot(engine->slots[0], -1, engine->output_rate, gain, has_static_analysis == JNI_TRUE, error, bridge)) {
        throw_java(env, error.empty() ? "Unable to open audio stream" : error.c_str());
        return;
    }
    engine->active_slot.store(0, std::memory_order_release);
    engine->output_disconnected.store(false, std::memory_order_release);
    engine->transition_event.store(kTransitionNone, std::memory_order_release);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePreload(
        JNIEnv *env, jclass, jlong value, jint fd, jfloat gain, jboolean has_static_analysis) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    std::string error;
    if (engine == nullptr || engine->active_slot.load() == kNoSlot) {
        close(fd);
        throw_java(env, "Player is not prepared");
        return JNI_FALSE;
    }
    if (engine->preloaded_slot.load() != kNoSlot) {
        const int previous = engine->preloaded_slot.exchange(kNoSlot);
        wait_for_callback_quiescence(*engine);
        release_slot(engine->slots[previous]);
    }
    const int target = idle_slot_for_preload(*engine);
    wait_for_callback_quiescence(*engine);
    if (target == kNoSlot) {
        close(fd);
        throw_java(env, "No idle source slot");
        return JNI_FALSE;
    }
    release_slot(engine->slots[target]);
    if (!open_slot(engine->slots[target], fd, engine->output_rate, gain, has_static_analysis == JNI_TRUE, error)) {
        close(fd);
        throw_java(env, error.empty() ? "Unable to preload source" : error.c_str());
        return JNI_FALSE;
    }
    close(fd);
    engine->preloaded_slot.store(target, std::memory_order_release);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePreloadStream(
        JNIEnv *env, jclass, jlong value, jobject source, jobject direct_buffer, jfloat gain, jboolean has_static_analysis) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    std::string error;
    if (engine == nullptr || engine->active_slot.load() == kNoSlot) {
        throw_java(env, "Player is not prepared");
        return JNI_FALSE;
    }
    if (engine->preloaded_slot.load() != kNoSlot) {
        const int previous = engine->preloaded_slot.exchange(kNoSlot);
        wait_for_callback_quiescence(*engine);
        release_slot(engine->slots[previous]);
    }
    const int target = idle_slot_for_preload(*engine);
    wait_for_callback_quiescence(*engine);
    if (target == kNoSlot) {
        throw_java(env, "No idle source slot");
        return JNI_FALSE;
    }
    release_slot(engine->slots[target]);
    CustomIoBridge *bridge = create_custom_io(env, source, direct_buffer, &engine->slots[target].stopping, error);
    if (bridge == nullptr ||
            !open_slot(engine->slots[target], -1, engine->output_rate, gain, has_static_analysis == JNI_TRUE, error, bridge)) {
        throw_java(env, error.empty() ? "Unable to preload audio stream" : error.c_str());
        return JNI_FALSE;
    }
    engine->preloaded_slot.store(target, std::memory_order_release);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSetNormalizationConfig(
        JNIEnv *, jclass, jlong value, jboolean enabled, jfloat target_lufs, jboolean prevent_clip) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr) return;
    engine->norm_enabled.store(enabled == JNI_TRUE, std::memory_order_release);
    engine->norm_target_lufs.store(std::clamp(target_lufs, -30.0f, -5.0f), std::memory_order_release);
    engine->norm_prevent_clip.store(prevent_clip == JNI_TRUE, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSetNormalizationGains(
        JNIEnv *, jclass, jlong value, jfloat active_gain, jboolean active_has_static,
        jfloat preloaded_gain, jboolean preloaded_has_static) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr) return;
    const int active = engine->active_slot.load(std::memory_order_acquire);
    if (active != kNoSlot) {
        engine->slots[active].normalization_gain_db.store(active_gain, std::memory_order_release);
        engine->slots[active].has_static_analysis.store(active_has_static == JNI_TRUE, std::memory_order_release);
    }
    const int preloaded = engine->preloaded_slot.load(std::memory_order_acquire);
    if (preloaded != kNoSlot) {
        engine->slots[preloaded].normalization_gain_db.store(preloaded_gain, std::memory_order_release);
        engine->slots[preloaded].has_static_analysis.store(preloaded_has_static == JNI_TRUE, std::memory_order_release);
    }
}

extern "C" JNIEXPORT jfloatArray JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeAnalyzeFd(
        JNIEnv *env, jclass, jint fd) {
    float lufs = -14.0f;
    float peak = 0.0f;
    const bool ok = analyze_loudness_internal(fd, nullptr, lufs, peak);
    close(fd);
    if (!ok) return nullptr;
    jfloatArray out = env->NewFloatArray(2);
    if (out == nullptr) return nullptr;
    jfloat vals[2] = {lufs, peak};
    env->SetFloatArrayRegion(out, 0, 2, vals);
    return out;
}

extern "C" JNIEXPORT jlong JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeCreateAnalyzeCancelFlag(
        JNIEnv *, jclass) {
    return reinterpret_cast<jlong>(new std::atomic<bool>(false));
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeCancelAnalyze(
        JNIEnv *, jclass, jlong flag_handle) {
    auto *flag = reinterpret_cast<std::atomic<bool> *>(flag_handle);
    if (flag != nullptr) {
        flag->store(true, std::memory_order_release);
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeDestroyAnalyzeCancelFlag(
        JNIEnv *, jclass, jlong flag_handle) {
    delete reinterpret_cast<std::atomic<bool> *>(flag_handle);
}

extern "C" JNIEXPORT jfloatArray JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeAnalyzeStream(
        JNIEnv *env, jclass, jobject source, jobject direct_buffer, jlong cancel_flag_handle) {
    std::string error;
    auto *cancel_flag = reinterpret_cast<std::atomic<bool> *>(cancel_flag_handle);
    std::atomic<bool> fallback_stop{false};
    std::atomic<bool> *effective_stop = cancel_flag != nullptr ? cancel_flag : &fallback_stop;
    CustomIoBridge *bridge = create_custom_io(env, source, direct_buffer, effective_stop, error);
    if (bridge == nullptr) return nullptr;
    float lufs = -14.0f;
    float peak = 0.0f;
    if (!analyze_loudness_internal(-1, bridge, lufs, peak, effective_stop)) return nullptr;
    jfloatArray out = env->NewFloatArray(2);
    if (out == nullptr) return nullptr;
    jfloat vals[2] = {lufs, peak};
    env->SetFloatArrayRegion(out, 0, 2, vals);
    return out;
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSetFocusGain(
        JNIEnv *, jclass, jlong value, jfloat gain) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine != nullptr) engine->focus_gain.store(std::clamp(gain, 0.0f, 1.0f), std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeClearPreloaded(
        JNIEnv *, jclass, jlong value) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr) return;
    const int slot = engine->preloaded_slot.exchange(kNoSlot);
    if (slot != kNoSlot) {
        wait_for_callback_quiescence(*engine);
        release_slot(engine->slots[slot]);
    }
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeHasPreloaded(
        JNIEnv *, jclass, jlong value) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    return engine != nullptr && engine->preloaded_slot.load(std::memory_order_acquire) != kNoSlot;
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeBeginCrossfade(
        JNIEnv *, jclass, jlong value, jlong duration_ms) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr || engine->crossfading.load() || engine->preloaded_slot.load() == kNoSlot) return;
    const int incoming = engine->preloaded_slot.exchange(kNoSlot);
    const int outgoing = engine->active_slot.exchange(incoming);
    engine->outgoing_slot.store(outgoing, std::memory_order_release);
    engine->fade_frames_total.store(std::max<int64_t>(1, duration_ms * engine->output_rate / 1000), std::memory_order_release);
    engine->fade_frames_rendered.store(0, std::memory_order_release);
    engine->crossfading.store(true, std::memory_order_release);
    engine->transition_event.store(kTransitionCrossfadeStarted, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeFinishCrossfade(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e != nullptr) snap_fade(*e);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSnapCrossfade(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e != nullptr) snap_fade(*e);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeIsCrossfading(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    return e != nullptr && e->crossfading.load();
}

extern "C" JNIEXPORT jint JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeConsumeTransition(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    return e == nullptr ? kTransitionNone : e->transition_event.exchange(kTransitionNone);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSetGlobalDspConfig(
        JNIEnv *env, jclass, jlong value, jfloat preamp, jfloat width, jfloatArray eq) {
    auto *engine = reinterpret_cast<PlaybackEngine *>(value);
    if (engine == nullptr) return;
    auto config = std::make_unique<GlobalDspConfig>();
    config->preamp_gain_db = preamp;
    config->preamp_linear = std::pow(10.0f, preamp / 20.0f);
    config->stereo_width = width;
    if (eq != nullptr) {
        const jsize count = std::min<jsize>(env->GetArrayLength(eq), kEqBands);
        env->GetFloatArrayRegion(eq, 0, count, config->eq_band_gains_db);
    }
    std::vector<std::unique_ptr<GlobalDspConfig>> retired;
    {
        std::lock_guard<std::mutex> lock(engine->dsp_write_mutex);
        config->generation = ++engine->next_dsp_generation;
        const GlobalDspConfig *raw = config.get();
        engine->dsp_configs.push_back(std::move(config));
        engine->dsp_config.store(raw, std::memory_order_seq_cst);
        if (engine->dsp_configs.size() > 1) {
            if (engine->callback_depth.load(std::memory_order_seq_cst) == 0) {
                engine->dsp_configs.erase(engine->dsp_configs.begin(), engine->dsp_configs.end() - 1);
            } else if (engine->dsp_configs.size() > 32) {
                retired.reserve(engine->dsp_configs.size() - 1);
                retired.insert(
                    retired.end(),
                    std::make_move_iterator(engine->dsp_configs.begin()),
                    std::make_move_iterator(engine->dsp_configs.end() - 1));
                engine->dsp_configs.erase(engine->dsp_configs.begin(), engine->dsp_configs.end() - 1);
            }
        }
    }
    if (!retired.empty()) {
        wait_for_callback_quiescence(*engine);
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePlay(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e != nullptr && e->stream != nullptr) {
        e->playing.store(true);
        AAudioStream_requestStart(e->stream);
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePause(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e != nullptr) {
        snap_fade(*e);
        e->playing.store(false);
        if (e->stream != nullptr) AAudioStream_requestPause(e->stream);
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeStop(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e != nullptr) {
        snap_fade(*e);
        e->playing.store(false);
        if (e->stream != nullptr) AAudioStream_requestPause(e->stream);
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSetSpeed(
        JNIEnv *, jclass, jlong value, jfloat speed) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e == nullptr) return;
    const float clamped = std::clamp(speed, 0.5f, 2.0f);
    e->slots[0].speed.store(clamped, std::memory_order_release);
    e->slots[1].speed.store(clamped, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSeekTo(
        JNIEnv *env, jclass, jlong value, jlong ms) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e == nullptr) return;
    snap_fade(*e);
    const int active = e->active_slot.load(std::memory_order_acquire);
    if (active == kNoSlot) return;
    auto &s = e->slots[active];
    const int64_t target_us = std::max<int64_t>(0, ms) * 1000;
    s.position_base_us.store(target_us, std::memory_order_release);
    s.current_pts_us.store(target_us, std::memory_order_release);
    s.has_rendered_pts.store(false, std::memory_order_release);
    s.rendered_frames.store(0, std::memory_order_release);
    s.seek_us.store(target_us, std::memory_order_release);
    s.reset_meter_filters.store(true, std::memory_order_release);
    s.input_exhausted.store(false, std::memory_order_release);
    s.finished.store(false, std::memory_order_release);
    s.rebuffering.store(false, std::memory_order_release);
    s.rebuffer_fade_in_rem.store(0, std::memory_order_release);
    s.steady_play_frames.store(0, std::memory_order_release);
    const uint64_t next_gen = s.seek_generation.fetch_add(1, std::memory_order_seq_cst) + 1;
    s.seek_pending.store(true, std::memory_order_seq_cst);
    notify_slot_state(s);
    notify_slot_out(s, true);
    abort_custom_io_seek(env, s.custom_io, next_gen);
}

extern "C" JNIEXPORT jlong JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeDurationMs(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    const int i = e == nullptr ? kNoSlot : e->active_slot.load();
    auto *s = i == kNoSlot ? nullptr : &e->slots[i];
    return s != nullptr && s->format != nullptr && s->format->duration > 0 ? s->format->duration / 1000 : 0;
}

extern "C" JNIEXPORT jlong JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePositionMs(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    const int i = e == nullptr ? kNoSlot : e->active_slot.load();
    if (i == kNoSlot) return 0;
    auto &s = e->slots[i];
    const bool seek_settled =
        !s.seek_pending.load(std::memory_order_acquire) &&
        s.active_seek_generation.load(std::memory_order_acquire) ==
            s.seek_generation.load(std::memory_order_acquire);
    if (seek_settled && s.has_rendered_pts.load(std::memory_order_acquire)) {
        return std::max<int64_t>(0, s.current_pts_us.load(std::memory_order_acquire) / 1000);
    }
    return (s.position_base_us.load(std::memory_order_acquire) +
            av_rescale(s.rendered_frames.load(std::memory_order_acquire), AV_TIME_BASE, s.output_rate)) / 1000;
}

extern "C" JNIEXPORT jlong JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePreloadedDurationMs(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    const int i = e == nullptr ? kNoSlot : e->preloaded_slot.load();
    auto *s = i == kNoSlot ? nullptr : &e->slots[i];
    return s != nullptr && s->format != nullptr && s->format->duration > 0 ? s->format->duration / 1000 : 0;
}

extern "C" JNIEXPORT jlong JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativePreloadedPositionMs(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    const int i = e == nullptr ? kNoSlot : e->preloaded_slot.load();
    if (i == kNoSlot) return 0;
    auto &s = e->slots[i];
    const bool seek_settled =
        !s.seek_pending.load(std::memory_order_acquire) &&
        s.active_seek_generation.load(std::memory_order_acquire) ==
            s.seek_generation.load(std::memory_order_acquire);
    if (seek_settled && s.has_rendered_pts.load(std::memory_order_acquire)) {
        return std::max<int64_t>(0, s.current_pts_us.load(std::memory_order_acquire) / 1000);
    }
    return (s.position_base_us.load(std::memory_order_acquire) +
            av_rescale(s.rendered_frames.load(std::memory_order_acquire), AV_TIME_BASE, s.output_rate)) / 1000;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeIsFinished(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    const int i = e == nullptr ? kNoSlot : e->active_slot.load();
    if (i == kNoSlot) return JNI_FALSE;
    auto &s = e->slots[i];
    const bool seek_settled =
        !s.seek_pending.load(std::memory_order_acquire) &&
        s.active_seek_generation.load(std::memory_order_acquire) ==
            s.seek_generation.load(std::memory_order_acquire);
    return seek_settled && s.finished.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeIsBuffering(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    const int i = e == nullptr ? kNoSlot : e->active_slot.load(std::memory_order_acquire);
    if (i == kNoSlot) return JNI_FALSE;
    auto &s = e->slots[i];
    if (s.custom_io == nullptr) return JNI_FALSE;
    const bool seek_settled =
        !s.seek_pending.load(std::memory_order_acquire) &&
        s.active_seek_generation.load(std::memory_order_acquire) ==
            s.seek_generation.load(std::memory_order_acquire);
    if (seek_settled && s.finished.load(std::memory_order_acquire)) return JNI_FALSE;
    return (!seek_settled || s.rebuffering.load(std::memory_order_acquire)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeBufferedAheadMs(JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    const int i = e == nullptr ? kNoSlot : e->active_slot.load(std::memory_order_acquire);
    if (i == kNoSlot) return 0;
    auto &s = e->slots[i];
    const bool seek_settled =
        !s.seek_pending.load(std::memory_order_acquire) &&
        s.active_seek_generation.load(std::memory_order_acquire) ==
            s.seek_generation.load(std::memory_order_acquire);
    if (!seek_settled) return 0;
    const size_t total_frames = available_raw(s) + available_out(s);
    const int64_t rate = std::max(8'000, s.output_rate);
    return static_cast<jlong>((static_cast<int64_t>(total_frames) * 1000LL) / rate);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeIsOutputDisconnected(
        JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    return e != nullptr && e->output_disconnected.load();
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSetCassetteEnabled(
        JNIEnv *, jclass, jlong value, jboolean enabled) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e == nullptr) return;
    const bool on = enabled == JNI_TRUE;
    e->cassette_mode_enabled.store(on, std::memory_order_release);
    if (!on) {
        e->cassette_scrub_active.store(false, std::memory_order_release);
        e->cassette_spindown_remaining.store(0, std::memory_order_release);
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeSetCassetteScrub(
        JNIEnv *, jclass, jlong value, jboolean active, jfloat pitch) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e == nullptr) return;
    e->cassette_scrub_pitch.store(std::clamp(pitch, 0.65f, 1.85f), std::memory_order_release);
    e->cassette_scrub_active.store(active == JNI_TRUE, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeTriggerCassetteSpinDown(
        JNIEnv *, jclass, jlong value, jint duration_ms) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e == nullptr) return;
    const int samples = std::max(1, static_cast<int>(static_cast<int64_t>(std::clamp(duration_ms, 40, 800)) * e->output_rate / 1000));
    e->cassette_spindown_total.store(samples, std::memory_order_release);
    e->cassette_spindown_remaining.store(samples, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeCancelCassetteSpinDown(
        JNIEnv *, jclass, jlong value) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e != nullptr) e->cassette_spindown_remaining.store(0, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeTriggerRadioCrosstalk(
        JNIEnv *, jclass, jlong value, jint duration_ms) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e == nullptr) return;
    const int samples = std::max(1, static_cast<int>(static_cast<int64_t>(std::clamp(duration_ms, 100, 1500)) * e->output_rate / 1000));
    e->radio_crosstalk_total.store(samples, std::memory_order_release);
    e->radio_crosstalk_remaining.store(samples, std::memory_order_release);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_exodidio_tune_player_FfmpegDecoder_nativeReadAudioLevels(
        JNIEnv *env, jclass, jlong value, jfloatArray out_levels) {
    auto *e = reinterpret_cast<PlaybackEngine *>(value);
    if (e == nullptr || out_levels == nullptr) return JNI_FALSE;
    if (env->GetArrayLength(out_levels) < 7) return JNI_FALSE;
    float buf[7] = {0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f};
    if (e->playing.load(std::memory_order_relaxed)) {
        buf[0] = e->meter_rms_l.load(std::memory_order_relaxed);
        buf[1] = e->meter_rms_r.load(std::memory_order_relaxed);
        buf[2] = e->meter_peak_l.load(std::memory_order_relaxed);
        buf[3] = e->meter_peak_r.load(std::memory_order_relaxed);
        buf[4] = e->meter_band_low.load(std::memory_order_relaxed);
        buf[5] = e->meter_band_mid.load(std::memory_order_relaxed);
        buf[6] = e->meter_band_high.load(std::memory_order_relaxed);
    }
    env->SetFloatArrayRegion(out_levels, 0, 7, buf);
    return JNI_TRUE;
}
