#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace purescale {

struct DspParams {
    float dehaze_strength = 0.0f;
    float exposure_ev = 0.0f;
    float shadow_lift = 0.0f;
    float highlight_recovery = 0.0f;
    float contrast = 0.0f;
    float micro_texture = 0.0f;
    float structural_clarity = 0.0f;
    float contour_sharpen = 0.0f;
    float denoise_luma = 0.0f;
    float denoise_chroma = 0.0f;
    float jpeg_repair = 0.0f;
    float auto_white_balance = 0.0f;
    float color_strength = 0.0f;
    float temperature = 0.0f;
    float tint = 0.0f;
    float brighten = 0.0f;
    float vibrance = 0.0f;
    float semantic_guidance = 0.65f;
    int grayscale_lock = 0;
    int upscale_factor = 2;
};

struct RgbaImage {
    int width = 0;
    int height = 0;
    std::vector<uint8_t> pixels;
};

struct TileConfig {
    int tile_size = 512;
    int pre_padding = 16;
    int alignment = 1;
};

struct TileRect {
    int core_x = 0;
    int core_y = 0;
    int core_w = 0;
    int core_h = 0;
    int pad_x = 0;
    int pad_y = 0;
    int pad_w = 0;
    int pad_h = 0;
};

struct PyramidEnergy {
    float l0_noise = 0.0f;
    float l1_micro_texture = 0.0f;
    float l2_structure = 0.0f;
    float g3_base = 0.0f;
};

struct SemanticCoverage {
    float sky_percent = 0.0f;
    float foliage_percent = 0.0f;
    float skin_percent = 0.0f;
    float shadow_percent = 0.0f;
    float edge_percent = 0.0f;
};

struct DiagnosticsResult {
    int width = 0;
    int height = 0;
    float wavelet_noise_sigma = 0.0f;
    float laplacian_blur_index = 0.0f;
    float shannon_entropy_bits = 0.0f;
    float shadow_crush_percent = 0.0f;
    float highlight_clip_percent = 0.0f;
    float veiling_index = 0.0f;
    int illuminant_kelvin = 5600;
    float illuminant_r = 1.0f;
    float illuminant_g = 1.0f;
    float illuminant_b = 1.0f;
    float mean_luma = 128.0f;
    bool is_grayscale = false;
    float histogram_r[64]{};
    float histogram_g[64]{};
    float histogram_b[64]{};
    float histogram_l[64]{};
    PyramidEnergy pyramid{};
    SemanticCoverage semantic{};
};

enum class SemanticOverlayMode : int {
    Off = 0,
    All = 1,
    Sky = 2,
    Foliage = 3,
    Skin = 4,
    Edges = 5
};

enum class EditorToolId : int {
    Denoise = 0,
    FixJpeg = 1,
    Color = 2,
    Light = 3,
    Dehaze = 4,
    Detail = 5
};

enum class BackendMode : int {
    Gpu = 0,
    Cpu = 1
};

enum class UpscaleMode : int {
    PureDsp = 0,
    NeuralAi = 1,
    Hybrid = 2
};

struct ModelWeightInfo {
    std::string id;
    std::string param_path;
    std::string bin_path;
    uint64_t total_bytes = 0;
};

} // namespace purescale
