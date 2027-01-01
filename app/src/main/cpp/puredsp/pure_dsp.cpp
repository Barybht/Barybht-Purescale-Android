#include "pure_dsp.hpp"
#include "color_tools.hpp"
#include "signal_diagnostics.hpp"
#include "tile_runner.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>
#include <vector>

namespace purescale {

namespace {

constexpr float kPi = 3.14159265358979323846f;

inline bool is_cancelled(const std::atomic<bool>* flag) {
    return flag != nullptr && flag->load(std::memory_order_relaxed);
}

inline float sinc(float x) {
    if (std::fabs(x) < 1e-5f) return 1.0f;
    const float px = kPi * x;
    return std::sin(px) / px;
}

inline float lanczos_weight(float x, float a) {
    const float ax = std::fabs(x);
    if (ax >= a) return 0.0f;
    return sinc(ax) * sinc(ax / a);
}

constexpr int kMaxLanczosTaps = 24;

struct ResampleTap {
    int start = 0;
    int count = 6;
    bool interior = false;
    float weights[kMaxLanczosTaps]{};
};

std::vector<ResampleTap> build_lanczos3_taps(int src_len, int dst_len, bool is_downscale) {
    std::vector<ResampleTap> taps(static_cast<size_t>(dst_len));
    constexpr float a = 3.0f;
    const float scale = static_cast<float>(src_len) / static_cast<float>(dst_len);
    const float filter_scale = is_downscale ? (1.0f / scale) : 1.0f;
    const float support = is_downscale ? std::min(11.0f, a * scale) : a;

    for (int i = 0; i < dst_len; ++i) {
        const float center = (static_cast<float>(i) + 0.5f) * scale - 0.5f;
        int start = 0;
        int count = 6;
        if (is_downscale) {
            const int i_min = static_cast<int>(std::floor(center - support)) + 1;
            const int i_max = static_cast<int>(std::floor(center + support));
            start = i_min;
            count = std::clamp(i_max - i_min + 1, 6, kMaxLanczosTaps);
        } else {
            const int center_i = static_cast<int>(std::floor(center));
            start = center_i - 2;
            count = 6;
        }
        float sum = 0.0f;
        ResampleTap tap{};
        tap.start = start;
        tap.count = count;
        tap.interior = (start >= 0 && start + count <= src_len);
        for (int k = 0; k < count; ++k) {
            const float d = (static_cast<float>(start + k) - center) * filter_scale;
            const float w = lanczos_weight(d, a);
            tap.weights[k] = w;
            sum += w;
        }
        const float inv = (std::fabs(sum) > 1e-6f) ? (1.0f / sum) : 1.0f;
        for (int k = 0; k < count; ++k) tap.weights[k] *= inv;
        taps[static_cast<size_t>(i)] = tap;
    }
    return taps;
}

inline float soft_core(float v, float thresh) {
    const float av = std::fabs(v);
    if (av >= thresh) return v;
    return v * (av / std::max(thresh, 1e-4f)) * 0.32f;
}

inline void gamut_fit_luma(float& r, float& g, float& b, float anchor_l) {
    const float anchor = std::clamp(anchor_l, 0.0f, 255.0f);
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

void apply_jpeg_repair(
    float* r,
    float* g,
    float* b,
    float* l,
    int w,
    int h,
    float strength,
    const std::atomic<bool>* cancel_flag
) {
    if (strength <= 0.02f || w < 4 || h < 4) return;
    const size_t total = static_cast<size_t>(w) * static_cast<size_t>(h);
    std::vector<float> dr(total, 0.0f);
    std::vector<float> dg(total, 0.0f);
    std::vector<float> db(total, 0.0f);
    const float blend = std::clamp(strength * 0.78f, 0.0f, 0.78f);
    const size_t sw = static_cast<size_t>(w);

    auto accumulate_pair = [&](size_t a, size_t b_idx, float scale, float max_diff) -> bool {
        const float diff = std::fabs(l[a] - l[b_idx]);
        if (diff > 1.5f && diff < max_diff) {
            const float half_w = blend * scale * (1.0f - diff / max_diff) * 0.5f;
            const float diff_r = (r[b_idx] - r[a]) * half_w;
            const float diff_g = (g[b_idx] - g[a]) * half_w;
            const float diff_b = (b[b_idx] - b[a]) * half_w;
            dr[a] += diff_r;
            dg[a] += diff_g;
            db[a] += diff_b;
            dr[b_idx] -= diff_r;
            dg[b_idx] -= diff_g;
            db[b_idx] -= diff_b;
            return true;
        }
        return false;
    };

    for (int y = 1; y < h - 1; ++y) {
        if ((y & 127) == 0 && is_cancelled(cancel_flag)) return;
        const bool y_edge = (y % 8 == 0);
        const size_t ro = static_cast<size_t>(y) * sw;
        for (int x = 1; x < w - 1; ++x) {
            const bool x_edge = (x % 8 == 0);
            if (!x_edge && !y_edge) continue;
            const size_t i = ro + static_cast<size_t>(x);
            if (y_edge && accumulate_pair(i, i - sw, 1.0f, 32.0f)) {
                // Feather 1-px neighbor rows on smoothed block seams to break stair-step plateaus.
                if (y >= 2) accumulate_pair(i - sw, i - 2 * sw, 0.34f, 16.0f);
                if (y + 1 < h) accumulate_pair(i + sw, i, 0.34f, 16.0f);
            }
            if (x_edge && accumulate_pair(i, i - 1, 1.0f, 32.0f)) {
                if (x >= 2) accumulate_pair(i - 1, i - 2, 0.34f, 16.0f);
                if (x + 1 < w) accumulate_pair(i + 1, i, 0.34f, 16.0f);
            }
        }
    }
    for (size_t i = 0; i < total; ++i) {
        r[i] = std::clamp(r[i] + dr[i], 0.0f, 255.0f);
        g[i] = std::clamp(g[i] + dg[i], 0.0f, 255.0f);
        b[i] = std::clamp(b[i] + db[i], 0.0f, 255.0f);
        l[i] = 0.2126f * r[i] + 0.7152f * g[i] + 0.0722f * b[i];
    }
}

void write_rgba_from_planes(
    const std::vector<float>& r_arr,
    const std::vector<float>& g_arr,
    const std::vector<float>& b_arr,
    const std::vector<uint8_t>& alpha_arr,
    int w,
    int h,
    RgbaImage& out_image
) {
    out_image.width = w;
    out_image.height = h;
    const size_t total = static_cast<size_t>(w) * static_cast<size_t>(h);
    out_image.pixels.resize(total * 4);
    for (size_t i = 0; i < total; ++i) {
        const size_t off = i * 4;
        out_image.pixels[off] = static_cast<uint8_t>(std::clamp(r_arr[i], 0.0f, 255.0f) + 0.5f);
        out_image.pixels[off + 1] = static_cast<uint8_t>(std::clamp(g_arr[i], 0.0f, 255.0f) + 0.5f);
        out_image.pixels[off + 2] = static_cast<uint8_t>(std::clamp(b_arr[i], 0.0f, 255.0f) + 0.5f);
        out_image.pixels[off + 3] = alpha_arr[i];
    }
}

} // namespace

void resample_lanczos3(
    const RgbaImage& src,
    RgbaImage& dst,
    int out_w,
    int out_h,
    float crisp,
    const std::atomic<bool>* cancel_flag
) {
    if (src.width <= 0 || src.height <= 0 || out_w <= 0 || out_h <= 0) {
        dst.width = 0;
        dst.height = 0;
        dst.pixels.clear();
        return;
    }
    const size_t src_w = static_cast<size_t>(src.width);
    const size_t src_h = static_cast<size_t>(src.height);
    const size_t dst_w = static_cast<size_t>(out_w);
    const size_t dst_h = static_cast<size_t>(out_h);
    if (src_w > (std::numeric_limits<size_t>::max() / 4) / src_h ||
        dst_w > (std::numeric_limits<size_t>::max() / 4) / dst_h) {
        dst.width = 0;
        dst.height = 0;
        dst.pixels.clear();
        return;
    }
    if (src.pixels.size() < src_w * src_h * 4) {
        dst.width = 0;
        dst.height = 0;
        dst.pixels.clear();
        return;
    }

    dst.width = out_w;
    dst.height = out_h;
    dst.pixels.resize(dst_w * dst_h * 4);

    if (out_w == src.width && out_h == src.height) {
        std::memcpy(dst.pixels.data(), src.pixels.data(), dst_w * dst_h * 4);
    } else {
        // Scan alpha once so opaque inputs (JPEG/RGB) skip 25% of filter work and ring memory.
        bool has_alpha = false;
        const size_t total_src_bytes = src_w * src_h * 4;
        for (size_t i = 3; i < total_src_bytes; i += 4) {
            if (src.pixels[i] != 255) {
                has_alpha = true;
                break;
            }
        }
        const int active_channels = has_alpha ? 4 : 3;

        const bool downscale_x = out_w < src.width;
        const bool downscale_y = out_h < src.height;
        const bool use_minmax = !downscale_x && !downscale_y;
        const auto x_taps = build_lanczos3_taps(src.width, out_w, downscale_x);
        const auto y_taps = build_lanczos3_taps(src.height, out_h, downscale_y);

        // Compute horizontal pass lazily into a small circular ring buffer so 4K resamples avoid ~200 MB spikes.
        const int ring_size = std::min(src.height, kMaxLanczosTaps + 2);
        const size_t ring_row_elems = dst_w * static_cast<size_t>(active_channels);
        std::vector<float> horiz(static_cast<size_t>(ring_size) * ring_row_elems);
        std::vector<uint8_t> h_min;
        std::vector<uint8_t> h_max;
        if (use_minmax) {
            h_min.resize(static_cast<size_t>(ring_size) * ring_row_elems);
            h_max.resize(static_cast<size_t>(ring_size) * ring_row_elems);
        }

        auto compute_horiz_row = [&](int sy, int slot) {
            const uint8_t* src_row = src.pixels.data() + static_cast<size_t>(sy) * src_w * 4;
            float* dst_f = horiz.data() + static_cast<size_t>(slot) * ring_row_elems;
            uint8_t* dst_mn = use_minmax ? (h_min.data() + static_cast<size_t>(slot) * ring_row_elems) : nullptr;
            uint8_t* dst_mx = use_minmax ? (h_max.data() + static_cast<size_t>(slot) * ring_row_elems) : nullptr;
            for (int x = 0; x < out_w; ++x) {
                const ResampleTap& tap = x_taps[static_cast<size_t>(x)];
                float acc[4]{};
                uint8_t mn[4]{255, 255, 255, 255};
                uint8_t mx[4]{0, 0, 0, 0};

                if (tap.interior) {
                    const uint8_t* p = src_row + static_cast<size_t>(tap.start) * 4;
                    for (int k = 0; k < tap.count; ++k) {
                        const float w = tap.weights[k];
                        for (int c = 0; c < active_channels; ++c) {
                            const uint8_t v = p[c];
                            acc[c] += static_cast<float>(v) * w;
                            if (use_minmax && (k == 2 || k == 3)) {
                                if (v < mn[c]) mn[c] = v;
                                if (v > mx[c]) mx[c] = v;
                            }
                        }
                        p += 4;
                    }
                } else {
                    for (int k = 0; k < tap.count; ++k) {
                        const int sx = std::clamp(tap.start + k, 0, src.width - 1);
                        const uint8_t* p = src_row + static_cast<size_t>(sx) * 4;
                        const float w = tap.weights[k];
                        for (int c = 0; c < active_channels; ++c) {
                            const uint8_t v = p[c];
                            acc[c] += static_cast<float>(v) * w;
                            if (use_minmax && (k == 2 || k == 3)) {
                                if (v < mn[c]) mn[c] = v;
                                if (v > mx[c]) mx[c] = v;
                            }
                        }
                    }
                }
                const size_t doff = static_cast<size_t>(x) * static_cast<size_t>(active_channels);
                for (int c = 0; c < active_channels; ++c) {
                    const size_t idx = doff + static_cast<size_t>(c);
                    if (use_minmax) {
                        dst_f[idx] = std::clamp(acc[c], static_cast<float>(mn[c]), static_cast<float>(mx[c]));
                        dst_mn[idx] = mn[c];
                        dst_mx[idx] = mx[c];
                    } else {
                        dst_f[idx] = std::clamp(acc[c], 0.0f, 255.0f);
                    }
                }
            }
        };

        int next_sy = 0;
        const float* y_row_ptrs[kMaxLanczosTaps]{};
        const uint8_t* y_min_ptrs[kMaxLanczosTaps]{};
        const uint8_t* y_max_ptrs[kMaxLanczosTaps]{};
        for (int y = 0; y < out_h; ++y) {
            if ((y & 63) == 0 && is_cancelled(cancel_flag)) return;
            const ResampleTap& tap = y_taps[static_cast<size_t>(y)];
            const int max_sy = std::clamp(tap.start + tap.count - 1, 0, src.height - 1);
            while (next_sy <= max_sy) {
                compute_horiz_row(next_sy, next_sy % ring_size);
                ++next_sy;
            }
            for (int k = 0; k < tap.count; ++k) {
                const int sy = std::clamp(tap.start + k, 0, src.height - 1);
                const size_t slot_off = static_cast<size_t>(sy % ring_size) * ring_row_elems;
                y_row_ptrs[k] = horiz.data() + slot_off;
                if (use_minmax) {
                    y_min_ptrs[k] = h_min.data() + slot_off;
                    y_max_ptrs[k] = h_max.data() + slot_off;
                }
            }
            uint8_t* out_row = dst.pixels.data() + static_cast<size_t>(y) * dst_w * 4;
            for (int x = 0; x < out_w; ++x) {
                const size_t xoff = static_cast<size_t>(x) * static_cast<size_t>(active_channels);
                float acc[4]{};
                uint8_t mn[4]{255, 255, 255, 255};
                uint8_t mx[4]{0, 0, 0, 0};
                for (int k = 0; k < tap.count; ++k) {
                    const float w = tap.weights[k];
                    const float* row_f = y_row_ptrs[k] + xoff;
                    for (int c = 0; c < active_channels; ++c) {
                        acc[c] += row_f[c] * w;
                    }
                    if (use_minmax && (k == 2 || k == 3)) {
                        const uint8_t* row_mn = y_min_ptrs[k] + xoff;
                        const uint8_t* row_mx = y_max_ptrs[k] + xoff;
                        for (int c = 0; c < active_channels; ++c) {
                            if (row_mn[c] < mn[c]) mn[c] = row_mn[c];
                            if (row_mx[c] > mx[c]) mx[c] = row_mx[c];
                        }
                    }
                }
                const size_t doff = static_cast<size_t>(x) * 4;
                for (int c = 0; c < active_channels; ++c) {
                    const float clamped = use_minmax
                        ? std::clamp(acc[c], static_cast<float>(mn[c]), static_cast<float>(mx[c]))
                        : std::clamp(acc[c], 0.0f, 255.0f);
                    out_row[doff + static_cast<size_t>(c)] =
                        static_cast<uint8_t>(std::clamp(clamped, 0.0f, 255.0f) + 0.5f);
                }
                if (!has_alpha) {
                    out_row[doff + 3] = 255;
                }
            }
        }
    }

    if (crisp <= 0.02f || out_w < 3 || out_h < 3) return;
    // Use a 3-row rolling buffer instead of duplicating the full output image.
    const size_t row_bytes = dst_w * 4;
    std::vector<uint8_t> prev_row(row_bytes);
    std::vector<uint8_t> curr_row(row_bytes);
    std::vector<uint8_t> next_row(row_bytes);
    std::memcpy(prev_row.data(), dst.pixels.data(), row_bytes);
    std::memcpy(curr_row.data(), dst.pixels.data() + row_bytes, row_bytes);
    std::memcpy(next_row.data(), dst.pixels.data() + row_bytes * 2, row_bytes);

    const float k = std::clamp(crisp, 0.0f, 0.65f);
    for (int y = 1; y < out_h - 1; ++y) {
        if ((y & 127) == 0 && is_cancelled(cancel_flag)) return;
        uint8_t* out_row = dst.pixels.data() + static_cast<size_t>(y) * row_bytes;
        for (int x = 1; x < out_w - 1; ++x) {
            const size_t c = static_cast<size_t>(x) * 4;
            for (int ch = 0; ch < 3; ++ch) {
                const size_t idx = c + static_cast<size_t>(ch);
                const float avg = (
                    static_cast<float>(prev_row[idx]) +
                    static_cast<float>(next_row[idx]) +
                    static_cast<float>(curr_row[idx - 4]) +
                    static_cast<float>(curr_row[idx + 4])
                ) * 0.25f;
                const float cv = static_cast<float>(curr_row[idx]);
                const float raw_d = soft_core(cv - avg, 1.35f);
                const float d = std::clamp(raw_d, -16.0f, 16.0f) * k;
                out_row[idx] = static_cast<uint8_t>(std::clamp(cv + d, 0.0f, 255.0f) + 0.5f);
            }
        }
        if (y + 2 < out_h) {
            prev_row.swap(curr_row);
            curr_row.swap(next_row);
            std::memcpy(next_row.data(), dst.pixels.data() + static_cast<size_t>(y + 2) * row_bytes, row_bytes);
        }
    }
}

bool apply_pre_dsp(
    const uint8_t* src_rgba,
    int src_w,
    int src_h,
    int src_stride_bytes,
    const DspParams& params,
    RgbaImage& out_image,
    const std::atomic<bool>* cancel_flag
) {
    if (!src_rgba || src_w <= 0 || src_h <= 0) return false;
    const size_t row_bytes = static_cast<size_t>(src_w) * 4;
    if (static_cast<size_t>(src_stride_bytes) < row_bytes) return false;
    if (static_cast<size_t>(src_w) > (std::numeric_limits<size_t>::max() / 4) / static_cast<size_t>(src_h)) {
        return false;
    }
    if (is_cancelled(cancel_flag)) return false;

    const bool any_pre =
        params.jpeg_repair > 0.02f ||
        params.denoise_luma > 0.02f ||
        params.denoise_chroma > 0.02f ||
        params.dehaze_strength > 0.02f;
    if (!any_pre) {
        out_image.width = src_w;
        out_image.height = src_h;
        out_image.pixels.resize(row_bytes * static_cast<size_t>(src_h));
        if (static_cast<size_t>(src_stride_bytes) == row_bytes) {
            std::memcpy(out_image.pixels.data(), src_rgba, row_bytes * static_cast<size_t>(src_h));
        } else {
            for (int y = 0; y < src_h; ++y) {
                std::memcpy(
                    out_image.pixels.data() + static_cast<size_t>(y) * row_bytes,
                    src_rgba + static_cast<size_t>(y) * static_cast<size_t>(src_stride_bytes),
                    row_bytes
                );
            }
        }
        return !is_cancelled(cancel_flag);
    }

    const int total = src_w * src_h;
    std::vector<float> r_arr(total), g_arr(total), b_arr(total), l_arr(total);
    std::vector<uint8_t> alpha_arr(total, 255);

    for (int y = 0; y < src_h; ++y) {
        const uint8_t* row = src_rgba + static_cast<size_t>(y) * static_cast<size_t>(src_stride_bytes);
        const size_t ro = static_cast<size_t>(y) * static_cast<size_t>(src_w);
        for (int x = 0; x < src_w; ++x) {
            const size_t off = static_cast<size_t>(x) * 4;
            const size_t i = ro + static_cast<size_t>(x);
            const float r = static_cast<float>(row[off]);
            const float g = static_cast<float>(row[off + 1]);
            const float b = static_cast<float>(row[off + 2]);
            r_arr[i] = r;
            g_arr[i] = g;
            b_arr[i] = b;
            alpha_arr[i] = row[off + 3];
            l_arr[i] = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        }
    }

    apply_jpeg_repair(r_arr.data(), g_arr.data(), b_arr.data(), l_arr.data(), src_w, src_h, params.jpeg_repair, cancel_flag);
    if (is_cancelled(cancel_flag)) return false;

    if (params.denoise_luma > 0.02f || params.denoise_chroma > 0.02f) {
        std::vector<float> tmp(total), br(total), bg(total), bb(total);
        box_blur_float(r_arr.data(), br.data(), tmp.data(), src_w, src_h, 2);
        box_blur_float(g_arr.data(), bg.data(), tmp.data(), src_w, src_h, 2);
        box_blur_float(b_arr.data(), bb.data(), tmp.data(), src_w, src_h, 2);
        const float ld = std::clamp(params.denoise_luma, 0.0f, 1.0f);
        const float cd = std::clamp(params.denoise_chroma, 0.0f, 1.0f);
        const float edge_th = 11.0f + ld * 30.0f;
        for (int i = 0; i < total; ++i) {
            const float orig_l = l_arr[i];
            const float bl_l = 0.2126f * br[i] + 0.7152f * bg[i] + 0.0722f * bb[i];
            const float edge_diff = std::fabs(orig_l - bl_l);
            const float w_lin = std::clamp(1.0f - edge_diff / edge_th, 0.0f, 1.0f);
            const float w_luma = w_lin * w_lin * (3.0f - 2.0f * w_lin);
            const float tl = orig_l + (bl_l - orig_l) * (ld * 0.88f * w_luma);
            // Gate chroma smoothing across strong luma boundaries so crisp edges do not color-bleed.
            const float cw = cd * 0.90f * std::clamp(1.0f - edge_diff / 46.0f, 0.20f, 1.0f);
            float nr = tl + (r_arr[i] - orig_l) * (1.0f - cw) + (br[i] - bl_l) * cw;
            float ng = tl + (g_arr[i] - orig_l) * (1.0f - cw) + (bg[i] - bl_l) * cw;
            float nb = tl + (b_arr[i] - orig_l) * (1.0f - cw) + (bb[i] - bl_l) * cw;
            gamut_fit_luma(nr, ng, nb, tl);
            r_arr[i] = nr;
            g_arr[i] = ng;
            b_arr[i] = nb;
            l_arr[i] = std::clamp(tl, 0.0f, 255.0f);
        }
    }
    if (is_cancelled(cancel_flag)) return false;

    if (params.dehaze_strength > 0.02f) {
        const float omega = std::clamp(0.74f * params.dehaze_strength, 0.0f, 0.86f);
        std::vector<float> dark(total), refined(total), tmp(total);
        float ar = 210.0f, ag = 215.0f, ab = 220.0f;
        float best_nonclip = -1.0f;
        float best_any = -1.0f;
        float fallback_r = 210.0f, fallback_g = 215.0f, fallback_b = 220.0f;
        const int stride = std::max(1, total / 2400);
        for (int i = 0; i < total; ++i) dark[i] = std::min({r_arr[i], g_arr[i], b_arr[i]});
        for (int i = 0; i < total; i += stride) {
            const float d = dark[i];
            if (d <= 246.0f && d > best_nonclip) {
                best_nonclip = d;
                ar = std::clamp(r_arr[i], 175.0f, 242.0f);
                ag = std::clamp(g_arr[i], 180.0f, 242.0f);
                ab = std::clamp(b_arr[i], 185.0f, 242.0f);
            }
            if (d > best_any) {
                best_any = d;
                fallback_r = std::clamp(r_arr[i], 175.0f, 242.0f);
                fallback_g = std::clamp(g_arr[i], 180.0f, 242.0f);
                fallback_b = std::clamp(b_arr[i], 185.0f, 242.0f);
            }
        }
        if (best_nonclip < 0.0f) {
            ar = fallback_r;
            ag = fallback_g;
            ab = fallback_b;
        }
        const float air_avg = (ar + ag + ab) / 3.0f;
        ar = ar * 0.65f + air_avg * 0.35f;
        ag = ag * 0.65f + air_avg * 0.35f;
        ab = ab * 0.65f + air_avg * 0.35f;
        // Reuse dark buffer in-place for normalized dark channel to save one full float plane.
        const float inv_ar = 1.0f / ar;
        const float inv_ag = 1.0f / ag;
        const float inv_ab = 1.0f / ab;
        for (int i = 0; i < total; ++i) dark[i] = std::min({r_arr[i] * inv_ar, g_arr[i] * inv_ag, b_arr[i] * inv_ab});
        const int rad = std::max(4, std::min(src_w, src_h) / 48);
        box_blur_float(dark.data(), refined.data(), tmp.data(), src_w, src_h, rad);
        for (int i = 0; i < total; ++i) {
            const float d_px = dark[i];
            const float d_box = refined[i];
            // Snap transmission toward per-pixel dark channel near strong silhouette edges to prevent halos.
            const float edge_blend = std::clamp(std::fabs(d_box - d_px) * 3.0f, 0.0f, 0.72f);
            const float dc = d_box + (d_px - d_box) * edge_blend;
            const float luma_n = std::clamp((0.2126f * r_arr[i] + 0.7152f * g_arr[i] + 0.0722f * b_arr[i]) / 255.0f, 0.0f, 1.0f);
            const float sky_floor = 0.28f + std::clamp((luma_n - 0.52f) / 0.42f, 0.0f, 1.0f) * 0.34f;
            const float shadow_damp = luma_n < 0.16f ? (0.78f + 0.22f * (luma_n / 0.16f)) : 1.0f;
            const float t = std::clamp(1.0f - (omega * shadow_damp) * dc, sky_floor, 1.0f);
            const float inv_t = 1.0f / t;
            r_arr[i] = std::clamp((r_arr[i] - ar) * inv_t + ar, 0.0f, 255.0f);
            g_arr[i] = std::clamp((g_arr[i] - ag) * inv_t + ag, 0.0f, 255.0f);
            b_arr[i] = std::clamp((b_arr[i] - ab) * inv_t + ab, 0.0f, 255.0f);
        }
    }

    write_rgba_from_planes(r_arr, g_arr, b_arr, alpha_arr, src_w, src_h, out_image);
    return !is_cancelled(cancel_flag);
}

bool apply_post_dsp(
    const RgbaImage& src,
    const DspParams& params,
    const std::string& model_id,
    RgbaImage& out_image,
    const std::atomic<bool>* cancel_flag
) {
    const int w = src.width;
    const int h = src.height;
    if (w <= 0 || h <= 0 || src.pixels.empty()) return false;
    if (is_cancelled(cancel_flag)) return false;

    const bool any_post =
        params.auto_white_balance > 0.01f ||
        params.color_strength > 0.01f ||
        std::fabs(params.temperature) >= 0.01f ||
        std::fabs(params.tint) >= 0.01f ||
        params.brighten > 0.01f ||
        params.micro_texture > 0.02f ||
        params.structural_clarity > 0.02f ||
        params.contour_sharpen > 0.02f ||
        std::fabs(params.exposure_ev) > 0.01f ||
        params.shadow_lift > 0.01f ||
        params.highlight_recovery > 0.01f ||
        std::fabs(params.contrast) > 0.01f ||
        std::fabs(params.vibrance) > 0.01f ||
        params.grayscale_lock != 0;

    if (!any_post) {
        out_image = src;
        return true;
    }

    const int total = w * h;
    std::vector<float> r_arr(total), g_arr(total), b_arr(total), l_arr(total);
    std::vector<uint8_t> alpha_arr(total, 255);

    for (int i = 0; i < total; ++i) {
        const size_t off = static_cast<size_t>(i) * 4;
        const float r = static_cast<float>(src.pixels[off]);
        const float g = static_cast<float>(src.pixels[off + 1]);
        const float b = static_cast<float>(src.pixels[off + 2]);
        r_arr[i] = r;
        g_arr[i] = g;
        b_arr[i] = b;
        alpha_arr[i] = src.pixels[off + 3];
        l_arr[i] = 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    const bool did_wb = params.auto_white_balance > 0.01f || params.color_strength > 0.01f;
    const bool did_tt = std::fabs(params.temperature) >= 0.01f || std::fabs(params.tint) >= 0.01f;
    if (did_wb) {
        const IlluminantGains g_est = estimate_shades_of_gray(r_arr.data(), g_arr.data(), b_arr.data(), total);
        const float wb = std::clamp(std::max(params.auto_white_balance, params.color_strength * 0.65f), 0.0f, 1.0f);
        const float raw_gr = 1.0f + (std::clamp(1.0f / g_est.r, 0.76f, 1.32f) - 1.0f) * wb;
        const float raw_gg = 1.0f + (std::clamp(1.0f / g_est.g, 0.84f, 1.18f) - 1.0f) * wb;
        const float raw_gb = 1.0f + (std::clamp(1.0f / g_est.b, 0.76f, 1.32f) - 1.0f) * wb;
        const float wb_luma = std::max(0.5f, 0.2126f * raw_gr + 0.7152f * raw_gg + 0.0722f * raw_gb);
        const float gr = raw_gr / wb_luma;
        const float gg = raw_gg / wb_luma;
        const float gb = raw_gb / wb_luma;
        for (int i = 0; i < total; ++i) {
            float nr = r_arr[i] * gr;
            float ng = g_arr[i] * gg;
            float nb = b_arr[i] * gb;
            gamut_fit_luma(nr, ng, nb, l_arr[i]);
            r_arr[i] = nr;
            g_arr[i] = ng;
            b_arr[i] = nb;
        }
    }
    if (did_tt) {
        apply_temp_tint(r_arr.data(), g_arr.data(), b_arr.data(), total, params.temperature, params.tint);
    }
    if (did_wb || did_tt) {
        for (int i = 0; i < total; ++i) l_arr[i] = 0.2126f * r_arr[i] + 0.7152f * g_arr[i] + 0.0722f * b_arr[i];
    }
    apply_auto_brighten(r_arr.data(), g_arr.data(), b_arr.data(), l_arr.data(), total, params.brighten);
    if (is_cancelled(cancel_flag)) return false;

    const bool need_pyr = params.micro_texture > 0.02f || params.structural_clarity > 0.02f || params.contour_sharpen > 0.02f;
    const bool is_line_art = model_id.find("anime") != std::string::npos || model_id.find("manga") != std::string::npos;
    const float ev_mult = std::pow(2.0f, params.exposure_ev);
    const bool has_ev = std::fabs(ev_mult - 1.0f) > 1e-4f;
    std::vector<float> detail_base;
    if (need_pyr) {
        // Collapse the 3 pyramid layers sequentially into l_arr so only 3 scratch planes exist at peak RAM.
        std::vector<float> b1(total), b2(total), tmp(total);
        const float c_gain = params.contour_sharpen * (is_line_art ? 1.45f : 1.18f);
        const float m_gain = params.micro_texture * 1.35f;
        const float s_gain = params.structural_clarity * 0.92f;
        const float core_c = is_line_art ? 0.65f : 1.45f;
        const float core_m = is_line_art ? 0.45f : 0.85f;

        box_blur_float(l_arr.data(), b1.data(), tmp.data(), w, h, 1);
        for (int i = 0; i < total; ++i) {
            const float band0 = soft_core(l_arr[i] - b1[i], core_c);
            l_arr[i] = std::clamp(band0, -22.0f, 22.0f) * c_gain;
        }
        box_blur_float(b1.data(), b2.data(), tmp.data(), w, h, 3);
        for (int i = 0; i < total; ++i) {
            const float band1 = soft_core(b1[i] - b2[i], core_m);
            l_arr[i] += std::clamp(band1, -28.0f, 28.0f) * m_gain;
        }
        box_blur_float(b2.data(), b1.data(), tmp.data(), w, h, 8);
        std::vector<float>().swap(tmp);
        for (int i = 0; i < total; ++i) {
            const float raw_dl = (l_arr[i] + std::clamp(b2[i] - b1[i], -36.0f, 36.0f) * s_gain) * ev_mult;
            l_arr[i] = raw_dl / (1.0f + std::fabs(raw_dl) / 56.0f);
        }
        detail_base = std::move(l_arr);
    } else {
        std::vector<float>().swap(l_arr);
    }

    const float eff_vibrance = params.vibrance + params.color_strength * 0.26f;
    const bool need_tone_curve =
        params.shadow_lift > 0.01f ||
        params.highlight_recovery > 0.01f ||
        std::fabs(params.contrast) > 0.01f;
    const bool apply_semantic = need_pyr && !is_line_art && params.semantic_guidance > 0.02f;
    const bool do_grayscale = params.grayscale_lock != 0;
    const bool do_vibrance = !do_grayscale && std::fabs(eff_vibrance) > 0.01f;
    const bool need_skin_cue = !do_grayscale && !is_line_art && (apply_semantic || (do_vibrance && eff_vibrance > 0.0f));

    // Precompute filmic S-curve LUT so contrast enhances midtones without hard shadow/highlight clipping.
    constexpr int kToneLutSize = 1024;
    float tone_lut[kToneLutSize]{};
    if (need_tone_curve) {
        for (int i = 0; i < kToneLutSize; ++i) {
            float tl = static_cast<float>(i) / static_cast<float>(kToneLutSize - 1);
            if (params.shadow_lift > 0.01f) tl += std::pow(1.0f - tl, 2.2f) * params.shadow_lift * 0.30f;
            if (params.highlight_recovery > 0.01f) tl -= std::pow(tl, 2.6f) * params.highlight_recovery * 0.24f;
            tl = std::clamp(tl, 0.0f, 1.0f);
            if (params.contrast > 0.01f) {
                const float s_curve = tl * tl * (3.0f - 2.0f * tl);
                const float c = std::clamp(params.contrast, 0.0f, 1.0f);
                tl = tl + c * (0.72f * (s_curve - tl) + 0.36f * (tl - 0.5f));
            } else if (params.contrast < -0.01f) {
                tl = (tl - 0.5f) * std::max(0.15f, 1.0f + params.contrast * 0.85f) + 0.5f;
            }
            tone_lut[i] = std::clamp(tl, 0.0f, 1.0f) * 255.0f;
        }
    }

    out_image.width = w;
    out_image.height = h;
    out_image.pixels.resize(static_cast<size_t>(total) * 4);

    constexpr float kLutScale = static_cast<float>(kToneLutSize - 1) / 255.0f;
    for (int y = 0; y < h; ++y) {
        if ((y & 127) == 0 && is_cancelled(cancel_flag)) return false;
        const float y_norm = static_cast<float>(y) / static_cast<float>(h);
        const float sky_y_w = apply_semantic ? std::clamp((0.64f - y_norm) / 0.14f, 0.0f, 1.0f) : 0.0f;
        const size_t ro = static_cast<size_t>(y) * static_cast<size_t>(w);
        for (int x = 0; x < w; ++x) {
            const size_t i = ro + static_cast<size_t>(x);
            float r = has_ev ? (r_arr[i] * ev_mult) : r_arr[i];
            float g = has_ev ? (g_arr[i] * ev_mult) : g_arr[i];
            float b = has_ev ? (b_arr[i] * ev_mult) : b_arr[i];
            const float base_l = std::clamp(0.2126f * r + 0.7152f * g + 0.0722f * b, 0.0f, 255.0f);

            float skin_w = 0.0f;
            if (need_skin_cue && base_l > 42.0f) {
                const float cb = 128.0f - 0.168736f * r - 0.331264f * g + 0.5f * b;
                const float cr = 128.0f + 0.5f * r - 0.418688f * g - 0.081312f * b;
                const float cb_w = std::clamp(1.0f - std::fabs(cb - 104.0f) / 26.0f, 0.0f, 1.0f);
                const float cr_w = std::clamp(1.0f - std::fabs(cr - 151.0f) / 22.0f, 0.0f, 1.0f);
                const float skin_l_w = std::clamp((base_l - 42.0f) / 26.0f, 0.0f, 1.0f);
                skin_w = cb_w * cr_w * skin_l_w;
            }

            float dl = 0.0f;
            if (need_pyr) {
                float detail_w = std::clamp(base_l / 16.0f, 0.25f, 1.0f) *
                    std::clamp((255.0f - base_l) / 20.0f, 0.25f, 1.0f);
                if (apply_semantic) {
                    float sky_w = 0.0f;
                    if (sky_y_w > 0.0f && base_l > 108.0f) {
                        const float sky_l_w = std::clamp((base_l - 108.0f) / 36.0f, 0.0f, 1.0f);
                        const float sky_b_w = std::clamp((b - r + 20.0f) / 24.0f, 0.0f, 1.0f) *
                            std::clamp((b - g + 16.0f) / 20.0f, 0.0f, 1.0f);
                        sky_w = sky_y_w * sky_l_w * sky_b_w;
                    }
                    detail_w *= (1.0f - 0.65f * params.semantic_guidance * sky_w);
                    detail_w *= (1.0f - 0.48f * params.semantic_guidance * skin_w);
                }
                dl = detail_base[i] * detail_w;
            }

            float mapped_l = base_l;
            if (need_tone_curve) {
                const float f_idx = std::clamp(base_l * kLutScale, 0.0f, static_cast<float>(kToneLutSize - 1));
                const int idx0 = static_cast<int>(f_idx);
                const int idx1 = std::min(kToneLutSize - 1, idx0 + 1);
                const float frac = f_idx - static_cast<float>(idx0);
                mapped_l = tone_lut[idx0] + (tone_lut[idx1] - tone_lut[idx0]) * frac;
            }
            const float final_l = std::clamp(mapped_l + dl, 0.0f, 255.0f);

            if (do_grayscale) {
                r = final_l;
                g = final_l;
                b = final_l;
            } else {
                // Reconstruct RGB with balanced chroma-ratio scaling so tonal adjustments preserve saturation.
                float chroma_scale = 1.0f;
                if (final_l < base_l) {
                    chroma_scale = std::clamp(final_l / std::max(base_l, 1.0f), 0.15f, 1.0f);
                } else if (final_l > base_l) {
                    const float ratio = (base_l > 2.0f) ? (final_l / base_l) : 1.0f;
                    const float dark_damp = std::clamp((base_l - 4.0f) / 16.0f, 0.0f, 1.0f);
                    chroma_scale = std::min(1.0f + (ratio - 1.0f) * (0.64f * dark_damp), 2.1f);
                }
                r = final_l + (r - base_l) * chroma_scale;
                g = final_l + (g - base_l) * chroma_scale;
                b = final_l + (b - base_l) * chroma_scale;

                if (do_vibrance) {
                    const float max_c = std::max({r, g, b});
                    const float min_c = std::min({r, g, b});
                    const float sat = max_c <= 1.0f ? 0.0f : std::clamp((max_c - min_c) / max_c, 0.0f, 1.0f);
                    const float skin_protect = eff_vibrance > 0.0f ? (1.0f - 0.52f * skin_w) : 1.0f;
                    const float boost = eff_vibrance * skin_protect * (1.0f - sat * 0.72f) * 1.35f;
                    r += (r - final_l) * boost;
                    g += (g - final_l) * boost;
                    b += (b - final_l) * boost;
                }
                gamut_fit_luma(r, g, b, final_l);
            }

            const size_t off = i * 4;
            out_image.pixels[off] = static_cast<uint8_t>(r + 0.5f);
            out_image.pixels[off + 1] = static_cast<uint8_t>(g + 0.5f);
            out_image.pixels[off + 2] = static_cast<uint8_t>(b + 0.5f);
            out_image.pixels[off + 3] = alpha_arr[i];
        }
    }

    return !is_cancelled(cancel_flag);
}

bool process_puredsp(
    const uint8_t* src_rgba,
    int src_w,
    int src_h,
    int src_stride_bytes,
    const DspParams& params,
    const std::string& model_id,
    int max_output_dim,
    RgbaImage& out_image,
    const std::atomic<bool>* cancel_flag,
    const std::function<void(float)>& on_progress,
    int64_t max_output_pixels
) {
    if (on_progress) on_progress(0.08f);
    RgbaImage pre{};
    if (!apply_pre_dsp(src_rgba, src_w, src_h, src_stride_bytes, params, pre, cancel_flag)) return false;
    if (on_progress) on_progress(0.32f);
    RgbaImage post{};
    if (!apply_post_dsp(pre, params, model_id, post, cancel_flag)) return false;
    pre.pixels.clear();
    pre.pixels.shrink_to_fit();
    if (on_progress) on_progress(0.60f);

    int out_w = src_w;
    int out_h = src_h;
    compute_output_size(
        src_w,
        src_h,
        params.upscale_factor,
        max_output_dim,
        out_w,
        out_h,
        max_output_pixels
    );
    if (out_w > src_w || out_h > src_h) {
        const bool is_line_art = model_id.find("anime") != std::string::npos || model_id.find("manga") != std::string::npos;
        const float crisp = (is_line_art ? 0.30f : 0.20f) + params.contour_sharpen * 0.24f;
        resample_lanczos3(post, out_image, out_w, out_h, crisp, cancel_flag);
        post.pixels.clear();
        post.pixels.shrink_to_fit();
    } else {
        out_image = std::move(post);
    }
    if (!is_cancelled(cancel_flag) && on_progress) on_progress(0.98f);
    return !is_cancelled(cancel_flag);
}

} // namespace purescale
