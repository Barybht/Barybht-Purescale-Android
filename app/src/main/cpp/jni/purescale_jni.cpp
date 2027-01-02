#include <jni.h>
#include <android/asset_manager_jni.h>
#include <android/bitmap.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstring>
#include <limits>
#include <mutex>
#include <string>
#include <vector>
#ifdef __ANDROID__
#include <android/log.h>
#define PS_JNI_LOGW(...) __android_log_print(ANDROID_LOG_WARN, "PureScale", __VA_ARGS__)
#else
#define PS_JNI_LOGW(...) do {} while (0)
#endif
#include "puredsp/model_runtime.hpp"
#include "puredsp/ncnn_upscaler.hpp"
#include "puredsp/pure_dsp.hpp"
#include "puredsp/signal_diagnostics.hpp"

namespace {

std::atomic<bool> g_upscale_cancel_flag{false};
std::atomic<bool> g_preview_cancel_flag{false};
std::mutex g_fallback_reason_mutex;
std::string g_last_fallback_reason;

void set_last_fallback_reason(const std::string& reason) {
    std::lock_guard<std::mutex> lock(g_fallback_reason_mutex);
    g_last_fallback_reason = reason;
}

std::string get_last_fallback_reason() {
    std::lock_guard<std::mutex> lock(g_fallback_reason_mutex);
    return g_last_fallback_reason;
}

constexpr int kParamCount = 20;
constexpr int kDiagHeaderCount = 23;
constexpr int kDiagHistCount = 256;
constexpr int kDiagTotalCount = kDiagHeaderCount + kDiagHistCount;
constexpr uint32_t kMaxBitmapDimension = 65536;

struct BitmapLockGuard {
    JNIEnv* env;
    jobject bitmap;
    void* pixels = nullptr;
    bool locked = false;

    BitmapLockGuard(JNIEnv* e, jobject bmp) : env(e), bitmap(bmp) {
        if (env && bitmap &&
            AndroidBitmap_lockPixels(env, bitmap, &pixels) == ANDROID_BITMAP_RESULT_SUCCESS &&
            pixels != nullptr) {
            locked = true;
        }
    }

    ~BitmapLockGuard() {
        if (locked) AndroidBitmap_unlockPixels(env, bitmap);
    }

    BitmapLockGuard(const BitmapLockGuard&) = delete;
    BitmapLockGuard& operator=(const BitmapLockGuard&) = delete;
};

void throw_java_exception(JNIEnv* env, const char* class_name, const char* message) {
    if (!env || env->ExceptionCheck()) return;
    jclass ex_cls = env->FindClass(class_name);
    if (ex_cls && !env->ExceptionCheck()) {
        env->ThrowNew(ex_cls, message);
        env->DeleteLocalRef(ex_cls);
    }
}

bool is_safe_model_id(const std::string& id) {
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

bool is_valid_rgba8888_bitmap(const AndroidBitmapInfo& info) {
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return false;
    if (info.width == 0 || info.height == 0) return false;
    if (info.width > kMaxBitmapDimension || info.height > kMaxBitmapDimension) return false;
    const uint64_t row_bytes = static_cast<uint64_t>(info.width) * 4ULL;
    if (static_cast<uint64_t>(info.stride) < row_bytes) return false;
    return true;
}

std::string jstring_to_std(JNIEnv* env, jstring s, bool& ok) {
    if (!env || env->ExceptionCheck()) {
        ok = false;
        return {};
    }
    if (!s) {
        ok = true;
        return {};
    }
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (!chars || env->ExceptionCheck()) {
        if (chars) env->ReleaseStringUTFChars(s, chars);
        ok = false;
        return {};
    }
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    ok = true;
    return out;
}

void pack_params(const purescale::DspParams& p, jfloat out[kParamCount]) {
    out[0] = p.dehaze_strength;
    out[1] = p.exposure_ev;
    out[2] = p.shadow_lift;
    out[3] = p.highlight_recovery;
    out[4] = p.contrast;
    out[5] = p.micro_texture;
    out[6] = p.structural_clarity;
    out[7] = p.contour_sharpen;
    out[8] = p.denoise_luma;
    out[9] = p.denoise_chroma;
    out[10] = p.jpeg_repair;
    out[11] = p.auto_white_balance;
    out[12] = p.color_strength;
    out[13] = p.temperature;
    out[14] = p.tint;
    out[15] = p.brighten;
    out[16] = p.vibrance;
    out[17] = p.semantic_guidance;
    out[18] = static_cast<jfloat>(p.grayscale_lock);
    out[19] = static_cast<jfloat>(p.upscale_factor);
}

purescale::DspParams unpack_params(const jfloat raw[kParamCount]) {
    auto finite_or = [](jfloat v, float fallback) -> float {
        return std::isfinite(v) ? static_cast<float>(v) : fallback;
    };
    purescale::DspParams p{};
    p.dehaze_strength = finite_or(raw[0], 0.0f);
    p.exposure_ev = finite_or(raw[1], 0.0f);
    p.shadow_lift = finite_or(raw[2], 0.0f);
    p.highlight_recovery = finite_or(raw[3], 0.0f);
    p.contrast = finite_or(raw[4], 0.0f);
    p.micro_texture = finite_or(raw[5], 0.0f);
    p.structural_clarity = finite_or(raw[6], 0.0f);
    p.contour_sharpen = finite_or(raw[7], 0.0f);
    p.denoise_luma = finite_or(raw[8], 0.0f);
    p.denoise_chroma = finite_or(raw[9], 0.0f);
    p.jpeg_repair = finite_or(raw[10], 0.0f);
    p.auto_white_balance = finite_or(raw[11], 0.0f);
    p.color_strength = finite_or(raw[12], 0.0f);
    p.temperature = finite_or(raw[13], 0.0f);
    p.tint = finite_or(raw[14], 0.0f);
    p.brighten = finite_or(raw[15], 0.0f);
    p.vibrance = finite_or(raw[16], 0.0f);
    p.semantic_guidance = finite_or(raw[17], 0.65f);
    p.grayscale_lock = static_cast<int>(finite_or(raw[18], 0.0f));
    p.upscale_factor = std::clamp(static_cast<int>(finite_or(raw[19], 2.0f)), 1, 4);
    return p;
}

bool read_params_array(JNIEnv* env, jfloatArray params_array, jfloat out[kParamCount]) {
    if (!env || env->ExceptionCheck()) return false;
    if (!params_array) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Parameters array must not be null");
        return false;
    }
    const jsize len = env->GetArrayLength(params_array);
    if (env->ExceptionCheck() || len != kParamCount) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Parameters array length mismatch");
        return false;
    }
    env->GetFloatArrayRegion(params_array, 0, kParamCount, out);
    return !env->ExceptionCheck();
}

jfloatArray to_jfloat_array(JNIEnv* env, const jfloat* data, jsize count) {
    if (!env || !data || count < 0 || env->ExceptionCheck()) return nullptr;
    jfloatArray out = env->NewFloatArray(count);
    if (!out || env->ExceptionCheck()) return nullptr;
    env->SetFloatArrayRegion(out, 0, count, data);
    if (env->ExceptionCheck()) {
        env->DeleteLocalRef(out);
        return nullptr;
    }
    return out;
}

bool copy_rgba_to_bitmap(
    JNIEnv* env,
    jobject dst_bitmap,
    const AndroidBitmapInfo& dst_info,
    const purescale::RgbaImage& out
) {
    if (out.width <= 0 || out.height <= 0) return false;
    const size_t out_w = static_cast<size_t>(out.width);
    const size_t out_h = static_cast<size_t>(out.height);
    if (out_w > (std::numeric_limits<size_t>::max() / 4) / out_h) return false;
    const size_t required_bytes = out_w * out_h * 4;
    if (out.pixels.size() < required_bytes) return false;

    BitmapLockGuard dst_guard(env, dst_bitmap);
    if (!dst_guard.locked) return false;

    const size_t copy_w = std::min(out_w, static_cast<size_t>(dst_info.width));
    const size_t copy_h = std::min(out_h, static_cast<size_t>(dst_info.height));
    const size_t copy_row_bytes = copy_w * 4;
    if (copy_row_bytes > static_cast<size_t>(dst_info.stride)) return false;

    auto* dst_bytes = static_cast<uint8_t*>(dst_guard.pixels);
    for (size_t y = 0; y < copy_h; ++y) {
        std::memcpy(
            dst_bytes + y * static_cast<size_t>(dst_info.stride),
            out.pixels.data() + y * out_w * 4,
            copy_row_bytes
        );
    }
    return true;
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_example_dsp_NativeEngine_nativeCancel(JNIEnv*, jobject) {
    g_upscale_cancel_flag.store(true, std::memory_order_relaxed);
    g_preview_cancel_flag.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_dsp_NativeEngine_nativeCancelPreview(JNIEnv*, jobject) {
    g_preview_cancel_flag.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_dsp_NativeEngine_nativeReleaseCaches(JNIEnv*, jobject) {
    purescale::clear_ncnn_cache();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_dsp_NativeEngine_nativeIsNcnnLinked(JNIEnv*, jobject) {
    return purescale::is_ncnn_linked() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_dsp_NativeEngine_nativeHasModel(
    JNIEnv* env,
    jobject,
    jstring model_id,
    jstring models_dir,
    jobject asset_manager
) {
    bool mid_ok = false;
    bool dir_ok = false;
    const std::string mid = jstring_to_std(env, model_id, mid_ok);
    const std::string mdir = jstring_to_std(env, models_dir, dir_ok);
    if (!mid_ok || !dir_ok) return JNI_FALSE;
    if (!is_safe_model_id(mid)) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid model identifier");
        return JNI_FALSE;
    }
    AAssetManager* mgr = asset_manager ? AAssetManager_fromJava(env, asset_manager) : nullptr;
    const bool present = purescale::has_model_available(mid, mdir, mgr);
    return present ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_dsp_NativeEngine_nativeEngineSummary(JNIEnv* env, jobject) {
    if (!env || env->ExceptionCheck()) return nullptr;
#if defined(__aarch64__)
    const char* arch = "arm64-v8a";
#elif defined(__x86_64__)
    const char* arch = "x86_64";
#elif defined(__arm__)
    const char* arch = "armeabi-v7a";
#else
    const char* arch = "native";
#endif
    std::string label;
    if (purescale::is_ncnn_linked()) {
        const int gpus = purescale::get_ncnn_gpu_count_if_initialized();
        const char* prefix = (gpus < 0)
            ? "C++17 + ncnn · "
            : (gpus > 0 ? "C++17 + ncnn Vulkan/CPU · " : "C++17 + ncnn CPU · ");
        label = std::string(prefix) + arch;
    } else {
        label = std::string("C++17 PureDSP · ") + arch;
    }
    jstring out = env->NewStringUTF(label.c_str());
    if (!out || env->ExceptionCheck()) return nullptr;
    return out;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_example_dsp_NativeEngine_nativeGetModelPreset(
    JNIEnv* env,
    jobject,
    jstring model_id,
    jint scale,
    jboolean grayscale_lock
) {
    bool mid_ok = false;
    const std::string mid = jstring_to_std(env, model_id, mid_ok);
    if (!mid_ok) return nullptr;
    if (!is_safe_model_id(mid)) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid model identifier");
        return nullptr;
    }
    const int safe_scale = std::clamp(static_cast<int>(scale), 1, 4);
    const purescale::DspParams p = purescale::params_for_model(
        mid,
        safe_scale,
        grayscale_lock == JNI_TRUE
    );
    jfloat out[kParamCount]{};
    pack_params(p, out);
    return to_jfloat_array(env, out, kParamCount);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_example_dsp_NativeEngine_nativeToggleToolParams(
    JNIEnv* env,
    jobject,
    jfloatArray params_array,
    jint tool_id,
    jboolean enable
) {
    jfloat raw[kParamCount]{};
    if (!read_params_array(env, params_array, raw)) return nullptr;
    if (tool_id < static_cast<jint>(purescale::EditorToolId::Denoise) ||
        tool_id > static_cast<jint>(purescale::EditorToolId::Detail)) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid editor tool id");
        return nullptr;
    }
    const purescale::DspParams updated = purescale::toggle_tool_params(
        unpack_params(raw),
        static_cast<purescale::EditorToolId>(tool_id),
        enable == JNI_TRUE
    );
    jfloat out[kParamCount]{};
    pack_params(updated, out);
    return to_jfloat_array(env, out, kParamCount);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_example_dsp_NativeEngine_nativeScanInstalledModels(
    JNIEnv* env,
    jobject,
    jstring models_dir
) {
    bool dir_ok = false;
    const std::string mdir = jstring_to_std(env, models_dir, dir_ok);
    if (!dir_ok) return nullptr;
    if (mdir.empty()) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Models directory must not be empty");
        return nullptr;
    }

    const auto found = purescale::scan_installed_weights(mdir);
    std::vector<std::string> safe_ids;
    safe_ids.reserve(found.size());
    for (const auto& entry : found) {
        if (is_safe_model_id(entry.id)) {
            safe_ids.push_back(entry.id);
        }
    }

    jclass str_cls = env->FindClass("java/lang/String");
    if (!str_cls || env->ExceptionCheck()) {
        if (str_cls) env->DeleteLocalRef(str_cls);
        return nullptr;
    }

    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(safe_ids.size()), str_cls, nullptr);
    env->DeleteLocalRef(str_cls);
    if (!arr || env->ExceptionCheck()) {
        if (arr) env->DeleteLocalRef(arr);
        return nullptr;
    }

    for (size_t i = 0; i < safe_ids.size(); ++i) {
        jstring id = env->NewStringUTF(safe_ids[i].c_str());
        if (!id || env->ExceptionCheck()) {
            if (id) env->DeleteLocalRef(id);
            env->DeleteLocalRef(arr);
            return nullptr;
        }
        env->SetObjectArrayElement(arr, static_cast<jsize>(i), id);
        env->DeleteLocalRef(id);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(arr);
            return nullptr;
        }
    }
    return arr;
}

// Returns float[6]:
// { cpuMedianMs, gpuMedianMs (-1 if unavailable), fasterCode (0=CPU only, 1=CPU, 2=GPU, 3=GPU test failed),
//   gpuMeanAbsDiff (-1 if unavailable), gpuVerified (0/1), runsUsedNcnn (0/1) }
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_example_dsp_NativeEngine_nativeRunBackendBenchmark(
    JNIEnv* env,
    jobject,
    jstring models_dir,
    jobject asset_manager
) {
    bool dir_ok = false;
    const std::string mdir = jstring_to_std(env, models_dir, dir_ok);
    if (!dir_ok) return nullptr;
    AAssetManager* mgr = asset_manager ? AAssetManager_fromJava(env, asset_manager) : nullptr;
    jfloat out[6] = { -1.0f, -1.0f, 0.0f, -1.0f, 0.0f, 0.0f };

    if (purescale::is_ncnn_linked() && purescale::has_model_available("compact_c3", mdir, mgr)) {
        const auto bm = purescale::run_ncnn_benchmark("compact_c3", mdir, mgr);
        if (bm.used_ncnn) {
            out[0] = bm.cpu_median_ms;
            out[1] = bm.gpu_median_ms;
            out[2] = static_cast<jfloat>(bm.faster_code);
            out[3] = bm.gpu_mean_abs_diff;
            out[4] = bm.gpu_verified ? 1.0f : 0.0f;
            out[5] = 1.0f;
            return to_jfloat_array(env, out, 6);
        }
    }

    constexpr int kDim = 192;
    purescale::RgbaImage synth{};
    synth.width = kDim;
    synth.height = kDim;
    synth.pixels.resize(static_cast<size_t>(kDim) * kDim * 4, 255);
    for (int y = 0; y < kDim; ++y) {
        for (int x = 0; x < kDim; ++x) {
            const size_t o = (static_cast<size_t>(y) * kDim + x) * 4;
            synth.pixels[o] = static_cast<uint8_t>((x * 255) / kDim);
            synth.pixels[o + 1] = static_cast<uint8_t>((y * 255) / kDim);
            synth.pixels[o + 2] = static_cast<uint8_t>(((x ^ y) * 255) / kDim);
            synth.pixels[o + 3] = 255;
        }
    }
    purescale::DspParams p = purescale::params_for_model("compact_c3", 2, false);
    purescale::RgbaImage dst{};
    const auto tc0 = std::chrono::steady_clock::now();
    purescale::process_puredsp(synth.pixels.data(), kDim, kDim, kDim * 4, p, "compact_c3", 512, dst, nullptr);
    const auto tc1 = std::chrono::steady_clock::now();
    out[0] = static_cast<jfloat>(std::max(1.0, std::chrono::duration<double, std::milli>(tc1 - tc0).count()));
    out[2] = 0.0f;
    return to_jfloat_array(env, out, 6);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_dsp_NativeEngine_nativeGetLastBenchmarkDetail(JNIEnv* env, jobject) {
    if (!env || env->ExceptionCheck()) return nullptr;
    const std::string detail = purescale::get_last_vk_benchmark_detail();
    if (detail.empty()) return nullptr;
    jstring out = env->NewStringUTF(detail.c_str());
    if (!out || env->ExceptionCheck()) return nullptr;
    return out;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_dsp_NativeEngine_nativeProcessBitmap(
    JNIEnv* env,
    jobject,
    jobject src_bitmap,
    jobject dst_bitmap,
    jfloatArray params_array,
    jstring model_id,
    jint max_output_dim,
    jlong max_output_pixels
) {
    g_preview_cancel_flag.store(false, std::memory_order_relaxed);
    if (!src_bitmap || !dst_bitmap || !params_array) return JNI_FALSE;

    AndroidBitmapInfo src_info{}, dst_info{};
    if (AndroidBitmap_getInfo(env, src_bitmap, &src_info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (AndroidBitmap_getInfo(env, dst_bitmap, &dst_info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (!is_valid_rgba8888_bitmap(src_info) || !is_valid_rgba8888_bitmap(dst_info)) {
        return JNI_FALSE;
    }

    jfloat raw[kParamCount]{};
    if (!read_params_array(env, params_array, raw)) return JNI_FALSE;
    const purescale::DspParams p = unpack_params(raw);

    bool mid_ok = false;
    const std::string mid = jstring_to_std(env, model_id, mid_ok);
    if (!mid_ok) return JNI_FALSE;
    if (!is_safe_model_id(mid)) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid model identifier");
        return JNI_FALSE;
    }

    const int effective_max_dim = (max_output_dim <= 0) ? 0 : static_cast<int>(max_output_dim);
    const int64_t effective_max_pixels = (max_output_pixels <= 0) ? 0 : static_cast<int64_t>(max_output_pixels);
    purescale::RgbaImage out{};
    {
        BitmapLockGuard src_guard(env, src_bitmap);
        if (!src_guard.locked) return JNI_FALSE;
        const bool ok = purescale::process_puredsp(
            static_cast<const uint8_t*>(src_guard.pixels),
            static_cast<int>(src_info.width),
            static_cast<int>(src_info.height),
            static_cast<int>(src_info.stride),
            p,
            mid,
            effective_max_dim,
            out,
            &g_preview_cancel_flag,
            nullptr,
            effective_max_pixels
        );
        if (!ok) return JNI_FALSE;
    }

    return copy_rgba_to_bitmap(env, dst_bitmap, dst_info, out) ? JNI_TRUE : JNI_FALSE;
}

// Returns:
// 0 = failed/cancelled
// 1 = PureDSP C++
// 2 = Hybrid · CPU
// 3 = Hybrid · Vulkan
// 4 = Neural AI · CPU
// 5 = Neural AI · Vulkan
extern "C" JNIEXPORT jint JNICALL
Java_com_example_dsp_NativeEngine_nativeUpscaleWithModel(
    JNIEnv* env,
    jobject,
    jobject src_bitmap,
    jobject dst_bitmap,
    jfloatArray params_array,
    jstring model_id,
    jstring models_dir,
    jobject asset_manager,
    jint pre_padding,
    jint tile_alignment,
    jint net_scale_hint,
    jint backend_mode,
    jint upscale_mode,
    jint max_output_dim,
    jlong max_output_pixels,
    jobject progress_listener
) {
    g_upscale_cancel_flag.store(false, std::memory_order_relaxed);
    set_last_fallback_reason("");
    if (!src_bitmap || !dst_bitmap || !params_array) return 0;

    AndroidBitmapInfo src_info{}, dst_info{};
    if (AndroidBitmap_getInfo(env, src_bitmap, &src_info) != ANDROID_BITMAP_RESULT_SUCCESS) return 0;
    if (AndroidBitmap_getInfo(env, dst_bitmap, &dst_info) != ANDROID_BITMAP_RESULT_SUCCESS) return 0;
    if (!is_valid_rgba8888_bitmap(src_info) || !is_valid_rgba8888_bitmap(dst_info)) {
        return 0;
    }

    if (backend_mode < static_cast<jint>(purescale::BackendMode::Gpu) ||
        backend_mode > static_cast<jint>(purescale::BackendMode::Cpu)) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid backend mode");
        return 0;
    }
    if (upscale_mode < static_cast<jint>(purescale::UpscaleMode::PureDsp) ||
        upscale_mode > static_cast<jint>(purescale::UpscaleMode::Hybrid)) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid upscale mode");
        return 0;
    }

    jfloat raw[kParamCount]{};
    if (!read_params_array(env, params_array, raw)) return 0;
    const purescale::DspParams p = unpack_params(raw);

    bool mid_ok = false;
    bool dir_ok = false;
    const std::string mid = jstring_to_std(env, model_id, mid_ok);
    const std::string mdir = jstring_to_std(env, models_dir, dir_ok);
    if (!mid_ok || !dir_ok) return 0;
    if (!is_safe_model_id(mid)) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid model identifier");
        return 0;
    }

    AAssetManager* mgr = asset_manager ? AAssetManager_fromJava(env, asset_manager) : nullptr;
    const auto mode = static_cast<purescale::UpscaleMode>(upscale_mode);
    const int effective_max_dim = (max_output_dim <= 0) ? 0 : static_cast<int>(max_output_dim);
    const int64_t effective_max_pixels = (max_output_pixels <= 0) ? 0 : static_cast<int64_t>(max_output_pixels);

    jmethodID on_progress_mid = nullptr;
    if (progress_listener) {
        jclass cls = env->GetObjectClass(progress_listener);
        if (!cls || env->ExceptionCheck()) {
            if (cls) env->DeleteLocalRef(cls);
            return 0;
        }
        on_progress_mid = env->GetMethodID(cls, "onProgress", "(F)V");
        env->DeleteLocalRef(cls);
        if (!on_progress_mid || env->ExceptionCheck()) return 0;
    }

    bool listener_failed = false;
    auto emit_progress = [&](float frac) {
        if (listener_failed || !progress_listener || !on_progress_mid) return;
        if (env->ExceptionCheck()) {
            listener_failed = true;
            g_upscale_cancel_flag.store(true, std::memory_order_relaxed);
            return;
        }
        env->CallVoidMethod(progress_listener, on_progress_mid, static_cast<jfloat>(frac));
        if (env->ExceptionCheck()) {
            listener_failed = true;
            g_upscale_cancel_flag.store(true, std::memory_order_relaxed);
        }
    };

    const bool wants_neural = (mode == purescale::UpscaleMode::NeuralAi || mode == purescale::UpscaleMode::Hybrid);
    const bool has_model = purescale::is_ncnn_linked() && purescale::has_model_available(mid, mdir, mgr);
    const bool use_neural = wants_neural && has_model;

    purescale::RgbaImage out{};
    int backend_code = 1;

    if (use_neural) {
        purescale::RgbaImage model_input{};
        {
            BitmapLockGuard src_guard(env, src_bitmap);
            if (!src_guard.locked) return 0;
            const auto* src_bytes = static_cast<const uint8_t*>(src_guard.pixels);
            const int sw = static_cast<int>(src_info.width);
            const int sh = static_cast<int>(src_info.height);
            const int stride = static_cast<int>(src_info.stride);

            if (mode == purescale::UpscaleMode::Hybrid) {
                const bool pre_ok = purescale::apply_pre_dsp(
                    src_bytes, sw, sh, stride, p, model_input, &g_upscale_cancel_flag
                );
                if (!pre_ok) return 0;
            } else {
                const size_t row_bytes = static_cast<size_t>(sw) * 4;
                model_input.width = sw;
                model_input.height = sh;
                model_input.pixels.resize(row_bytes * static_cast<size_t>(sh));
                for (int y = 0; y < sh; ++y) {
                    std::memcpy(
                        model_input.pixels.data() + static_cast<size_t>(y) * row_bytes,
                        src_bytes + static_cast<size_t>(y) * static_cast<size_t>(stride),
                        row_bytes
                    );
                }
            }
        }
        emit_progress(mode == purescale::UpscaleMode::Hybrid ? 0.08f : 0.02f);
        if (listener_failed) return 0;

        purescale::NcnnUpscaleConfig cfg{};
        cfg.model_id = mid;
        cfg.models_dir = mdir;
        cfg.target_scale = p.upscale_factor;
        cfg.pre_padding = std::clamp(static_cast<int>(pre_padding), 0, 256);
        cfg.tile_alignment = std::clamp(static_cast<int>(tile_alignment), 1, 64);
        cfg.net_scale_hint = std::clamp(static_cast<int>(net_scale_hint), 0, 8);
        cfg.max_output_dim = effective_max_dim;
        cfg.max_output_pixels = effective_max_pixels;
        cfg.backend = static_cast<purescale::BackendMode>(backend_mode);

        const float base_p = (mode == purescale::UpscaleMode::Hybrid) ? 0.08f : 0.02f;
        const float span_p = (mode == purescale::UpscaleMode::Hybrid) ? 0.80f : 0.96f;
        purescale::NcnnUpscaleResult nr = purescale::run_ncnn_upscale(
            model_input,
            cfg,
            mgr,
            &g_upscale_cancel_flag,
            [&](float tile_frac) { emit_progress(base_p + tile_frac * span_p); }
        );
        model_input.pixels.clear();
        model_input.pixels.shrink_to_fit();
        if (listener_failed || g_upscale_cancel_flag.load(std::memory_order_relaxed)) return 0;

        if (nr.success) {
            if (mode == purescale::UpscaleMode::Hybrid) {
                backend_code = nr.used_vulkan ? 3 : 2;
                const bool post_ok = purescale::apply_post_dsp(nr.image, p, mid, out, &g_upscale_cancel_flag);
                nr.image.pixels.clear();
                nr.image.pixels.shrink_to_fit();
                if (!post_ok) return 0;
            } else {
                backend_code = nr.used_vulkan ? 5 : 4;
                out = std::move(nr.image);
            }
            if (listener_failed || g_upscale_cancel_flag.load(std::memory_order_relaxed)) return 0;
            emit_progress(1.0f);
            if (listener_failed) return 0;
        } else {
            // Never silently substitute Pure DSP when the user requested Neural AI or Hybrid inference.
            const std::string reason = nr.error.empty() ? "Neural inference failed" : nr.error;
            set_last_fallback_reason(reason);
            PS_JNI_LOGW("Neural inference failed model=%s mode=%d: %s",
                        mid.c_str(), static_cast<int>(mode), reason.c_str());
            return 0;
        }
    } else if (wants_neural) {
        const std::string reason = !purescale::is_ncnn_linked()
            ? "Neural runtime unavailable"
            : ("Model weights missing or invalid for " + mid);
        set_last_fallback_reason(reason);
        PS_JNI_LOGW("Neural model unavailable model=%s mode=%d: %s",
                    mid.c_str(), static_cast<int>(mode), reason.c_str());
        return 0;
    } else {
        BitmapLockGuard src_guard(env, src_bitmap);
        if (!src_guard.locked) return 0;
        const bool ok = purescale::process_puredsp(
            static_cast<const uint8_t*>(src_guard.pixels),
            static_cast<int>(src_info.width),
            static_cast<int>(src_info.height),
            static_cast<int>(src_info.stride),
            p,
            mid,
            effective_max_dim,
            out,
            &g_upscale_cancel_flag,
            [&](float stage_frac) { emit_progress(stage_frac); },
            effective_max_pixels
        );
        if (!ok || listener_failed) return 0;
        backend_code = 1;
        emit_progress(1.0f);
        if (listener_failed) return 0;
    }

    if (g_upscale_cancel_flag.load(std::memory_order_relaxed)) return 0;
    return copy_rgba_to_bitmap(env, dst_bitmap, dst_info, out) ? backend_code : 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_dsp_NativeEngine_nativeGetLastFallbackReason(
    JNIEnv* env,
    jobject
) {
    if (!env || env->ExceptionCheck()) return nullptr;
    const std::string reason = get_last_fallback_reason();
    jstring out = env->NewStringUTF(reason.c_str());
    if (!out || env->ExceptionCheck()) return nullptr;
    return out;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_example_dsp_NativeEngine_nativeAnalyzeBitmap(
    JNIEnv* env,
    jobject,
    jobject src_bitmap
) {
    if (!src_bitmap) return nullptr;
    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, src_bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return nullptr;
    if (!is_valid_rgba8888_bitmap(info)) return nullptr;

    purescale::DiagnosticsResult d{};
    {
        BitmapLockGuard guard(env, src_bitmap);
        if (!guard.locked) return nullptr;
        d = purescale::analyze_signal(
            static_cast<const uint8_t*>(guard.pixels),
            static_cast<int>(info.width),
            static_cast<int>(info.height),
            static_cast<int>(info.stride)
        );
    }

    jfloat packed[kDiagTotalCount]{};
    packed[0] = static_cast<jfloat>(d.width);
    packed[1] = static_cast<jfloat>(d.height);
    packed[2] = d.wavelet_noise_sigma;
    packed[3] = d.laplacian_blur_index;
    packed[4] = d.shannon_entropy_bits;
    packed[5] = d.shadow_crush_percent;
    packed[6] = d.highlight_clip_percent;
    packed[7] = d.veiling_index;
    packed[8] = static_cast<jfloat>(d.illuminant_kelvin);
    packed[9] = d.illuminant_r;
    packed[10] = d.illuminant_g;
    packed[11] = d.illuminant_b;
    packed[12] = d.mean_luma;
    packed[13] = d.is_grayscale ? 1.0f : 0.0f;
    packed[14] = d.pyramid.l0_noise;
    packed[15] = d.pyramid.l1_micro_texture;
    packed[16] = d.pyramid.l2_structure;
    packed[17] = d.pyramid.g3_base;
    packed[18] = d.semantic.sky_percent;
    packed[19] = d.semantic.foliage_percent;
    packed[20] = d.semantic.skin_percent;
    packed[21] = d.semantic.shadow_percent;
    packed[22] = d.semantic.edge_percent;
    std::memcpy(packed + 23, d.histogram_r, sizeof(float) * 64);
    std::memcpy(packed + 87, d.histogram_g, sizeof(float) * 64);
    std::memcpy(packed + 151, d.histogram_b, sizeof(float) * 64);
    std::memcpy(packed + 215, d.histogram_l, sizeof(float) * 64);

    return to_jfloat_array(env, packed, kDiagTotalCount);
}
