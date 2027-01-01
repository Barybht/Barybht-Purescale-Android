#include "tile_runner.hpp"
#include <algorithm>
#include <cmath>

namespace purescale {

static int align_up(int value, int alignment) {
    if (alignment <= 1) return value;
    const int rem = value % alignment;
    return rem == 0 ? value : value + (alignment - rem);
}

std::vector<TileRect> build_tile_grid(int width, int height, const TileConfig& cfg) {
    std::vector<TileRect> tiles;
    if (width <= 0 || height <= 0) return tiles;

    const int raw_step = std::max(64, cfg.tile_size);
    const int step = align_up(raw_step, std::max(1, cfg.alignment));
    const int pad = std::max(0, cfg.pre_padding);

    for (int y = 0; y < height; y += step) {
        const int ch = std::min(step, height - y);
        const int py = std::max(0, y - pad);
        const int py_end = std::min(height, y + ch + pad);
        for (int x = 0; x < width; x += step) {
            const int cw = std::min(step, width - x);
            const int px = std::max(0, x - pad);
            const int px_end = std::min(width, x + cw + pad);
            tiles.push_back(TileRect{
                .core_x = x,
                .core_y = y,
                .core_w = cw,
                .core_h = ch,
                .pad_x = px,
                .pad_y = py,
                .pad_w = px_end - px,
                .pad_h = py_end - py,
            });
        }
    }
    return tiles;
}

void compute_output_size(
    int in_w,
    int in_h,
    int scale,
    int max_side,
    int& out_w,
    int& out_h,
    int64_t max_pixels
) {
    const int clamped_scale = std::clamp(scale, 1, 4);
    const int max_dim = std::max(in_w, in_h);
    if (in_w <= 0 || in_h <= 0 || max_dim <= 0) {
        out_w = 0;
        out_h = 0;
        return;
    }
    double ratio = static_cast<double>(clamped_scale);
    if (max_side > 0 && static_cast<double>(max_dim) * ratio > static_cast<double>(max_side)) {
        ratio = static_cast<double>(max_side) / static_cast<double>(max_dim);
    }
    if (max_pixels > 0) {
        const double src_pixels = static_cast<double>(in_w) * static_cast<double>(in_h);
        const double dst_pixels = src_pixels * ratio * ratio;
        if (dst_pixels > static_cast<double>(max_pixels)) {
            const double px_ratio = std::sqrt(static_cast<double>(max_pixels) / src_pixels);
            if (px_ratio < ratio) {
                ratio = px_ratio;
            }
        }
    }
    out_w = std::max(1, static_cast<int>(std::lround(static_cast<double>(in_w) * ratio)));
    out_h = std::max(1, static_cast<int>(std::lround(static_cast<double>(in_h) * ratio)));
    if (max_side > 0) {
        out_w = std::min(out_w, max_side);
        out_h = std::min(out_h, max_side);
    }
    // Rounding can push total pixels 1 row/col above max_pixels; trim until it fits.
    while (max_pixels > 0 &&
           static_cast<int64_t>(out_w) * static_cast<int64_t>(out_h) > max_pixels) {
        if (out_w >= out_h && out_w > 1) {
            --out_w;
        } else if (out_h > 1) {
            --out_h;
        } else {
            break;
        }
    }
}

} // namespace purescale
