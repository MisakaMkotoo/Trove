#pragma once

#include "player_engine.h"

#include <atomic>

namespace tune::player {

Biquad make_bs1770_stage1(int sample_rate);
Biquad make_bs1770_stage2(int sample_rate);
void configure_eq(PlaybackEngine &engine, const GlobalDspConfig *config);
bool analyze_loudness_internal(
    int fd,
    CustomIoBridge *custom_io,
    float &out_lufs,
    float &out_true_peak_db,
    std::atomic<bool> *cancel_flag = nullptr);

}  // namespace tune::player
