#pragma once

#include <aaudio/AAudio.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <climits>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

#ifdef __linux__
#include <linux/futex.h>
#include <sys/syscall.h>
#include <unistd.h>
#endif

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libswresample/swresample.h>
}

#include "custom_io_bridge.h"

namespace tune::player {

constexpr int kOutputChannels = 2;
constexpr int kEqBands = 10;
constexpr size_t kRingFrames = 240'000;
constexpr size_t kOutRingFrames = 65'536;
constexpr size_t kDefaultMaxOutAheadFrames = 16'384;
constexpr size_t kMaxDecodeAheadFrames = 192'000;
static_assert(kMaxDecodeAheadFrames < kRingFrames);

constexpr int kNoSlot = -1;
constexpr int kTransitionNone = 0;
constexpr int kTransitionGaplessPromoted = 1;
constexpr int kTransitionCrossfadeStarted = 2;
constexpr int kFocusDuckFadeOutMs = 120;
constexpr int kFocusDuckFadeInMs = 240;

constexpr float kEqFrequenciesHz[kEqBands] = {
    32.0f, 64.0f, 125.0f, 250.0f, 500.0f, 1000.0f, 2000.0f, 4000.0f, 8000.0f, 16000.0f
};

constexpr float next_focus_gain(float current, float target, int output_rate) {
    const int duration_ms = target < current ? kFocusDuckFadeOutMs : kFocusDuckFadeInMs;
    const float step = 1.0f / static_cast<float>(std::max(1, output_rate * duration_ms / 1000));
    return target < current ? std::max(target, current - step) : std::min(target, current + step);
}

static_assert(next_focus_gain(1.0f, 0.2f, 48'000) < 1.0f);
static_assert(next_focus_gain(0.2f, 1.0f, 48'000) > 0.2f);

constexpr bool should_promote_gapless(bool active_finished, bool has_preloaded) {
    return active_finished && has_preloaded;
}

static_assert(!should_promote_gapless(false, true));
static_assert(should_promote_gapless(true, true));

constexpr size_t compute_rebuffer_target_frames(int output_rate, uint32_t underrun_count) {
    const size_t safe_rate = static_cast<size_t>(std::max(8'000, output_rate));
    const size_t max_safe = kMaxDecodeAheadFrames - 8'192;
    size_t target = 0;
    if (underrun_count == 0) {
        target = (safe_rate * 2) / 5; // 0.40s fast start / seek cushion
    } else if (underrun_count == 1) {
        target = (safe_rate * 3) / 2; // 1.50s first rebuffer
    } else if (underrun_count == 2) {
        target = (safe_rate * 5) / 2; // 2.50s second rebuffer
    } else {
        target = safe_rate * 3;       // 3.00s persistent poor network
    }
    return std::clamp<size_t>(target, 4'096, max_safe);
}

static_assert(compute_rebuffer_target_frames(48'000, 0) == 19'200);
static_assert(compute_rebuffer_target_frames(48'000, 1) == 72'000);
static_assert(compute_rebuffer_target_frames(48'000, 2) == 120'000);
static_assert(compute_rebuffer_target_frames(48'000, 3) == 144'000);
static_assert(compute_rebuffer_target_frames(192'000, 3) <= kMaxDecodeAheadFrames - 8'192);

struct GlobalDspConfig {
    uint64_t generation = 0;
    float preamp_gain_db = 0.0f;
    float preamp_linear = 1.0f;
    float stereo_width = 1.0f;
    float eq_band_gains_db[kEqBands]{};
};

struct Biquad {
    bool active = false;
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f, a1 = 0.0f, a2 = 0.0f;
    float left_z1 = 0.0f, left_z2 = 0.0f, right_z1 = 0.0f, right_z2 = 0.0f;

    void reset_state() {
        left_z1 = left_z2 = right_z1 = right_z2 = 0.0f;
    }
};

inline float filter_sample(float input, float &z1, float &z2, const Biquad &filter) {
    const float output = filter.b0 * input + z1;
    z1 = filter.b1 * input - filter.a1 * output + z2;
    z2 = filter.b2 * input - filter.a2 * output;
    return output;
}

inline float soft_knee_limit(float sample) {
    constexpr float kThreshold = 0.8912509f; // -1.0 dBFS
    constexpr float kCeiling = 0.9885531f;   // -0.1 dBFS
    constexpr float kHeadroom = kCeiling - kThreshold;
    const float mag = std::abs(sample);
    if (mag <= kThreshold) return sample;
    const float limited = kThreshold + kHeadroom * std::tanh((mag - kThreshold) / kHeadroom);
    return std::copysign(limited, sample);
}

inline float next_white_noise(uint32_t &state) {
    state ^= state << 13;
    state ^= state >> 17;
    state ^= state << 5;
    return static_cast<float>(static_cast<int32_t>(state)) * (1.0f / 2147483648.0f);
}

struct LiveLoudnessMeter {
    Biquad stage1{};
    Biquad stage2{};
    double block_energy = 0.0;
    float block_peak = 0.0f;
    int block_frames = 0;
    double est_energy = 0.0;
    uint64_t audible_blocks = 0;
    float tracked_peak = 0.0f;
    float cached_gain_db = 0.0f;
    float cached_gain_linear = 1.0f;

    void init(int sample_rate);
    void reset_filters();
    float process_frame(float raw_l, float raw_r, float target_lufs, bool prevent_clip);
};

struct SourceSlot {
    AVFormatContext *format = nullptr;
    AVCodecContext *codec = nullptr;
    AVPacket *packet = nullptr;
    AVFrame *frame = nullptr;
    SwrContext *resampler = nullptr;
    int audio_stream = -1;
    int output_rate = 48'000;
    std::atomic<size_t> output_burst{1'024};
    std::atomic<size_t> max_out_ahead_frames{kDefaultMaxOutAheadFrames};
    std::vector<float> raw_ring = std::vector<float>(kRingFrames * kOutputChannels);
    std::vector<int64_t> raw_ring_pts_us = std::vector<int64_t>(kRingFrames, 0);
    std::atomic<size_t> raw_read_frame{0};
    std::atomic<size_t> raw_write_frame{0};
    std::atomic<bool> raw_input_exhausted{false};
    std::atomic<bool> raw_reader_active{false};
    std::atomic<uint64_t> decode_active_generation{0};
    std::vector<float> ring = std::vector<float>(kOutRingFrames * kOutputChannels);
    std::vector<int64_t> ring_pts_us = std::vector<int64_t>(kOutRingFrames, 0);
    std::atomic<size_t> read_frame{0};
    std::atomic<size_t> write_frame{0};
    std::atomic<bool> stopping{false};
    std::atomic<bool> opened{false};
    std::atomic<bool> input_exhausted{false};
    std::atomic<bool> finished{false};
    std::atomic<bool> seek_pending{false};
    std::atomic<uint64_t> seek_generation{0};
    std::atomic<uint64_t> active_seek_generation{0};
    std::atomic<bool> reader_active{false};
    std::atomic<int64_t> seek_us{0};
    std::atomic<int64_t> position_base_us{0};
    std::atomic<int64_t> current_pts_us{0};
    std::atomic<bool> has_rendered_pts{false};
    std::atomic<int64_t> rendered_frames{0};
    std::atomic<float> normalization_gain_db{0.0f};
    std::atomic<bool> has_static_analysis{false};
    std::atomic<bool> reset_meter_filters{false};
    LiveLoudnessMeter meter{};
    float cached_norm_db = 0.0f;
    float cached_norm_linear = 1.0f;
    float current_applied_gain = 1.0f;
    float gain_smooth_alpha = 0.0005f;
    std::atomic<float> speed{1.0f};
    std::atomic<bool> rebuffering{false};
    std::atomic<uint32_t> underrun_count{0};
    std::atomic<size_t> rebuffer_target_frames{0};
    std::atomic<uint32_t> rebuffer_fade_in_rem{0};
    std::atomic<uint32_t> rebuffer_fade_in_total{0};
    std::atomic<int64_t> steady_play_frames{0};
    std::thread decode_thread;
    std::thread stretch_thread;
    CustomIoBridge *custom_io = nullptr;
    std::mutex state_mutex;
    std::condition_variable state_cv;
    std::atomic<uint32_t> raw_reader_waiters{0};
    std::atomic<uint32_t> out_wake_seq{0};
    std::atomic<uint32_t> out_waiters{0};
    std::atomic<uint32_t> reader_wake_seq{0};
    std::atomic<uint32_t> reader_waiters{0};
};

struct PlaybackEngine {
    SourceSlot slots[2];
    AAudioStream *stream = nullptr;
    std::atomic<bool> playing{false};
    std::atomic<float> focus_gain{1.0f};
    float applied_focus_gain = 1.0f;
    std::atomic<bool> norm_enabled{false};
    std::atomic<float> norm_target_lufs{-14.0f};
    std::atomic<bool> norm_prevent_clip{true};
    std::atomic<bool> output_disconnected{false};
    std::atomic<int> active_slot{kNoSlot};
    std::atomic<int> preloaded_slot{kNoSlot};
    std::atomic<int> outgoing_slot{kNoSlot};
    std::atomic<bool> crossfading{false};
    std::atomic<int64_t> fade_frames_total{0};
    std::atomic<int64_t> fade_frames_rendered{0};
    std::atomic<int> transition_event{kTransitionNone};
    std::atomic<int> callback_depth{0};
    std::atomic<uint32_t> callback_waiters{0};
    std::atomic<uint32_t> callback_wake_seq{0};
    // Config instances are retired off the audio callback once callback_depth == 0.
    // The callback only atomically reads a pointer; no allocation, ref-counting or locking occurs.
    std::mutex dsp_write_mutex;
    uint64_t next_dsp_generation = 0;
    std::vector<std::unique_ptr<GlobalDspConfig>> dsp_configs;
    std::atomic<const GlobalDspConfig *> dsp_config{nullptr};
    uint64_t applied_dsp_generation = 0;
    std::array<Biquad, kEqBands> eq_filters{};
    int output_rate = 48'000;

    // Cassette time-warp & Radio crosstalk synthesis state.
    static constexpr size_t kCassetteDelayFrames = 4'096;
    std::vector<float> cassette_delay_ring = std::vector<float>(kCassetteDelayFrames * kOutputChannels, 0.0f);
    size_t cassette_delay_write = 0;
    double cassette_phase_u = 0.0;
    float cassette_active_pitch = 1.0f;
    float cassette_hiss_lp_l = 0.0f;
    float cassette_hiss_lp_r = 0.0f;
    float cassette_tone_lp_l = 0.0f;
    float cassette_tone_lp_r = 0.0f;
    uint32_t fun_rng = 0x13579BDFu;
    float radio_prev_noise_l = 0.0f;
    float radio_prev_noise_r = 0.0f;
    float radio_bp_l = 0.0f;
    float radio_bp_r = 0.0f;
    float radio_carrier_phase = 0.0f;
    std::atomic<bool> cassette_mode_enabled{false};
    std::atomic<bool> cassette_scrub_active{false};
    std::atomic<float> cassette_scrub_pitch{1.0f};
    std::atomic<int> cassette_spindown_remaining{0};
    std::atomic<int> cassette_spindown_total{0};
    std::atomic<int> radio_crosstalk_remaining{0};
    std::atomic<int> radio_crosstalk_total{0};

    // Lock-free telemetry for real-time audio level & 3-band meters.
    float meter_lp_state = 0.0f;
    float meter_hp_prev_in = 0.0f;
    float meter_hp_state = 0.0f;
    std::atomic<float> meter_rms_l{0.0f};
    std::atomic<float> meter_rms_r{0.0f};
    std::atomic<float> meter_peak_l{0.0f};
    std::atomic<float> meter_peak_r{0.0f};
    std::atomic<float> meter_band_low{0.0f};
    std::atomic<float> meter_band_mid{0.0f};
    std::atomic<float> meter_band_high{0.0f};
};

inline size_t available_raw(const SourceSlot &slot) {
    const size_t read = slot.raw_read_frame.load(std::memory_order_acquire);
    const size_t write = slot.raw_write_frame.load(std::memory_order_acquire);
    return write >= read ? write - read : kRingFrames - read + write;
}

inline size_t available_out(const SourceSlot &slot) {
    const size_t read = slot.read_frame.load(std::memory_order_acquire);
    const size_t write = slot.write_frame.load(std::memory_order_acquire);
    return write >= read ? write - read : kOutRingFrames - read + write;
}

static_assert(sizeof(std::atomic<uint32_t>) == sizeof(int) && std::atomic<uint32_t>::is_always_lock_free);

inline void futex_wait_uint32(const std::atomic<uint32_t> &addr, uint32_t expected, int timeout_ms) {
#ifdef __linux__
    struct timespec ts{};
    ts.tv_sec = timeout_ms / 1000;
    ts.tv_nsec = static_cast<long>(timeout_ms % 1000) * 1'000'000L;
    syscall(
        SYS_futex,
        reinterpret_cast<const volatile int *>(&addr),
        FUTEX_WAIT_PRIVATE,
        static_cast<int>(expected),
        &ts,
        nullptr,
        0);
#else
    (void)addr;
    (void)expected;
    std::this_thread::sleep_for(std::chrono::milliseconds(std::min(timeout_ms, 1)));
#endif
}

inline void futex_wake_one(const std::atomic<uint32_t> &addr) {
#ifdef __linux__
    syscall(SYS_futex, reinterpret_cast<const volatile int *>(&addr), FUTEX_WAKE_PRIVATE, 1, nullptr, nullptr, 0);
#else
    (void)addr;
#endif
}

inline void futex_wake_all(const std::atomic<uint32_t> &addr) {
#ifdef __linux__
    syscall(SYS_futex, reinterpret_cast<const volatile int *>(&addr), FUTEX_WAKE_PRIVATE, INT_MAX, nullptr, nullptr, 0);
#else
    (void)addr;
#endif
}

inline void notify_slot_state(SourceSlot &slot) {
    {
        std::lock_guard<std::mutex> lock(slot.state_mutex);
    }
    slot.state_cv.notify_all();
}

inline void notify_slot_out(SourceSlot &slot, bool wake_all = false) {
    if (slot.out_waiters.load(std::memory_order_seq_cst) > 0) {
        slot.out_wake_seq.fetch_add(1, std::memory_order_release);
        if (wake_all) futex_wake_all(slot.out_wake_seq);
        else futex_wake_one(slot.out_wake_seq);
    }
}

inline void notify_slot_reader_done(SourceSlot &slot) {
    if (slot.reader_waiters.load(std::memory_order_seq_cst) > 0) {
        slot.reader_wake_seq.fetch_add(1, std::memory_order_release);
        futex_wake_all(slot.reader_wake_seq);
    }
}

template <typename Predicate>
inline void wait_for_out_event(SourceSlot &slot, int timeout_ms, Predicate &&done) {
    if (done()) return;
    slot.out_waiters.fetch_add(1, std::memory_order_seq_cst);
    const uint32_t seq = slot.out_wake_seq.load(std::memory_order_acquire);
    if (!done()) {
        futex_wait_uint32(slot.out_wake_seq, seq, timeout_ms);
    }
    slot.out_waiters.fetch_sub(1, std::memory_order_release);
}

inline void wait_for_audio_reader_idle(SourceSlot &slot) {
    if (!slot.reader_active.load(std::memory_order_acquire) ||
            slot.stopping.load(std::memory_order_acquire)) {
        return;
    }
    slot.reader_waiters.fetch_add(1, std::memory_order_seq_cst);
    while (slot.reader_active.load(std::memory_order_seq_cst) &&
            !slot.stopping.load(std::memory_order_acquire)) {
        const uint32_t seq = slot.reader_wake_seq.load(std::memory_order_acquire);
        if (!slot.reader_active.load(std::memory_order_acquire) ||
                slot.stopping.load(std::memory_order_acquire)) {
            break;
        }
        futex_wait_uint32(slot.reader_wake_seq, seq, 5);
    }
    slot.reader_waiters.fetch_sub(1, std::memory_order_release);
}

struct ScopedAudioReaderFlag {
    SourceSlot &slot;
    explicit ScopedAudioReaderFlag(SourceSlot &s) : slot(s) {
        slot.reader_active.store(true, std::memory_order_seq_cst);
    }
    ~ScopedAudioReaderFlag() {
        slot.reader_active.store(false, std::memory_order_seq_cst);
        notify_slot_reader_done(slot);
    }
};

struct ScopedRawReaderFlag {
    SourceSlot &slot;
    explicit ScopedRawReaderFlag(SourceSlot &s) : slot(s) {
        slot.raw_reader_active.store(true, std::memory_order_seq_cst);
    }
    ~ScopedRawReaderFlag() {
        slot.raw_reader_active.store(false, std::memory_order_seq_cst);
        if (slot.raw_reader_waiters.load(std::memory_order_seq_cst) > 0) {
            notify_slot_state(slot);
        }
    }
};

inline void sample_cassette_delay(
    const PlaybackEngine &engine,
    size_t write_idx,
    double delay_frames,
    float &out_l,
    float &out_r
) {
    constexpr size_t cap = PlaybackEngine::kCassetteDelayFrames;
    const double wrapped_delay = std::clamp(delay_frames, 1.0, static_cast<double>(cap - 4));
    double pos = static_cast<double>(write_idx) - wrapped_delay;
    while (pos < 0.0) pos += static_cast<double>(cap);
    const size_t i0 = static_cast<size_t>(pos) % cap;
    const size_t i1 = (i0 + 1) % cap;
    const float frac = static_cast<float>(pos - std::floor(pos));
    const float l0 = engine.cassette_delay_ring[i0 * kOutputChannels];
    const float r0 = engine.cassette_delay_ring[i0 * kOutputChannels + 1];
    const float l1 = engine.cassette_delay_ring[i1 * kOutputChannels];
    const float r1 = engine.cassette_delay_ring[i1 * kOutputChannels + 1];
    out_l = l0 + (l1 - l0) * frac;
    out_r = r0 + (r1 - r0) * frac;
}

}  // namespace tune::player
