#pragma once

#include "dsp_types.hpp"

namespace purescale {

void box_blur_float(const float* src, float* dst, float* tmp, int w, int h, int radius);

DiagnosticsResult analyze_signal(const uint8_t* rgba, int width, int height, int stride_bytes);

DspParams recommend_autotune(const DiagnosticsResult& diag, int scale, bool grayscale_lock_auto);

void generate_semantic_overlay(
    const uint8_t* src_rgba,
    int width,
    int height,
    int stride_bytes,
    SemanticOverlayMode mode,
    uint8_t* dst_rgba,
    int dst_stride_bytes
);

} // namespace purescale
