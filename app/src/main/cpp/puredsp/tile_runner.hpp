#pragma once

#include "dsp_types.hpp"
#include <cstdint>
#include <vector>

namespace purescale {

std::vector<TileRect> build_tile_grid(int width, int height, const TileConfig& cfg);

void compute_output_size(
    int in_w,
    int in_h,
    int scale,
    int max_side,
    int& out_w,
    int& out_h,
    int64_t max_pixels = 0
);

} // namespace purescale
