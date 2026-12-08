#pragma once

#include <string>

#include "player_engine.h"

namespace tune::player {

void free_media(SourceSlot &slot);
void release_slot(SourceSlot &slot);
bool open_slot(
    SourceSlot &slot,
    int fd,
    int output_rate,
    float normalization_gain_db,
    bool has_static_analysis,
    std::string &error,
    CustomIoBridge *custom_io = nullptr);
bool read_frame(PlaybackEngine &engine, SourceSlot &slot, float &left, float &right);

}  // namespace tune::player
