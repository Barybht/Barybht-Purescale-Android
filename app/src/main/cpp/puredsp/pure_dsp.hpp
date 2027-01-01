#pragma once

#include "dsp_types.hpp"
#include <atomic>
#include <cstdint>
#include <functional>
#include <string>

namespace purescale {

void resample_lanczos3(
    const RgbaImage& src,
    RgbaImage& dst,
    int out_w,
    int out_h,
    float crisp,
    const std::atomic<bool>* cancel_flag = nullptr
);

bool apply_pre_dsp(
    const uint8_t* src_rgba,
    int src_w,
    int src_h,
    int src_stride_bytes,
    const DspParams& params,
    RgbaImage& out_image,
    const std::atomic<bool>* cancel_flag = nullptr
);

bool apply_post_dsp(
    const RgbaImage& src,
    const DspParams& params,
    const std::string& model_id,
    RgbaImage& out_image,
    const std::atomic<bool>* cancel_flag = nullptr
);

bool process_puredsp(
    const uint8_t* src_rgba,
    int src_w,
    int src_h,
    int src_stride_bytes,
    const DspParams& params,
    const std::string& model_id,
    int max_output_dim,
    RgbaImage& out_image,
    const std::atomic<bool>* cancel_flag = nullptr,
    const std::function<void(float)>& on_progress = nullptr,
    int64_t max_output_pixels = 0
);

} // namespace purescale
