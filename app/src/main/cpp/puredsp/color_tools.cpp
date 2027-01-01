#include "color_tools.hpp"
#include <algorithm>
#include <cmath>
#include <cstdlib>

namespace purescale {

namespace {

inline void gamut_fit_luma(float& r, float& g, float& b, float target_l) {
    const float anchor = std::clamp(target_l, 0.0f, 255.0f);
    const float max_c = std::max({r, g, b});
    if (max_c > 255.0f && max_c > anchor + 1e-4f) {
        const float t = (255.0f - anchor) / (max_c - anchor);
        r = anchor + (r - anchor) * t;
        g = anchor + (g - anchor) * t;
        b = anchor + (b - anchor) * t;
    }
    const float min_c = std::min({r, g, b});
    if (min_c < 0.0f && anchor > min_c + 1e-4f) {
        const float t = anchor / (anchor - min_c);
        r = anchor + (r - anchor) * t;
        g = anchor + (g - anchor) * t;
        b = anchor + (b - anchor) * t;
    }
    r = std::clamp(r, 0.0f, 255.0f);
    g = std::clamp(g, 0.0f, 255.0f);
    b = std::clamp(b, 0.0f, 255.0f);
}

} // namespace

IlluminantGains estimate_shades_of_gray(const float* r, const float* g, const float* b, int count) {
    IlluminantGains out{};
    if (count <= 0) return out;

    const int step = std::max(1, count / 65536);
    double sum_r = 0.0;
    double sum_g = 0.0;
    double sum_b = 0.0;
    int samples = 0;

    double all_r = 0.0;
    double all_g = 0.0;
    double all_b = 0.0;
    int all_samples = 0;

    for (int i = 0; i < count; i += step) {
        const float rf = r[i];
        const float gf = g[i];
        const float bf = b[i];
        const float max_c = std::max({rf, gf, bf});
        const float min_c = std::min({rf, gf, bf});

        const double nr = (static_cast<double>(rf) + 1.0) / 256.0;
        const double ng = (static_cast<double>(gf) + 1.0) / 256.0;
        const double nb = (static_cast<double>(bf) + 1.0) / 256.0;
        const double nr6 = (nr * nr) * (nr * nr) * (nr * nr);
        const double ng6 = (ng * ng) * (ng * ng) * (ng * ng);
        const double nb6 = (nb * nb) * (nb * nb) * (nb * nb);

        all_r += nr6;
        all_g += ng6;
        all_b += nb6;
        ++all_samples;

        // Exclude crushed shadows and clipped speculars so they do not skew illuminant estimates.
        if (max_c >= 12.0f && max_c <= 249.0f && min_c <= 242.0f) {
            sum_r += nr6;
            sum_g += ng6;
            sum_b += nb6;
            ++samples;
        }
    }

    const bool use_filtered = samples >= 32;
    const double active_r = use_filtered ? sum_r : all_r;
    const double active_g = use_filtered ? sum_g : all_g;
    const double active_b = use_filtered ? sum_b : all_b;
    const int active_samples = use_filtered ? samples : all_samples;

    const double inv_samples = active_samples > 0 ? (1.0 / static_cast<double>(active_samples)) : 1.0;
    const float er = std::max(0.01f, static_cast<float>(std::pow(active_r * inv_samples, 1.0 / 6.0)));
    const float eg = std::max(0.01f, static_cast<float>(std::pow(active_g * inv_samples, 1.0 / 6.0)));
    const float eb = std::max(0.01f, static_cast<float>(std::pow(active_b * inv_samples, 1.0 / 6.0)));
    const float avg = (er + eg + eb) / 3.0f;

    out.r = er / avg;
    out.g = eg / avg;
    out.b = eb / avg;
    const float rb_ratio = std::clamp(out.r / std::max(0.1f, out.b), 0.45f, 2.2f);
    out.kelvin = std::clamp(static_cast<int>(5600.0f - (rb_ratio - 1.0f) * 3200.0f), 2600, 10000);
    return out;
}

void apply_auto_brighten(float* r, float* g, float* b, float* luma, int count, float strength) {
    if (count <= 0 || strength <= 0.01f) return;

    int hist[256]{};
    double sum_l = 0.0;
    for (int i = 0; i < count; ++i) {
        const int bin = std::clamp(static_cast<int>(luma[i]), 0, 255);
        hist[bin]++;
        sum_l += luma[i];
    }

    const int low_target = static_cast<int>(count * 0.005);
    const int high_target = static_cast<int>(count * 0.995);
    int acc = 0;
    int low_bin = 0;
    int high_bin = 255;
    bool got_low = false;
    for (int i = 0; i < 256; ++i) {
        acc += hist[i];
        if (!got_low && acc >= low_target) {
            low_bin = i;
            got_low = true;
        }
        if (acc >= high_target) {
            high_bin = i;
            break;
        }
    }

    const float span = std::max(24.0f, static_cast<float>(high_bin - low_bin));
    const float mean_norm = static_cast<float>((sum_l / count) / 255.0);
    float gamma = 1.0f;
    // Never darken images already brighter than the 0.45 target mean.
    if (mean_norm > 0.02f && mean_norm < 0.45f) {
        gamma = std::clamp(
            static_cast<float>(std::log(0.45) / std::log(mean_norm)),
            0.48f,
            1.0f
        );
    }

    const float blend = std::clamp(strength, 0.0f, 1.0f);
    float target_lut[256]{};
    float max_delta = 0.0f;
    for (int i = 0; i < 256; ++i) {
        const float orig_l = static_cast<float>(i);
        const float stretched = std::clamp((orig_l - static_cast<float>(low_bin)) / span, 0.0f, 1.0f);
        // Apply a soft shoulder above 0.88 so stretched highlights preserve detail instead of flat clipping.
        const float soft_stretched = stretched <= 0.88f
            ? stretched
            : 0.88f + (stretched - 0.88f) * (1.0f - (stretched - 0.88f) * 2.1f);
        const float lifted = std::pow(std::clamp(soft_stretched, 0.0f, 1.0f), gamma) * 255.0f;
        const float target_l = std::max(orig_l, orig_l + (lifted - orig_l) * blend);
        target_lut[i] = target_l;
        const float d = target_l - orig_l;
        if (d > max_delta) max_delta = d;
    }
    if (max_delta <= 0.05f) return;

    for (int i = 0; i < count; ++i) {
        const float orig_l = std::clamp(luma[i], 0.0f, 255.0f);
        const int idx0 = std::clamp(static_cast<int>(orig_l), 0, 255);
        const int idx1 = std::min(255, idx0 + 1);
        const float frac = orig_l - static_cast<float>(idx0);
        const float target_l = target_lut[idx0] + (target_lut[idx1] - target_lut[idx0]) * frac;
        if (target_l <= orig_l + 1e-4f) {
            luma[i] = orig_l;
            continue;
        }

        // Preserve color purity across lifted shadows while damping chroma amplification near black.
        const float ratio = target_l / std::max(orig_l, 6.0f);
        const float dark_guard = std::clamp((orig_l - 4.0f) / 16.0f, 0.0f, 1.0f);
        const float chroma_scale = std::min(1.0f + (ratio - 1.0f) * (0.76f * dark_guard), 2.35f);

        float nr = target_l + (r[i] - orig_l) * chroma_scale;
        float ng = target_l + (g[i] - orig_l) * chroma_scale;
        float nb = target_l + (b[i] - orig_l) * chroma_scale;
        gamut_fit_luma(nr, ng, nb, target_l);
        r[i] = nr;
        g[i] = ng;
        b[i] = nb;
        luma[i] = std::clamp(0.2126f * nr + 0.7152f * ng + 0.0722f * nb, 0.0f, 255.0f);
    }
}

void apply_temp_tint(float* r, float* g, float* b, int count, float temperature, float tint) {
    if (std::fabs(temperature) < 0.01f && std::fabs(tint) < 0.01f) return;
    const float raw_r = 1.0f + temperature * 0.20f + tint * 0.08f;
    const float raw_g = 1.0f - tint * 0.14f;
    const float raw_b = 1.0f - temperature * 0.20f + tint * 0.08f;
    // Normalize gains against Rec.709 luminance so white balance tweaks do not darken or brighten exposure.
    const float luma_gain = std::max(0.5f, 0.2126f * raw_r + 0.7152f * raw_g + 0.0722f * raw_b);
    const float r_gain = raw_r / luma_gain;
    const float g_gain = raw_g / luma_gain;
    const float b_gain = raw_b / luma_gain;
    for (int i = 0; i < count; ++i) {
        const float orig_l = 0.2126f * r[i] + 0.7152f * g[i] + 0.0722f * b[i];
        float nr = r[i] * r_gain;
        float ng = g[i] * g_gain;
        float nb = b[i] * b_gain;
        gamut_fit_luma(nr, ng, nb, orig_l);
        r[i] = nr;
        g[i] = ng;
        b[i] = nb;
    }
}

bool detect_grayscale(const uint8_t* rgba, int count) {
    if (!rgba || count <= 0) return false;
    const int step = std::max(1, count / 4096);
    int samples = 0;
    int chroma_pixels = 0;
    for (int i = 0; i < count; i += step) {
        const int off = i * 4;
        const int r = rgba[off];
        const int g = rgba[off + 1];
        const int b = rgba[off + 2];
        const int diff = std::max({std::abs(r - g), std::abs(g - b), std::abs(r - b)});
        if (diff > 10) chroma_pixels++;
        samples++;
    }
    return samples > 0 && (static_cast<float>(chroma_pixels) / samples) < 0.025f;
}

} // namespace purescale
