#pragma once

#include "dsp_types.hpp"
#include <atomic>
#include <cstdint>
#include <functional>
#include <string>

#ifdef __ANDROID__
#include <android/asset_manager.h>
#endif

namespace purescale {

struct NcnnUpscaleConfig {
    std::string model_id;
    std::string models_dir;
    int target_scale = 2;
    int pre_padding = 18;
    int tile_alignment = 1;
    int net_scale_hint = 0;
    int max_output_dim = 0;
    int64_t max_output_pixels = 0;
    BackendMode backend = BackendMode::Cpu;
};

struct NcnnUpscaleResult {
    bool success = false;
    bool used_vulkan = false;
    int net_scale = 1;
    std::string error;
    RgbaImage image;
};

struct NcnnBenchmarkResult {
    float cpu_median_ms = -1.0f;
    float gpu_median_ms = -1.0f;
    float cpu_min_ms = -1.0f;
    float cpu_max_ms = -1.0f;
    float gpu_min_ms = -1.0f;
    float gpu_max_ms = -1.0f;
    float gpu_mean_abs_diff = -1.0f;
    bool gpu_verified = false;
    bool used_ncnn = false;
    // 0 = CPU only (no GPU), 1 = CPU faster, 2 = GPU faster, 3 = GPU detected but test failed
    int faster_code = 0;
    std::string gpu_device_name;
    std::string gpu_profile_name;
};

void init_ncnn_runtime();

int get_ncnn_gpu_count();

// Returns -1 if Vulkan has not been probed yet, otherwise the usable hardware GPU count.
int get_ncnn_gpu_count_if_initialized();

// Returns a short summary of the latest GPU benchmark (device, winning profile, mean abs diff).
std::string get_last_vk_benchmark_detail();

void clear_ncnn_cache();

bool has_model_available(
    const std::string& model_id,
    const std::string& models_dir,
#ifdef __ANDROID__
    AAssetManager* asset_mgr
#else
    void* asset_mgr
#endif
);

NcnnBenchmarkResult run_ncnn_benchmark(
    const std::string& model_id,
    const std::string& models_dir,
#ifdef __ANDROID__
    AAssetManager* asset_mgr
#else
    void* asset_mgr
#endif
);

NcnnUpscaleResult run_ncnn_upscale(
    const RgbaImage& src,
    const NcnnUpscaleConfig& cfg,
#ifdef __ANDROID__
    AAssetManager* asset_mgr,
#else
    void* asset_mgr,
#endif
    const std::atomic<bool>* cancel_flag,
    const std::function<void(float)>& on_progress
);

} // namespace purescale
