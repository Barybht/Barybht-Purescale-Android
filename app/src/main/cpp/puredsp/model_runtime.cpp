#include "model_runtime.hpp"
#include <algorithm>
#include <filesystem>
#include <unordered_map>

namespace purescale {

bool is_ncnn_linked() {
#ifdef PURESCALE_ENABLE_NCNN
    return true;
#else
    return false;
#endif
}

namespace {

bool is_safe_stem(const std::string& id) {
    if (id.empty() || id.size() > 64) return false;
    if (id[0] == '.' || id.find("..") != std::string::npos) return false;
    for (unsigned char c : id) {
        const bool ok = (c >= 'a' && c <= 'z') ||
                        (c >= 'A' && c <= 'Z') ||
                        (c >= '0' && c <= '9') ||
                        c == '_' || c == '-';
        if (!ok) return false;
    }
    return true;
}

} // namespace

std::vector<ModelWeightInfo> scan_installed_weights(const std::string& models_dir) {
    namespace fs = std::filesystem;
    std::vector<ModelWeightInfo> found;
    if (models_dir.empty()) return found;

    std::error_code ec;
    const fs::path dir(models_dir);
    if (!fs::exists(dir, ec) || !fs::is_directory(dir, ec)) return found;

    std::unordered_map<std::string, std::pair<fs::path, fs::path>> pairs;
    for (const auto& entry : fs::directory_iterator(dir, ec)) {
        if (!entry.is_regular_file(ec)) continue;
        const fs::path p = entry.path();
        const std::string ext = p.extension().string();
        const std::string stem = p.stem().string();
        if (!is_safe_stem(stem)) continue;
        if (ext == ".param") {
            pairs[stem].first = p;
        } else if (ext == ".bin") {
            pairs[stem].second = p;
        }
    }

    for (const auto& [id, files] : pairs) {
        if (files.first.empty() || files.second.empty()) continue;
        const uint64_t param_sz = fs::file_size(files.first, ec);
        if (ec || param_sz < 8) continue;
        const uint64_t bin_sz = fs::file_size(files.second, ec);
        if (ec || bin_sz < 1024) continue;
        found.push_back(ModelWeightInfo{
            id,
            files.first.string(),
            files.second.string(),
            param_sz + bin_sz
        });
    }

    std::sort(found.begin(), found.end(), [](const ModelWeightInfo& a, const ModelWeightInfo& b) {
        return a.id < b.id;
    });
    return found;
}

DspParams params_for_model(const std::string& model_id, int scale, bool grayscale_lock) {
    DspParams p{};
    p.upscale_factor = std::clamp(scale, 1, 4);
    p.semantic_guidance = 0.65f;

    // ── 2× models ──────────────────────────────────────────────────────────
    if (model_id == "parimg_compact_2x") {
        // Clean natural camera input: subtle texture/contour lift, zero denoise.
        p.micro_texture = 0.24f;
        p.structural_clarity = 0.14f;
        p.contour_sharpen = 0.18f;
    } else if (model_id == "nomos_uni_2x") {
        // Multi-JPEG trained photo model: light block repair + chroma cleanup.
        p.jpeg_repair = 0.18f;
        p.denoise_chroma = 0.20f;
        p.micro_texture = 0.22f;
        p.structural_clarity = 0.14f;
        p.contour_sharpen = 0.20f;
    } else if (model_id == "nomos_uni_otf_2x") {
        // OTF noise/blur degradation model: gentle luma/chroma cleanup + crisp recovery.
        p.denoise_luma = 0.22f;
        p.denoise_chroma = 0.30f;
        p.micro_texture = 0.20f;
        p.structural_clarity = 0.12f;
        p.contour_sharpen = 0.24f;
    } else if (model_id == "anime_video_v3_x2") {
        // Native 2× animation frames: clean chroma banding and modest line crispness.
        p.denoise_chroma = 0.24f;
        p.contour_sharpen = 0.26f;
        p.contrast = 0.06f;
    } else if (model_id == "illustrationjanai_span") {
        // Digital art and painterly brushwork: preserve soft gradients without haloing.
        p.denoise_chroma = 0.14f;
        p.structural_clarity = 0.10f;
        p.contour_sharpen = 0.18f;
        p.contrast = 0.05f;
    } else if (model_id == "realcugan_manga") {
        // Clean text/line manga: light luma cleanup so screentones survive.
        p.denoise_luma = 0.14f;
        p.contour_sharpen = 0.34f;
        p.contrast = 0.14f;
        p.grayscale_lock = grayscale_lock ? 1 : 0;
    } else if (model_id == "mangajanai") {
        // 2× RRDB manga pages: keep fine halftone dot structure intact.
        p.denoise_luma = 0.08f;
        p.contour_sharpen = 0.26f;
        p.contrast = 0.12f;
        p.grayscale_lock = grayscale_lock ? 1 : 0;

    // ── 3× models ──────────────────────────────────────────────────────────
    } else if (model_id == "compact_c3_x3") {
        p.micro_texture = 0.24f;
        p.structural_clarity = 0.14f;
        p.contour_sharpen = 0.20f;
    } else if (model_id == "clear_reality_v1_x3") {
        // Skin and hair friendly: restrained clarity/sharpen to avoid crunchy pores.
        p.denoise_chroma = 0.12f;
        p.micro_texture = 0.18f;
        p.structural_clarity = 0.10f;
        p.contour_sharpen = 0.14f;
    } else if (model_id == "general_v3_x3") {
        // Smooth photo output: gentle denoise with modest texture restoration.
        p.denoise_luma = 0.18f;
        p.denoise_chroma = 0.28f;
        p.micro_texture = 0.20f;
        p.contour_sharpen = 0.18f;
    } else if (model_id == "anime_video_v3_x3") {
        p.denoise_chroma = 0.28f;
        p.contour_sharpen = 0.30f;
        p.contrast = 0.07f;
    } else if (model_id == "realcugan_pro_3x_nodenoise") {
        // Respect no-denoise variant: skip denoise passes entirely.
        p.contour_sharpen = 0.24f;
        p.structural_clarity = 0.10f;
        p.contrast = 0.06f;
    } else if (model_id == "realcugan_pro_3x_denoise") {
        p.denoise_luma = 0.18f;
        p.denoise_chroma = 0.30f;
        p.contour_sharpen = 0.28f;
        p.contrast = 0.08f;
    } else if (model_id == "realcugan_pro_3x_conservative") {
        // Tone-preserving variant: minimal luma smoothing to keep dots and lettering sharp.
        p.denoise_luma = 0.08f;
        p.contour_sharpen = 0.28f;
        p.contrast = 0.10f;
        p.grayscale_lock = grayscale_lock ? 1 : 0;

    // ── 4× models ──────────────────────────────────────────────────────────
    } else if (model_id == "compact_c3") {
        p.micro_texture = 0.28f;
        p.structural_clarity = 0.16f;
        p.contour_sharpen = 0.24f;
    } else if (model_id == "general_v3") {
        p.denoise_luma = 0.20f;
        p.denoise_chroma = 0.32f;
        p.micro_texture = 0.22f;
        p.contour_sharpen = 0.20f;
    } else if (model_id == "general_wdn_v3") {
        // Less aggressively denoised than general_v3: slightly stronger Hybrid cleanup.
        p.denoise_luma = 0.26f;
        p.denoise_chroma = 0.38f;
        p.micro_texture = 0.24f;
        p.structural_clarity = 0.12f;
        p.contour_sharpen = 0.22f;
    } else if (model_id == "clear_reality_v1") {
        p.denoise_chroma = 0.14f;
        p.micro_texture = 0.20f;
        p.structural_clarity = 0.12f;
        p.contour_sharpen = 0.16f;
    } else if (model_id == "winky_v2_fast") {
        // Fast photo/face/text model: light chroma cleanup with modest texture and edge lift.
        p.denoise_chroma = 0.12f;
        p.micro_texture = 0.16f;
        p.structural_clarity = 0.10f;
        p.contour_sharpen = 0.14f;
    } else if (model_id == "winky_v2_detailed") {
        // Already sharp on faces, hair, text, and blur repair: restrained Hybrid touch.
        p.denoise_chroma = 0.08f;
        p.micro_texture = 0.12f;
        p.structural_clarity = 0.12f;
        p.contour_sharpen = 0.08f;
    } else if (model_id == "x4plus") {
        // Trained on heavy compression: gentle JPEG repair + chroma cleanup.
        p.jpeg_repair = 0.16f;
        p.denoise_chroma = 0.18f;
        p.micro_texture = 0.14f;
        p.structural_clarity = 0.14f;
        p.contour_sharpen = 0.14f;
    } else if (model_id == "nomos8k_sc") {
        // Light compression real-world photos: skip JPEG repair, preserve organic grain.
        p.denoise_chroma = 0.12f;
        p.micro_texture = 0.18f;
        p.structural_clarity = 0.14f;
        p.contour_sharpen = 0.14f;
    } else if (model_id == "lsdir_plus_c") {
        p.micro_texture = 0.16f;
        p.structural_clarity = 0.18f;
        p.contour_sharpen = 0.08f;
    } else if (model_id == "remacri") {
        // Already sharp fine textures: minimal sharpen to avoid ringing.
        p.micro_texture = 0.10f;
        p.structural_clarity = 0.16f;
        p.contour_sharpen = 0.06f;
    } else if (model_id == "ultrasharp") {
        // Most aggressive neural sharpening: lightest post-DSP touch.
        p.micro_texture = 0.08f;
        p.structural_clarity = 0.14f;
        p.contour_sharpen = 0.04f;
    } else if (model_id == "anime_video_v3") {
        p.denoise_chroma = 0.32f;
        p.contour_sharpen = 0.34f;
        p.contrast = 0.08f;
    } else if (model_id == "x4plus_anime") {
        // Balanced for 1.45× line-art sharpen multiplier so lines stay crisp without halos.
        p.denoise_luma = 0.16f;
        p.denoise_chroma = 0.30f;
        p.structural_clarity = 0.20f;
        p.contour_sharpen = 0.36f;
        p.contrast = 0.10f;
    } else if (model_id == "hfa2k") {
        p.denoise_chroma = 0.16f;
        p.structural_clarity = 0.10f;
        p.contour_sharpen = 0.18f;
        p.contrast = 0.06f;
    } else if (model_id == "animesharp") {
        p.denoise_chroma = 0.14f;
        p.contour_sharpen = 0.14f;
        p.contrast = 0.06f;
    } else if (model_id == "mangajanai_4x") {
        p.denoise_luma = 0.12f;
        p.contour_sharpen = 0.32f;
        p.contrast = 0.14f;
        p.grayscale_lock = grayscale_lock ? 1 : 0;
    } else {
        p.micro_texture = 0.36f;
        p.contour_sharpen = 0.38f;
        p.structural_clarity = 0.24f;
        p.grayscale_lock = grayscale_lock ? 1 : 0;
    }
    return p;
}

DspParams toggle_tool_params(const DspParams& current, EditorToolId tool, bool enable) {
    DspParams p = current;
    switch (tool) {
        case EditorToolId::Denoise:
            p.denoise_luma = enable ? 0.35f : 0.0f;
            p.denoise_chroma = enable ? 0.50f : 0.0f;
            break;
        case EditorToolId::FixJpeg:
            p.jpeg_repair = enable ? 0.60f : 0.0f;
            break;
        case EditorToolId::Color:
            p.color_strength = enable ? 0.60f : 0.0f;
            p.temperature = 0.0f;
            p.tint = 0.0f;
            if (!enable) p.auto_white_balance = 0.0f;
            break;
        case EditorToolId::Light:
            p.brighten = enable ? 0.50f : 0.0f;
            p.shadow_lift = enable ? 0.28f : 0.0f;
            if (!enable) {
                p.exposure_ev = 0.0f;
                p.highlight_recovery = 0.0f;
            }
            break;
        case EditorToolId::Dehaze:
            p.dehaze_strength = enable ? 0.52f : 0.0f;
            break;
        case EditorToolId::Detail:
            p.micro_texture = enable ? 0.55f : 0.0f;
            p.structural_clarity = enable ? 0.36f : 0.0f;
            p.contour_sharpen = enable ? 0.42f : 0.0f;
            break;
    }
    return p;
}

} // namespace purescale
