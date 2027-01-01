#include "signal_diagnostics.hpp"
#include "color_tools.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <vector>

namespace purescale {

void box_blur_float(const float* src, float* dst, float* tmp, int w, int h, int radius) {
    if (!src || !dst || !tmp || w <= 0 || h <= 0) return;
    const size_t sw = static_cast<size_t>(w);
    const size_t sh = static_cast<size_t>(h);
    if (radius <= 0) {
        std::copy(src, src + (sw * sh), dst);
        return;
    }
    const float inv_window = 1.0f / static_cast<float>(radius * 2 + 1);

    for (int y = 0; y < h; ++y) {
        const size_t ro = static_cast<size_t>(y) * sw;
        float sum = src[ro] * static_cast<float>(radius + 1);
        for (int x = 1; x <= radius; ++x) {
            sum += src[ro + static_cast<size_t>(std::min(x, w - 1))];
        }
        for (int x = 0; x < w; ++x) {
            tmp[ro + static_cast<size_t>(x)] = sum * inv_window;
            const size_t rx = static_cast<size_t>(std::max(0, x - radius));
            const size_t ax = static_cast<size_t>(std::min(w - 1, x + radius + 1));
            sum += src[ro + ax] - src[ro + rx];
        }
    }

    std::vector<float> col_sum(sw, 0.0f);
    for (int x = 0; x < w; ++x) {
        col_sum[static_cast<size_t>(x)] = tmp[static_cast<size_t>(x)] * static_cast<float>(radius + 1);
    }
    for (int y = 1; y <= radius; ++y) {
        const float* t_row = tmp + static_cast<size_t>(std::min(y, h - 1)) * sw;
        for (int x = 0; x < w; ++x) {
            col_sum[static_cast<size_t>(x)] += t_row[static_cast<size_t>(x)];
        }
    }
    for (int y = 0; y < h; ++y) {
        float* d_row = dst + static_cast<size_t>(y) * sw;
        const float* add_row = tmp + static_cast<size_t>(std::min(y + radius + 1, h - 1)) * sw;
        const float* rem_row = tmp + static_cast<size_t>(std::max(0, y - radius)) * sw;
        for (int x = 0; x < w; ++x) {
            const size_t sx = static_cast<size_t>(x);
            const float cur = col_sum[sx];
            d_row[sx] = cur * inv_window;
            col_sum[sx] = cur + (add_row[sx] - rem_row[sx]);
        }
    }
}

static void downsample_hist(const int src[256], float dst[64]) {
    float max_val = 1.0f;
    for (int i = 0; i < 64; ++i) {
        int sum = 0;
        for (int j = 0; j < 4; ++j) sum += src[i * 4 + j];
        dst[i] = static_cast<float>(sum);
        if (dst[i] > max_val) max_val = dst[i];
    }
    for (int i = 0; i < 64; ++i) dst[i] = std::clamp(dst[i] / max_val, 0.0f, 1.0f);
}

DiagnosticsResult analyze_signal(const uint8_t* rgba, int width, int height, int stride_bytes) {
    DiagnosticsResult res{};
    res.width = width;
    res.height = height;
    if (!rgba || width < 8 || height < 8) return res;

    const float scale = std::min(1.0f, 320.0f / static_cast<float>(std::max(width, height)));
    const int w = std::max(16, static_cast<int>(width * scale));
    const int h = std::max(16, static_cast<int>(height * scale));
    const int total = w * h;

    std::vector<float> r_arr(total), g_arr(total), b_arr(total), luma(total), dark(total);

    int hist_r[256]{}, hist_g[256]{}, hist_b[256]{}, hist_l[256]{};
    double sum_luma = 0.0;
    int shadow_crush = 0, hi_clip = 0;
    int sky_cnt = 0, foliage_cnt = 0, skin_cnt = 0, shadow_cnt = 0;
    int chroma_pixels = 0;

    for (int y = 0; y < h; ++y) {
        const int sy = std::clamp(static_cast<int>(y / scale), 0, height - 1);
        const uint8_t* row = rgba + static_cast<size_t>(sy) * static_cast<size_t>(stride_bytes);
        const float y_norm = static_cast<float>(y) / static_cast<float>(h);
        for (int x = 0; x < w; ++x) {
            const int sx = std::clamp(static_cast<int>(x / scale), 0, width - 1);
            const size_t off = static_cast<size_t>(sx) * 4;
            const int i = y * w + x;
            const int r = row[off];
            const int g = row[off + 1];
            const int b = row[off + 2];

            if (std::max({std::abs(r - g), std::abs(g - b), std::abs(r - b)}) > 10) {
                chroma_pixels++;
            }

            r_arr[i] = static_cast<float>(r);
            g_arr[i] = static_cast<float>(g);
            b_arr[i] = static_cast<float>(b);

            hist_r[r]++;
            hist_g[g]++;
            hist_b[b]++;

            const float l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            luma[i] = l;
            const int li = std::clamp(static_cast<int>(l), 0, 255);
            hist_l[li]++;
            sum_luma += l;
            if (li <= 12) shadow_crush++;
            if (li >= 243) hi_clip++;

            dark[i] = static_cast<float>(std::min({r, g, b})) / 255.0f;

            if (l < 52.0f) shadow_cnt++;
            const int max_c = std::max({r, g, b});
            const int min_c = std::min({r, g, b});
            const float sat = max_c == 0 ? 0.0f : static_cast<float>(max_c - min_c) / max_c;

            if (y_norm < 0.62f && l > 115.0f && b >= r - 18 && b >= g - 16 && sat < 0.62f) sky_cnt++;
            if (g > b + 12 && g >= r - 8 && l >= 28.0f && l <= 195.0f && sat > 0.16f) foliage_cnt++;
            const float cb = 128.0f - 0.168736f * r - 0.331264f * g + 0.5f * b;
            const float cr = 128.0f + 0.5f * r - 0.418688f * g - 0.081312f * b;
            if (cb >= 77.0f && cb <= 127.0f && cr >= 133.0f && cr <= 173.0f && l > 50.0f) skin_cnt++;
        }
    }

    res.is_grayscale = total > 0 && (static_cast<float>(chroma_pixels) / static_cast<float>(total)) < 0.025f;

    const int hh_w = w / 2;
    const int hh_h = h / 2;
    std::vector<float> hh_abs;
    hh_abs.reserve(static_cast<size_t>(hh_w) * hh_h);
    for (int y = 0; y < hh_h; ++y) {
        const int r0 = (y * 2) * w;
        const int r1 = r0 + w;
        for (int x = 0; x < hh_w; ++x) {
            const int x0 = x * 2;
            const float hh = (luma[r0 + x0] - luma[r0 + x0 + 1] - luma[r1 + x0] + luma[r1 + x0 + 1]) * 0.5f;
            hh_abs.push_back(std::fabs(hh));
        }
    }
    if (!hh_abs.empty()) {
        std::nth_element(hh_abs.begin(), hh_abs.begin() + hh_abs.size() / 2, hh_abs.end());
        res.wavelet_noise_sigma = hh_abs[hh_abs.size() / 2] / 0.6745f;
    }

    double lap_sum = 0.0, lap_sq = 0.0;
    int lap_cnt = 0, edge_cnt = 0;
    for (int y = 1; y < h - 1; ++y) {
        const int ro = y * w;
        for (int x = 1; x < w - 1; ++x) {
            const int i = ro + x;
            const float lap = luma[i - w] + luma[i + w] + luma[i - 1] + luma[i + 1] - 4.0f * luma[i];
            lap_sum += lap;
            lap_sq += lap * lap;
            lap_cnt++;
            const float gx = std::fabs(luma[i + 1] - luma[i - 1]);
            const float gy = std::fabs(luma[i + w] - luma[i - w]);
            if (gx + gy > 46.0f) edge_cnt++;
        }
    }
    if (lap_cnt > 0) {
        const double mean = lap_sum / lap_cnt;
        res.laplacian_blur_index = static_cast<float>(std::max(0.0, lap_sq / lap_cnt - mean * mean));
    }

    double entropy = 0.0;
    const double inv_total = 1.0 / static_cast<double>(total);
    for (int i = 0; i < 256; ++i) {
        if (hist_l[i] > 0) {
            const double p = hist_l[i] * inv_total;
            entropy -= p * std::log2(p);
        }
    }
    res.shannon_entropy_bits = static_cast<float>(entropy);
    res.shadow_crush_percent = (shadow_crush * 100.0f) / total;
    res.highlight_clip_percent = (hi_clip * 100.0f) / total;
    res.mean_luma = static_cast<float>(sum_luma / total);

    const IlluminantGains gains = estimate_shades_of_gray(r_arr.data(), g_arr.data(), b_arr.data(), total);
    res.illuminant_kelvin = gains.kelvin;
    res.illuminant_r = gains.r;
    res.illuminant_g = gains.g;
    res.illuminant_b = gains.b;

    double dark_sum = 0.0;
    int dark_samples = 0;
    for (int y = 3; y < h - 3; y += 4) {
        for (int x = 3; x < w - 3; x += 4) {
            float min_d = 1.0f;
            for (int py = y - 3; py <= y + 3; ++py) {
                for (int px = x - 3; px <= x + 3; ++px) {
                    min_d = std::min(min_d, dark[py * w + px]);
                }
            }
            dark_sum += min_d;
            dark_samples++;
        }
    }
    const float avg_dark = dark_samples > 0 ? static_cast<float>(dark_sum / dark_samples) : 0.0f;
    res.veiling_index = std::clamp(avg_dark * 185.0f, 0.0f, 100.0f);

    std::vector<float> tmp(total), g1(total), g2(total), g3(total);
    box_blur_float(luma.data(), g1.data(), tmp.data(), w, h, 1);
    box_blur_float(g1.data(), g2.data(), tmp.data(), w, h, 3);
    box_blur_float(g2.data(), g3.data(), tmp.data(), w, h, 7);
    double e0 = 0.0, e1 = 0.0, e2 = 0.0, e3 = 0.0;
    for (int i = 0; i < total; ++i) {
        e0 += std::fabs(luma[i] - g1[i]);
        e1 += std::fabs(g1[i] - g2[i]);
        e2 += std::fabs(g2[i] - g3[i]);
        e3 += g3[i];
    }
    res.pyramid.l0_noise = std::clamp(static_cast<float>((e0 / total) / 14.0), 0.0f, 1.0f);
    res.pyramid.l1_micro_texture = std::clamp(static_cast<float>((e1 / total) / 18.0), 0.0f, 1.0f);
    res.pyramid.l2_structure = std::clamp(static_cast<float>((e2 / total) / 24.0), 0.0f, 1.0f);
    res.pyramid.g3_base = std::clamp(static_cast<float>((e3 / total) / 255.0), 0.0f, 1.0f);

    res.semantic.sky_percent = (sky_cnt * 100.0f) / total;
    res.semantic.foliage_percent = (foliage_cnt * 100.0f) / total;
    res.semantic.skin_percent = (skin_cnt * 100.0f) / total;
    res.semantic.shadow_percent = (shadow_cnt * 100.0f) / total;
    res.semantic.edge_percent = (edge_cnt * 100.0f) / std::max(1, lap_cnt);

    downsample_hist(hist_r, res.histogram_r);
    downsample_hist(hist_g, res.histogram_g);
    downsample_hist(hist_b, res.histogram_b);
    downsample_hist(hist_l, res.histogram_l);
    return res;
}

DspParams recommend_autotune(const DiagnosticsResult& diag, int scale, bool grayscale_lock_auto) {
    DspParams p{};
    p.upscale_factor = std::clamp(scale, 1, 4);
    p.semantic_guidance = 0.78f;
    p.grayscale_lock = (grayscale_lock_auto && diag.is_grayscale) ? 1 : 0;

    p.dehaze_strength = std::clamp((diag.veiling_index - 18.0f) / 68.0f, 0.08f, 0.85f);
    p.denoise_luma = std::clamp((diag.wavelet_noise_sigma - 2.2f) / 11.5f, 0.05f, 0.80f);
    p.denoise_chroma = std::clamp(p.denoise_luma * 1.25f + 0.12f, 0.15f, 0.88f);
    p.shadow_lift = std::clamp(diag.shadow_crush_percent / 28.0f + (diag.mean_luma < 92.0f ? 0.25f : 0.08f), 0.08f, 0.65f);
    p.highlight_recovery = std::clamp(diag.highlight_clip_percent / 16.0f + 0.10f, 0.08f, 0.55f);
    p.brighten = diag.mean_luma < 105.0f ? std::clamp((110.0f - diag.mean_luma) / 90.0f, 0.0f, 0.72f) : 0.0f;
    p.contrast = diag.shannon_entropy_bits < 6.8f ? 0.18f : 0.08f;

    const float blur_deficit = std::clamp(1.0f - diag.laplacian_blur_index / 420.0f, 0.0f, 1.0f);
    p.micro_texture = std::clamp(0.26f + blur_deficit * 0.44f - p.denoise_luma * 0.22f, 0.14f, 0.78f);
    p.structural_clarity = std::clamp(0.18f + blur_deficit * 0.30f, 0.12f, 0.56f);
    p.contour_sharpen = std::clamp(0.20f + blur_deficit * 0.36f, 0.14f, 0.64f);

    const float cast_strength = std::max({std::fabs(diag.illuminant_r - 1.0f), std::fabs(diag.illuminant_g - 1.0f), std::fabs(diag.illuminant_b - 1.0f)});
    p.auto_white_balance = std::clamp(cast_strength * 2.4f, 0.15f, 0.80f);
    p.color_strength = p.grayscale_lock ? 0.0f : std::clamp(0.25f + p.dehaze_strength * 0.30f, 0.18f, 0.65f);
    p.vibrance = p.grayscale_lock ? 0.0f : std::clamp(0.08f + p.dehaze_strength * 0.14f, 0.0f, 0.26f);
    return p;
}

void generate_semantic_overlay(
    const uint8_t* src_rgba,
    int width,
    int height,
    int stride_bytes,
    SemanticOverlayMode mode,
    uint8_t* dst_rgba,
    int dst_stride_bytes
) {
    if (!src_rgba || !dst_rgba || width <= 0 || height <= 0) return;

    for (int y = 0; y < height; ++y) {
        std::memset(dst_rgba + static_cast<size_t>(y) * static_cast<size_t>(dst_stride_bytes), 0, static_cast<size_t>(width) * 4);
    }
    if (mode == SemanticOverlayMode::Off) return;

    for (int y = 1; y < height - 1; ++y) {
        const size_t sy = static_cast<size_t>(y);
        const size_t s_stride = static_cast<size_t>(stride_bytes);
        const uint8_t* row = src_rgba + sy * s_stride;
        const uint8_t* row_up = src_rgba + (sy - 1) * s_stride;
        const uint8_t* row_dn = src_rgba + (sy + 1) * s_stride;
        uint8_t* out_row = dst_rgba + sy * static_cast<size_t>(dst_stride_bytes);
        const float y_norm = static_cast<float>(y) / static_cast<float>(height);

        for (int x = 1; x < width - 1; ++x) {
            const int o = x * 4;
            const int r = row[o];
            const int g = row[o + 1];
            const int b = row[o + 2];
            const float l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            const int max_c = std::max({r, g, b});
            const int min_c = std::min({r, g, b});
            const float sat = max_c == 0 ? 0.0f : static_cast<float>(max_c - min_c) / max_c;

            const bool is_sky = y_norm < 0.62f && l > 115.0f && b >= r - 18 && b >= g - 16 && sat < 0.62f;
            const bool is_foliage = g > b + 12 && g >= r - 8 && l >= 28.0f && l <= 195.0f && sat > 0.16f;
            const float cb = 128.0f - 0.168736f * r - 0.331264f * g + 0.5f * b;
            const float cr = 128.0f + 0.5f * r - 0.418688f * g - 0.081312f * b;
            const bool is_skin = cb >= 77.0f && cb <= 127.0f && cr >= 133.0f && cr <= 173.0f && l > 50.0f;

            const float l_left = 0.2126f * row[o - 4] + 0.7152f * row[o - 3] + 0.0722f * row[o - 2];
            const float l_right = 0.2126f * row[o + 4] + 0.7152f * row[o + 5] + 0.0722f * row[o + 6];
            const float l_up = 0.2126f * row_up[o] + 0.7152f * row_up[o + 1] + 0.0722f * row_up[o + 2];
            const float l_dn = 0.2126f * row_dn[o] + 0.7152f * row_dn[o + 1] + 0.0722f * row_dn[o + 2];
            const bool is_edge = (std::fabs(l_right - l_left) + std::fabs(l_dn - l_up)) > 52.0f;

            uint8_t cr_out = 0, cg_out = 0, cb_out = 0, ca_out = 0;
            if ((mode == SemanticOverlayMode::Edges || mode == SemanticOverlayMode::All) && is_edge) {
                cr_out = 92; cg_out = 226; cb_out = 210; ca_out = 190;
            } else if ((mode == SemanticOverlayMode::Sky || mode == SemanticOverlayMode::All) && is_sky) {
                cr_out = 56; cg_out = 189; cb_out = 248; ca_out = 96;
            } else if ((mode == SemanticOverlayMode::Foliage || mode == SemanticOverlayMode::All) && is_foliage) {
                cr_out = 52; cg_out = 211; cb_out = 153; ca_out = 96;
            } else if ((mode == SemanticOverlayMode::Skin || mode == SemanticOverlayMode::All) && is_skin) {
                cr_out = 251; cg_out = 191; cb_out = 36; ca_out = 104;
            }

            out_row[o] = cr_out;
            out_row[o + 1] = cg_out;
            out_row[o + 2] = cb_out;
            out_row[o + 3] = ca_out;
        }
    }
}

} // namespace purescale
