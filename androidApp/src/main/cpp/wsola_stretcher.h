#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#include "player_engine.h"

namespace tune::player {

constexpr int kWsolaWinSize = 2048;
constexpr int kWsolaHalfWin = kWsolaWinSize / 2;
constexpr int kWsolaSearchDelta = 512;

struct WsolaStretcher {
    std::vector<float> in_buf;
    std::vector<int64_t> in_pts;
    std::vector<float> overlap_buf;
    std::vector<float> hann;
    std::vector<float> out_buf;
    std::vector<int64_t> out_pts;
    int in_cursor = 0;
    bool initialized = false;

    WsolaStretcher()
        : overlap_buf(kWsolaHalfWin * kOutputChannels, 0.0f),
          hann(kWsolaWinSize, 0.0f) {
        for (int i = 0; i < kWsolaWinSize; ++i) {
            hann[i] = 0.5f * (1.0f - std::cos(
                2.0f * static_cast<float>(M_PI) * static_cast<float>(i) / static_cast<float>(kWsolaWinSize)));
        }
    }

    void reset() {
        in_buf.clear();
        in_pts.clear();
        std::fill(overlap_buf.begin(), overlap_buf.end(), 0.0f);
        in_cursor = 0;
        initialized = false;
    }

    void append_with_pts(const float *samples, const int64_t *pts_us, size_t frames) {
        const size_t prev_samples = in_buf.size();
        in_buf.resize(prev_samples + frames * kOutputChannels);
        std::copy_n(
            samples,
            frames * kOutputChannels,
            in_buf.begin() + static_cast<std::ptrdiff_t>(prev_samples));
        in_pts.insert(in_pts.end(), pts_us, pts_us + frames);
    }

    template <typename EmitFn>
    bool process(float speed, bool flush, EmitFn &&emit) {
        const int in_hop = std::max(
            64,
            static_cast<int>(std::lround(static_cast<double>(kWsolaHalfWin) * static_cast<double>(speed))));
        while (true) {
            const int total_frames = static_cast<int>(in_pts.size());
            if (!initialized) {
                if (total_frames < kWsolaWinSize) break;
                if (!emit(in_buf.data(), kWsolaHalfWin, in_pts.data())) return false;
                std::copy_n(
                    in_buf.data() + kWsolaHalfWin * kOutputChannels,
                    kWsolaHalfWin * kOutputChannels,
                    overlap_buf.data());
                in_cursor = in_hop;
                initialized = true;
                continue;
            }
            if (in_cursor + kWsolaSearchDelta + kWsolaWinSize > total_frames) break;
            const int min_start = std::max(0, in_cursor - kWsolaSearchDelta);
            const int max_start = std::min(total_frames - kWsolaWinSize, in_cursor + kWsolaSearchDelta);
            int best_start = std::clamp(in_cursor, min_start, max_start);
            double best_score = -1e30;
            for (int cand = min_start; cand <= max_start; cand += 2) {
                double dot = 0.0;
                double norm = 1e-12;
                const float *cand_ptr = in_buf.data() + static_cast<size_t>(cand) * kOutputChannels;
                for (int i = 0; i < kWsolaHalfWin; i += 4) {
                    const float ref_l = overlap_buf[i * 2];
                    const float ref_r = overlap_buf[i * 2 + 1];
                    const float c_l = cand_ptr[i * 2];
                    const float c_r = cand_ptr[i * 2 + 1];
                    dot += static_cast<double>(ref_l) * c_l + static_cast<double>(ref_r) * c_r;
                    norm += static_cast<double>(c_l) * c_l + static_cast<double>(c_r) * c_r;
                }
                const double score = dot / std::sqrt(norm);
                if (score > best_score) {
                    best_score = score;
                    best_start = cand;
                }
            }
            out_buf.resize(kWsolaHalfWin * kOutputChannels);
            out_pts.resize(kWsolaHalfWin);
            const float *cand_ptr = in_buf.data() + static_cast<size_t>(best_start) * kOutputChannels;
            for (int i = 0; i < kWsolaHalfWin; ++i) {
                const float w_prev = hann[kWsolaHalfWin + i];
                const float w_curr = hann[i];
                out_buf[i * 2] = overlap_buf[i * 2] * w_prev + cand_ptr[i * 2] * w_curr;
                out_buf[i * 2 + 1] = overlap_buf[i * 2 + 1] * w_prev + cand_ptr[i * 2 + 1] * w_curr;
                out_pts[i] = in_pts[best_start + i];
            }
            if (!emit(out_buf.data(), kWsolaHalfWin, out_pts.data())) return false;
            std::copy_n(
                cand_ptr + kWsolaHalfWin * kOutputChannels,
                kWsolaHalfWin * kOutputChannels,
                overlap_buf.data());
            in_cursor += in_hop;
            if (in_cursor > kWsolaSearchDelta + kWsolaWinSize) {
                const int trim = in_cursor - kWsolaSearchDelta;
                in_buf.erase(in_buf.begin(), in_buf.begin() + static_cast<size_t>(trim) * kOutputChannels);
                in_pts.erase(in_pts.begin(), in_pts.begin() + trim);
                in_cursor -= trim;
            }
        }
        if (flush && !in_pts.empty()) {
            const int start = std::clamp(in_cursor, 0, static_cast<int>(in_pts.size()));
            const size_t rem = in_pts.size() - static_cast<size_t>(start);
            if (rem > 0) {
                if (!emit(in_buf.data() + static_cast<size_t>(start) * kOutputChannels, rem, in_pts.data() + start)) {
                    return false;
                }
            }
            reset();
        }
        return true;
    }
};

}  // namespace tune::player
