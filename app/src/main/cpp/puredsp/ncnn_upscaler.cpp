#include "ncnn_upscaler.hpp"
#include "pure_dsp.hpp"
#include "tile_runner.hpp"
#include <algorithm>
#include <cctype>
#include <chrono>
#include <cmath>
#include <filesystem>
#include <limits>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <vector>

#ifdef PURESCALE_ENABLE_NCNN
#include <ncnn/cpu.h>
#include <ncnn/gpu.h>
#include <ncnn/mat.h>
#include <ncnn/net.h>
#include <ncnn/platform.h>
#ifdef __ANDROID__
#include <android/log.h>
#include <cstdio>
#include <sys/system_properties.h>
#include <unistd.h>
#define PS_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "PureScale", __VA_ARGS__)
#define PS_LOGW(...) __android_log_print(ANDROID_LOG_WARN, "PureScale", __VA_ARGS__)
#else
#define PS_LOGI(...) do {} while (0)
#define PS_LOGW(...) do {} while (0)
#endif
#endif

namespace purescale {

namespace {

inline bool is_cancelled(const std::atomic<bool>* flag) {
    return flag != nullptr && flag->load(std::memory_order_relaxed);
}

inline int align_up(int value, int alignment) {
    if (alignment <= 1) return value;
    const int rem = value % alignment;
    return rem == 0 ? value : value + (alignment - rem);
}

#ifdef PURESCALE_ENABLE_NCNN
enum class GpuVendor {
    Unknown,
    Adreno,
    Mali,
    Xclipse,
    PowerVr,
    Other
};

enum class SocTier {
    Entry,
    Mid,
    High
};

struct VkProfile {
    bool fp16_storage = false;
    bool fp16_arithmetic = false;
    bool allow_winograd = false;
    bool allow_packing = false;
    bool lightmode = false;
    bool allow_local_memory = false;
    const char* name = "safe_fp32_unpacked";
};

inline bool same_vk_profile(const VkProfile& a, const VkProfile& b) {
    return a.fp16_storage == b.fp16_storage &&
           a.fp16_arithmetic == b.fp16_arithmetic &&
           a.allow_winograd == b.allow_winograd &&
           a.allow_packing == b.allow_packing &&
           a.lightmode == b.lightmode &&
           a.allow_local_memory == b.allow_local_memory;
}

std::mutex g_net_mutex;
std::atomic<bool> g_gpu_initialized{false};
bool g_vk_instance_created = false;
int g_gpu_count = 0;
int g_hw_gpu_index = -1;
bool g_hw_gpu_avoid_fp16 = false;
bool g_hw_gpu_support_fp16_uniform = true;
bool g_hw_gpu_support_fp16_arithmetic = false;
bool g_hw_gpu_prefer_no_lightmode = false;
bool g_hw_gpu_force_safe_vulkan = false;
bool g_hw_gpu_disable_local_memory = false;
// Learned per-GPU validation overrides survive recover_gpu_instance_locked() so bad rungs are not retried.
bool g_learned_avoid_fp16 = false;
bool g_learned_avoid_fp16_arith = false;
bool g_learned_avoid_packing = false;
std::string g_learned_gpu_name;
std::unordered_map<std::string, VkProfile> g_verified_vk_profiles;
bool g_has_verified_default_vk_profile = false;
VkProfile g_verified_default_vk_profile{};
std::string g_last_vk_benchmark_detail;
GpuVendor g_hw_gpu_vendor = GpuVendor::Unknown;
SocTier g_hw_gpu_tier = SocTier::Mid;
std::string g_hw_gpu_name;
int g_applied_powersave = -1;
bool g_omp_initialized = false;

std::string format_vk_benchmark_detail(
    const std::string& gpu_name,
    const char* profile_name,
    float diff,
    bool verified,
    const std::string& note = {}
) {
    if (gpu_name.empty()) return {};
    char buf[320];
    if (verified) {
        if (diff >= 0.0f && !note.empty()) {
            std::snprintf(buf, sizeof(buf), "%s · %s · diff %.1f (%s)",
                          gpu_name.c_str(), profile_name ? profile_name : "vk", diff, note.c_str());
        } else if (diff >= 0.0f) {
            std::snprintf(buf, sizeof(buf), "%s · %s · diff %.1f",
                          gpu_name.c_str(), profile_name ? profile_name : "vk", diff);
        } else if (!note.empty()) {
            std::snprintf(buf, sizeof(buf), "%s · %s (%s)",
                          gpu_name.c_str(), profile_name ? profile_name : "vk", note.c_str());
        } else {
            std::snprintf(buf, sizeof(buf), "%s · %s",
                          gpu_name.c_str(), profile_name ? profile_name : "vk");
        }
    } else if (diff >= 0.0f) {
        std::snprintf(buf, sizeof(buf), "%s · failed (%s · diff %.1f)",
                      gpu_name.c_str(), profile_name ? profile_name : "vk", diff);
    } else {
        std::snprintf(buf, sizeof(buf), "%s · failed", gpu_name.c_str());
    }
    return std::string(buf);
}

std::vector<VkProfile> build_vk_profile_ladder(bool default_winograd, bool allow_fp16_arith) {
    std::vector<VkProfile> ladder;
    const bool avoid_fp16 = g_hw_gpu_avoid_fp16 || g_learned_avoid_fp16;
    const bool use_fp16_arith = allow_fp16_arith && g_hw_gpu_support_fp16_arithmetic &&
        !avoid_fp16 && !g_learned_avoid_fp16_arith;
    const bool avoid_pack = g_hw_gpu_force_safe_vulkan || g_learned_avoid_packing;
    const bool allow_lmem = !g_hw_gpu_disable_local_memory && !g_hw_gpu_force_safe_vulkan;

    if (g_hw_gpu_force_safe_vulkan) {
        ladder.push_back(VkProfile{false, false, false, false, false, false, "safe_fp32_unpacked"});
        return ladder;
    }

    // Prefer direct vec4 conv (wino=false) ahead of Winograd on mobile Vulkan: avoids large scratch
    // transforms and multi-pass overhead; benchmark also compares wino=true and lmem=false.
    if (g_hw_gpu_prefer_no_lightmode) {
        // Mali-G720: skip lightmode/blob recycling first while keeping FP16 and vec4 packing for speed.
        if (use_fp16_arith && !avoid_pack) {
            ladder.push_back(VkProfile{true, true, false, true, false, false, "fp16a_pack_nolm"});
            if (default_winograd) {
                ladder.push_back(VkProfile{true, true, true, true, false, false, "fp16a_pack_wino_nolm"});
            }
        }
        if (!avoid_fp16 && !avoid_pack) {
            ladder.push_back(VkProfile{true, false, false, true, false, false, "fp16_pack_nolm"});
            if (default_winograd) {
                ladder.push_back(VkProfile{true, false, true, true, false, false, "fp16_pack_wino_nolm"});
            }
        }
        if (!avoid_pack) {
            ladder.push_back(VkProfile{false, false, false, true, false, false, "fp32_pack_nolm"});
        }
        ladder.push_back(VkProfile{false, false, false, false, false, false, "safe_fp32_unpacked"});
        return ladder;
    }

    if (use_fp16_arith && !avoid_pack) {
        ladder.push_back(VkProfile{true, true, false, true, true, allow_lmem, "fp16a_pack_lm"});
        if (default_winograd) {
            ladder.push_back(VkProfile{true, true, true, true, true, allow_lmem, "fp16a_pack_wino_lm"});
        }
        if (allow_lmem) {
            ladder.push_back(VkProfile{true, true, false, true, true, false, "fp16a_pack_nolmem"});
            if (default_winograd) {
                ladder.push_back(VkProfile{true, true, true, true, true, false, "fp16a_pack_wino_nolmem"});
            }
        }
    }
    if (!avoid_fp16 && !avoid_pack) {
        ladder.push_back(VkProfile{true, false, false, true, true, allow_lmem, "fp16_pack_lm"});
        if (default_winograd) {
            ladder.push_back(VkProfile{true, false, true, true, true, allow_lmem, "fp16_pack_wino_lm"});
        }
        if (allow_lmem) {
            ladder.push_back(VkProfile{true, false, false, true, true, false, "fp16_pack_nolmem"});
            if (default_winograd) {
                ladder.push_back(VkProfile{true, false, true, true, true, false, "fp16_pack_wino_nolmem"});
            }
        }
        ladder.push_back(VkProfile{true, false, false, true, false, false, "fp16_pack_nolm"});
    }
    if (!avoid_pack) {
        ladder.push_back(VkProfile{false, false, false, true, true, false, "fp32_pack_lm"});
        ladder.push_back(VkProfile{false, false, false, true, false, false, "fp32_pack_nolm"});
    }
    ladder.push_back(VkProfile{false, false, false, false, false, false, "safe_fp32_unpacked"});
    return ladder;
}

struct CachedNetState {
    std::unique_ptr<ncnn::Net> net;
    std::string model_id;
    std::string models_dir;
    bool use_vulkan = false;
    bool allow_fp16_storage = false;
    bool allow_fp16_arithmetic = false;
    bool allow_winograd = true;
    bool allow_packing = true;
    bool lightmode = true;
    bool allow_local_memory = true;
};
CachedNetState g_cached_net;

void clear_cached_net_locked() {
    g_cached_net.net.reset();
    g_cached_net.model_id.clear();
    g_cached_net.models_dir.clear();
    g_cached_net.use_vulkan = false;
    g_cached_net.allow_fp16_storage = false;
    g_cached_net.allow_fp16_arithmetic = false;
    g_cached_net.allow_winograd = true;
    g_cached_net.allow_packing = true;
    g_cached_net.lightmode = true;
    g_cached_net.allow_local_memory = true;
}

bool is_heavy_rrdb_model(const std::string& model_id) {
    return model_id == "x4plus" ||
           model_id == "nomos8k_sc" ||
           model_id == "lsdir_plus_c" ||
           model_id == "remacri" ||
           model_id == "ultrasharp" ||
           model_id == "hfa2k" ||
           model_id == "animesharp" ||
           model_id == "mangajanai" ||
           model_id == "mangajanai_4x" ||
           model_id == "x4plus_anime";
}

#ifdef __ANDROID__
std::string read_android_prop_lower(const char* name) {
    char value[PROP_VALUE_MAX]{};
    const int len = __system_property_get(name, value);
    if (len <= 0) return {};
    std::string out(value, static_cast<size_t>(len));
    for (char& ch : out) {
        ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    }
    return out;
}

bool contains_any(const std::string& haystack, std::initializer_list<const char*> needles) {
    for (const char* needle : needles) {
        if (haystack.find(needle) != std::string::npos) return true;
    }
    return false;
}

bool has_accessible_drm_render_node() {
    for (int minor = 128; minor < 132; ++minor) {
        char path[32];
        std::snprintf(path, sizeof(path), "/dev/dri/renderD%d", minor);
        if (access(path, R_OK | W_OK) == 0) {
            return true;
        }
    }
    return false;
}

bool has_mobile_gpu_device_node() {
    constexpr const char* kNodes[] = {
        "/dev/kgsl-3d0",
        "/dev/mali0",
        "/dev/mali",
        "/dev/sgpu",
        "/dev/pvrsrvkm",
        "/dev/nvhost-ctrl-gpu",
        "/dev/galcore"
    };
    for (const char* node : kNodes) {
        if (access(node, F_OK) == 0) {
            return true;
        }
    }
    return false;
}

bool should_probe_vulkan_gpu() {
    const std::string vulkan_hw = read_android_prop_lower("ro.hardware.vulkan");
    if (contains_any(vulkan_hw, {"pastel", "swiftshader", "lavapipe", "llvmpipe"})) {
        return false;
    }

    const std::string egl_hw = read_android_prop_lower("ro.hardware.egl");
    if (contains_any(vulkan_hw, {"virtio", "virgl", "goldfish", "ranchu"}) ||
        contains_any(egl_hw, {"swiftshader", "mesa"})) {
        return has_accessible_drm_render_node();
    }

    const std::string qemu = read_android_prop_lower("ro.kernel.qemu");
    const std::string boot_qemu = read_android_prop_lower("ro.boot.qemu");
    const std::string hw = read_android_prop_lower("ro.hardware");
    const std::string characteristics = read_android_prop_lower("ro.build.characteristics");
    const std::string model = read_android_prop_lower("ro.product.model");
    const std::string fingerprint = read_android_prop_lower("ro.build.fingerprint");

    const bool is_virtual = qemu == "1" || boot_qemu == "1" ||
        contains_any(hw, {"ranchu", "goldfish", "cutf", "vsoc"}) ||
        contains_any(characteristics, {"emulator"}) ||
        contains_any(model, {"emulator", "sdk_gphone", "android sdk"}) ||
        contains_any(fingerprint, {"generic", "emulator", "vsoc"});

    if (is_virtual) {
        return has_mobile_gpu_device_node() || has_accessible_drm_render_node();
    }
    return true;
}
#else
bool should_probe_vulkan_gpu() {
    return true;
}
#endif

int parse_gpu_model_number(const std::string& lower, const char* prefix) {
    const size_t pos = lower.find(prefix);
    if (pos == std::string::npos) return -1;
    size_t i = pos + std::char_traits<char>::length(prefix);
    while (i < lower.size() && (lower[i] == ' ' || lower[i] == '-' || lower[i] == '_' ||
                                lower[i] == '(' || lower[i] == ')' || lower[i] == 't' || lower[i] == 'm')) {
        if ((lower[i] == 't' && i + 1 < lower.size() && lower[i + 1] == 'm') ||
            (lower[i] == 'm' && i > 0 && lower[i - 1] == 't')) {
            ++i;
            continue;
        }
        if (lower[i] == 't' || lower[i] == 'm') break;
        ++i;
    }
    int value = 0;
    bool found_digit = false;
    while (i < lower.size() && lower[i] >= '0' && lower[i] <= '9') {
        found_digit = true;
        value = value * 10 + (lower[i] - '0');
        if (value > 9999) break;
        ++i;
    }
    return found_digit ? value : -1;
}

int parse_mali_model_number(const std::string& lower) {
    // Prefer "-g" / " g" delimiters so unrelated 'g' letters (e.g., "google mali-g720") cannot match first.
    int n = parse_gpu_model_number(lower, "-g");
    if (n > 0) return n;
    n = parse_gpu_model_number(lower, " g");
    if (n > 0) return n;
    return parse_gpu_model_number(lower, "g");
}

SocTier detect_cpu_tier() {
    const int total_cores = ncnn::get_cpu_count();
    const int big_cores = ncnn::get_big_cpu_count();
    const int l3_bytes = ncnn::get_cpu_level3_cache_size();
    // Flagship all-big-core Dimensity 8300-9400 and Snapdragon 8 Gen 2/3/Elite report >= 6 big cores or large L3.
    if (big_cores >= 6 || (big_cores >= 4 && l3_bytes >= 4 * 1024 * 1024)) {
        return SocTier::High;
    }
    // Include 8-core tri-cluster SoCs with >= 2 MiB L3 in case ncnn classifies only 1 prime core as big.
    if (big_cores >= 4 || (total_cores >= 8 && l3_bytes >= 2 * 1024 * 1024)) {
        return SocTier::Mid;
    }
    return SocTier::Entry;
}

void configure_cpu_runtime_locked() {
    if (!g_omp_initialized) {
        ncnn::set_omp_dynamic(0);
        g_omp_initialized = true;
    }
    const int big_cores = ncnn::get_big_cpu_count();
    const int little_cores = ncnn::get_little_cpu_count();
    // Pin OpenMP workers to big cores on hybrid big.LITTLE SoCs so little cores do not stall layer barriers.
    const int target_powersave = (big_cores >= 2 && little_cores > 0) ? 2 : 0;
    if (g_applied_powersave != target_powersave) {
        ncnn::set_cpu_powersave(target_powersave);
        g_applied_powersave = target_powersave;
        PS_LOGI("CPU runtime configured: total=%d phys_total=%d big=%d phys_big=%d little=%d l2=%d l3=%d powersave=%d",
                ncnn::get_cpu_count(), ncnn::get_physical_cpu_count(),
                big_cores, ncnn::get_physical_big_cpu_count(), little_cores,
                ncnn::get_cpu_level2_cache_size(), ncnn::get_cpu_level3_cache_size(),
                target_powersave);
    }
}

void probe_gpu_devices_locked() {
    g_gpu_count = 0;
    g_hw_gpu_index = -1;
    g_hw_gpu_avoid_fp16 = false;
    g_hw_gpu_support_fp16_uniform = true;
    g_hw_gpu_support_fp16_arithmetic = false;
    g_hw_gpu_prefer_no_lightmode = false;
    g_hw_gpu_force_safe_vulkan = false;
    g_hw_gpu_disable_local_memory = false;
    g_hw_gpu_vendor = GpuVendor::Unknown;
    g_hw_gpu_tier = SocTier::Mid;
    g_hw_gpu_name.clear();
    if (!should_probe_vulkan_gpu()) {
        g_gpu_initialized.store(true, std::memory_order_release);
        return;
    }
    if (ncnn::create_gpu_instance() != 0) {
        g_vk_instance_created = false;
        g_gpu_initialized.store(true, std::memory_order_release);
        return;
    }
    g_vk_instance_created = true;
    const int total = ncnn::get_gpu_count();
    int hw_count = 0;
    for (int i = 0; i < total; ++i) {
        const ncnn::GpuInfo& info = ncnn::get_gpu_info(i);
        // Skip software/CPU Vulkan adapters (type == 3, e.g., SwiftShader/llvmpipe);
        // native OpenMP CPU execution is faster and avoids emulator rendernode failures.
        if (info.type() != 3) {
            if (g_hw_gpu_index < 0) {
                g_hw_gpu_index = i;
                g_hw_gpu_name = info.device_name();
                std::string gpu_name_lower = g_hw_gpu_name;
                for (char& ch : gpu_name_lower) {
                    ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
                }

                const uint32_t vid = info.vendor_id();
                if (vid == 0x5143 || gpu_name_lower.find("adreno") != std::string::npos) {
                    g_hw_gpu_vendor = GpuVendor::Adreno;
                    const int adreno_num = parse_gpu_model_number(gpu_name_lower, "adreno");
                    if (adreno_num >= 720) {
                        g_hw_gpu_tier = SocTier::High;
                    } else if (adreno_num >= 640) {
                        g_hw_gpu_tier = SocTier::Mid;
                    } else if (adreno_num > 0) {
                        g_hw_gpu_tier = SocTier::Entry;
                    } else {
                        g_hw_gpu_tier = SocTier::Mid;
                    }
                } else if (vid == 0x13B5 ||
                           gpu_name_lower.find("mali") != std::string::npos ||
                           gpu_name_lower.find("immortalis") != std::string::npos) {
                    g_hw_gpu_vendor = GpuVendor::Mali;
                    const int mali_num = parse_mali_model_number(gpu_name_lower);
                    if (gpu_name_lower.find("immortalis") != std::string::npos || mali_num >= 710) {
                        g_hw_gpu_tier = SocTier::High;
                    } else if (mali_num >= 610 || mali_num == 68 || mali_num == 77 || mali_num == 78) {
                        g_hw_gpu_tier = SocTier::Mid;
                    } else if (mali_num > 0) {
                        g_hw_gpu_tier = SocTier::Entry;
                    } else {
                        g_hw_gpu_tier = SocTier::Mid;
                    }
                    // Disable shader local memory on ARM Mali to avoid register spill and barrier bugs.
                    g_hw_gpu_disable_local_memory = true;
                } else if (vid == 0x144D || vid == 0x1002 ||
                           gpu_name_lower.find("xclipse") != std::string::npos) {
                    g_hw_gpu_vendor = GpuVendor::Xclipse;
                    const int xclipse_num = parse_gpu_model_number(gpu_name_lower, "xclipse");
                    g_hw_gpu_tier = (xclipse_num >= 920 || xclipse_num < 0) ? SocTier::High : SocTier::Mid;
                } else if (vid == 0x1010 || gpu_name_lower.find("powervr") != std::string::npos) {
                    g_hw_gpu_vendor = GpuVendor::PowerVr;
                    g_hw_gpu_tier = SocTier::Entry;
                } else {
                    g_hw_gpu_vendor = GpuVendor::Other;
                    g_hw_gpu_tier = SocTier::Mid;
                }

                if (info.max_shared_memory_size() < 16384u) {
                    g_hw_gpu_disable_local_memory = true;
                }

                const bool fp16_packed_ok = info.support_fp16_packed();
                const bool fp16_storage_ok = info.support_fp16_storage();
                g_hw_gpu_support_fp16_uniform = info.support_fp16_uniform();
                g_hw_gpu_support_fp16_arithmetic =
                    info.support_fp16_arithmetic() && !info.bug_implicit_fp16_arithmetic();

                // ARM Mali-G720 (Dimensity 8400/8500/9300) Vulkan drivers can trigger alternating tile
                // parity corruption under lightmode blob recycling; start without lightmode first so
                // verified devices keep FP16 and vec4 packing speed, stepping down only on failure.
                const bool is_mali_g720 = (g_hw_gpu_vendor == GpuVendor::Mali) &&
                    (gpu_name_lower.find("g720") != std::string::npos);
                // PowerVR (0x1010) triggers lightmode blob-recycling corruption upstream in ncnn (#6935).
                // Do not force safe_fp32_unpacked on bug_storage_buffer_no_l1(), bug_implicit_fp16_arithmetic(),
                // or bug_buffer_image_load_zero(): ncnn handles those internally (and Adreno 7xx reports
                // storage/FP16 quirk flags while still passing verified FP16 packed Vulkan compute).
                const bool is_powervr = (g_hw_gpu_vendor == GpuVendor::PowerVr);
                g_hw_gpu_prefer_no_lightmode = is_mali_g720;
                g_hw_gpu_force_safe_vulkan = is_powervr;
                g_hw_gpu_avoid_fp16 = !fp16_packed_ok ||
                    !fp16_storage_ok ||
                    g_hw_gpu_force_safe_vulkan;
                if (g_hw_gpu_avoid_fp16) {
                    g_hw_gpu_support_fp16_arithmetic = false;
                }
                if (g_learned_gpu_name != g_hw_gpu_name) {
                    g_learned_gpu_name = g_hw_gpu_name;
                    g_learned_avoid_fp16 = false;
                    g_learned_avoid_fp16_arith = false;
                    g_learned_avoid_packing = false;
                    g_verified_vk_profiles.clear();
                    g_has_verified_default_vk_profile = false;
                    g_verified_default_vk_profile = VkProfile{};
                    g_last_vk_benchmark_detail.clear();
                }

                PS_LOGI("Vulkan GPU selected: name=%s vendor=%d tier=%d prefer_nolm=%d safe=%d avoid_fp16=%d fp16=%d/%d/%d/%d bug=%d/%d/%d/%d no_lmem=%d shmem=%u sg=0x%x",
                        g_hw_gpu_name.c_str(),
                        static_cast<int>(g_hw_gpu_vendor),
                        static_cast<int>(g_hw_gpu_tier),
                        g_hw_gpu_prefer_no_lightmode ? 1 : 0,
                        g_hw_gpu_force_safe_vulkan ? 1 : 0,
                        g_hw_gpu_avoid_fp16 ? 1 : 0,
                        fp16_packed_ok ? 1 : 0,
                        fp16_storage_ok ? 1 : 0,
                        g_hw_gpu_support_fp16_uniform ? 1 : 0,
                        g_hw_gpu_support_fp16_arithmetic ? 1 : 0,
                        info.bug_storage_buffer_no_l1() ? 1 : 0,
                        info.bug_corrupted_online_pipeline_cache() ? 1 : 0,
                        info.bug_implicit_fp16_arithmetic() ? 1 : 0,
                        info.bug_buffer_image_load_zero() ? 1 : 0,
                        g_hw_gpu_disable_local_memory ? 1 : 0,
                        info.max_shared_memory_size(),
                        info.support_subgroup_ops());
            }
            ++hw_count;
        }
    }
    if (hw_count == 0) {
        ncnn::destroy_gpu_instance();
        g_vk_instance_created = false;
    }
    g_gpu_count = hw_count;
    g_gpu_initialized.store(true, std::memory_order_release);
}

void ensure_gpu_initialized_locked() {
    if (!g_gpu_initialized.load(std::memory_order_acquire)) {
        probe_gpu_devices_locked();
    }
}

void recover_gpu_instance_locked() {
    clear_cached_net_locked();
    if (g_vk_instance_created) {
        ncnn::destroy_gpu_instance();
        g_vk_instance_created = false;
    }
    g_gpu_initialized.store(false, std::memory_order_release);
    probe_gpu_devices_locked();
}

void configure_net_options(
    ncnn::Net& net,
    bool use_vulkan,
    bool allow_fp16_storage,
    bool allow_winograd,
    bool allow_packing = true,
    bool lightmode = true,
    bool allow_local_memory = true,
    bool allow_fp16_arithmetic = false
) {
    if (use_vulkan && g_hw_gpu_index >= 0) {
        net.set_vulkan_device(g_hw_gpu_index);
    }
    net.opt.use_vulkan_compute = use_vulkan;
    const bool use_fp16 = use_vulkan && allow_fp16_storage &&
        !g_hw_gpu_avoid_fp16 && !g_learned_avoid_fp16;
    const bool use_fp16_arith = use_fp16 && allow_fp16_arithmetic &&
        g_hw_gpu_support_fp16_arithmetic && !g_learned_avoid_fp16_arith;
    net.opt.use_fp16_packed = use_fp16;
    net.opt.use_fp16_storage = use_fp16;
    net.opt.use_fp16_uniform = use_fp16 && g_hw_gpu_support_fp16_uniform;
    // Enable FP16 arithmetic only when requested for non-RRDB graphs and verified by accuracy checks.
    net.opt.use_fp16_arithmetic = use_fp16_arith;
    net.opt.use_bf16_storage = false;
    net.opt.use_tensor_storage = false;
    net.opt.use_packing_layout = allow_packing;
    // Skip Winograd on heavy 23-block RRDBs over Vulkan to avoid ~200 MB weight blowup and >1k shader stalls.
    net.opt.use_winograd_convolution = allow_winograd;
    net.opt.use_sgemm_convolution = true;
    // Disable cooperative matrix and subgroup shaders to prevent miscompiled output on mobile Vulkan drivers.
    net.opt.use_cooperative_matrix = false;
    net.opt.use_subgroup_ops = false;
    net.opt.use_shader_local_memory = use_vulkan && allow_local_memory &&
        !g_hw_gpu_force_safe_vulkan && !g_hw_gpu_disable_local_memory;
    // Keep host-side Mat pool allocator enabled even when Vulkan lightmode blob recycling is disabled.
    net.opt.use_local_pool_allocator = true;
    net.opt.flush_denormals = 3;
    net.opt.lightmode = lightmode;
    if (!use_vulkan) {
        configure_cpu_runtime_locked();
        const int big_cores = ncnn::get_big_cpu_count();
        const int phys_big = ncnn::get_physical_big_cpu_count();
        const int phys_total = ncnn::get_physical_cpu_count();
        int raw_threads = 1;
        if (big_cores >= 2 && ncnn::get_little_cpu_count() > 0) {
            raw_threads = (phys_big >= 2) ? phys_big : big_cores;
        } else {
            raw_threads = (phys_total > 0) ? phys_total : std::max(1, ncnn::get_cpu_count());
        }
        net.opt.num_threads = std::min(raw_threads, 8);
        net.opt.openmp_blocktime = 20;
        // Leave use_a53_a55_optimized_kernel at ncnn's automatic per-core microarchitecture detection.
    }
}

bool validate_mat_output(const ncnn::Mat& mat) {
    if (mat.empty() || mat.c < 3 || mat.w <= 0 || mat.h <= 0) return false;
    const size_t n = static_cast<size_t>(mat.w) * mat.h;
    const float* ch0 = mat.channel(0);
    const float* ch1 = mat.channel(1);
    const float* ch2 = mat.channel(2);
    const size_t step = std::max<size_t>(1, n / 2048);
    float mn = 1e9f;
    float mx = -1e9f;
    for (size_t i = 0; i < n; i += step) {
        const float v0 = ch0[i];
        const float v1 = ch1[i];
        const float v2 = ch2[i];
        if (!std::isfinite(v0) || !std::isfinite(v1) || !std::isfinite(v2)) {
            return false;
        }
        mn = std::min({mn, v0, v1, v2});
        mx = std::max({mx, v0, v1, v2});
    }
    return (mx - mn) > 1e-3f;
}

float compute_mat_adj_grad(const ncnn::Mat& mat, float* out_high_frac = nullptr) {
    if (out_high_frac) *out_high_frac = 0.0f;
    if (mat.empty() || mat.c < 3 || mat.w < 4 || mat.h < 4) return -1.0f;
    // Use coprime target counts so sampling does not alias with power-of-two tile/grid artifacts.
    const int step_y = std::max(1, (mat.h - 1) / 29);
    const int step_x = std::max(1, (mat.w - 1) / 31);
    const float* ch0 = mat.channel(0);
    const float* ch1 = mat.channel(1);
    const float* ch2 = mat.channel(2);
    const size_t w = static_cast<size_t>(mat.w);
    double sum = 0.0;
    size_t high_count = 0;
    size_t count = 0;
    for (int y = 0; y < mat.h - 1; y += step_y) {
        const size_t row = static_cast<size_t>(y) * w;
        const size_t next_row = row + w;
        for (int x = 0; x < mat.w - 1; x += step_x) {
            const size_t i = row + static_cast<size_t>(x);
            const size_t ix = i + 1;
            const size_t iy = next_row + static_cast<size_t>(x);
            const float r0 = ch0[i], g0 = ch1[i], b0 = ch2[i];
            const float rx = ch0[ix], gx = ch1[ix], bx = ch2[ix];
            const float ry = ch0[iy], gy = ch1[iy], by = ch2[iy];
            if (!std::isfinite(r0) || !std::isfinite(g0) || !std::isfinite(b0) ||
                !std::isfinite(rx) || !std::isfinite(gx) || !std::isfinite(bx) ||
                !std::isfinite(ry) || !std::isfinite(gy) || !std::isfinite(by)) {
                return -2.0f;
            }
            const float cr0 = std::clamp(r0, 0.0f, 1.0f);
            const float cg0 = std::clamp(g0, 0.0f, 1.0f);
            const float cb0 = std::clamp(b0, 0.0f, 1.0f);
            const float dh = (std::fabs(std::clamp(rx, 0.0f, 1.0f) - cr0) +
                              std::fabs(std::clamp(gx, 0.0f, 1.0f) - cg0) +
                              std::fabs(std::clamp(bx, 0.0f, 1.0f) - cb0)) * (1.0f / 3.0f);
            const float dv = (std::fabs(std::clamp(ry, 0.0f, 1.0f) - cr0) +
                              std::fabs(std::clamp(gy, 0.0f, 1.0f) - cg0) +
                              std::fabs(std::clamp(by, 0.0f, 1.0f) - cb0)) * (1.0f / 3.0f);
            const float g = (dh + dv) * 0.5f;
            if (g > 0.08f) ++high_count;
            sum += static_cast<double>(g);
            ++count;
        }
    }
    if (out_high_frac && count > 0) {
        *out_high_frac = static_cast<float>(high_count) / static_cast<float>(count);
    }
    return count > 0 ? static_cast<float>(sum / static_cast<double>(count)) : -1.0f;
}

bool validate_tile_output(
    const ncnn::Mat& in_mat,
    const ncnn::Mat& out_mat,
    bool strict_heuristics,
    std::string* out_reason = nullptr
) {
    if (in_mat.empty() || in_mat.c < 3 || in_mat.w <= 0 || in_mat.h <= 0) {
        if (out_reason) *out_reason = "empty input";
        return false;
    }
    if (out_mat.empty() || out_mat.c < 3 || out_mat.w <= 0 || out_mat.h <= 0) {
        if (out_reason) *out_reason = "empty output";
        return false;
    }

    const size_t in_pixels = static_cast<size_t>(in_mat.w) * in_mat.h;
    const size_t in_step = std::max<size_t>(1, in_pixels / 1024);
    const float* in_r = in_mat.channel(0);
    const float* in_g = in_mat.channel(1);
    const float* in_b = in_mat.channel(2);
    double in_sum = 0.0;
    double in_sq_sum = 0.0;
    double in_c_sum[3] = {0.0, 0.0, 0.0};
    size_t in_zero_count = 0;
    size_t in_samples = 0;
    float in_min = 1.0f;
    float in_max = 0.0f;
    for (size_t i = 0; i < in_pixels; i += in_step) {
        const float r = in_r[i];
        const float g = in_g[i];
        const float b = in_b[i];
        const float luma = (r + g + b) * (1.0f / 3.0f);
        in_c_sum[0] += r;
        in_c_sum[1] += g;
        in_c_sum[2] += b;
        in_sum += luma;
        in_sq_sum += static_cast<double>(luma) * static_cast<double>(luma);
        const float px_max = std::max({r, g, b});
        if (px_max < 0.025f) ++in_zero_count;
        in_min = std::min({in_min, r, g, b});
        in_max = std::max(in_max, px_max);
        ++in_samples;
    }

    const size_t out_pixels = static_cast<size_t>(out_mat.w) * out_mat.h;
    const size_t out_step = std::max<size_t>(1, out_pixels / 2048);
    const float* ch0 = out_mat.channel(0);
    const float* ch1 = out_mat.channel(1);
    const float* ch2 = out_mat.channel(2);
    double out_sum = 0.0;
    double out_c_sum[3] = {0.0, 0.0, 0.0};
    size_t out_zero_count = 0;
    size_t out_samples = 0;
    float out_min = 1e9f;
    float out_max = -1e9f;
    for (size_t i = 0; i < out_pixels; i += out_step) {
        const float v0 = ch0[i];
        const float v1 = ch1[i];
        const float v2 = ch2[i];
        if (!std::isfinite(v0) || !std::isfinite(v1) || !std::isfinite(v2)) {
            PS_LOGW("Tile validation failed: non-finite output");
            if (out_reason) *out_reason = "non-finite";
            return false;
        }
        const float c0 = std::clamp(v0, 0.0f, 1.0f);
        const float c1 = std::clamp(v1, 0.0f, 1.0f);
        const float c2 = std::clamp(v2, 0.0f, 1.0f);
        out_c_sum[0] += c0;
        out_c_sum[1] += c1;
        out_c_sum[2] += c2;
        out_sum += (c0 + c1 + c2) * (1.0 / 3.0);
        if (std::max({c0, c1, c2}) < 0.025f) ++out_zero_count;
        out_min = std::min({out_min, v0, v1, v2});
        out_max = std::max({out_max, v0, v1, v2});
        ++out_samples;
    }

    if (in_samples == 0 || out_samples == 0) {
        if (out_reason) *out_reason = "no samples";
        return false;
    }
    const float in_mean = static_cast<float>(in_sum / static_cast<double>(in_samples));
    const double in_var = std::max(0.0, (in_sq_sum / static_cast<double>(in_samples)) -
        static_cast<double>(in_mean) * static_cast<double>(in_mean));
    const float in_std = static_cast<float>(std::sqrt(in_var));
    const float out_mean = static_cast<float>(out_sum / static_cast<double>(out_samples));
    const float in_zero_frac = static_cast<float>(in_zero_count) / static_cast<float>(in_samples);
    const float out_zero_frac = static_cast<float>(out_zero_count) / static_cast<float>(out_samples);
    const float in_range = in_max - in_min;
    const float out_range = out_max - out_min;

    // Helper for compact diagnostic labels surfaced in result errors.
    auto format_reason = [&](const char* kind) {
        if (!out_reason) return;
        char buf[128];
        std::snprintf(buf, sizeof(buf), "%s in=%.2f/%.2f out=%.2f/%.2f z=%.2f->%.2f",
                      kind, in_mean, in_std, out_mean, out_range, in_zero_frac, out_zero_frac);
        *out_reason = buf;
    };

    // Dead constant output on strongly structured input is invalid on both GPU and CPU.
    if (in_range > 0.30f && in_std > 0.12f && out_range < 1e-4f) {
        PS_LOGW("Tile validation failed: flat output in_range=%.3f in_std=%.3f out_range=%.5f",
                in_range, in_std, out_range);
        format_reason("flat");
        return false;
    }

    // Driver skip-branch corruption heuristics apply only on Vulkan GPU; CPU serves as the reference backend.
    if (!strict_heuristics) {
        return true;
    }

    if (in_range > 0.25f && in_std > 0.08f && out_range < 1e-3f) {
        PS_LOGW("Tile validation failed: flat output in_range=%.3f in_std=%.3f out_range=%.5f",
                in_range, in_std, out_range);
        format_reason("flat");
        return false;
    }
    // Require genuine mean drop so high-contrast manga ink turning dark gray into #000000 does not false-fail.
    if (in_mean > 0.28f && in_std > 0.03f && in_range > 0.15f) {
        const bool luma_collapse = (out_mean < 0.04f) || (out_mean < in_mean * 0.25f);
        const bool black_flood = (in_zero_frac < 0.15f) &&
            (out_zero_frac > in_zero_frac + 0.45f) &&
            (out_mean < in_mean * 0.60f);
        if (luma_collapse || black_flood) {
            PS_LOGW("Tile validation failed: brightness collapse in_mean=%.3f in_std=%.3f out_mean=%.3f in_zero=%.3f out_zero=%.3f",
                    in_mean, in_std, out_mean, in_zero_frac, out_zero_frac);
            format_reason(luma_collapse ? "collapse" : "black_flood");
            return false;
        }
    }
    if (in_mean > 0.22f && in_zero_frac < 0.10f && out_zero_frac > 0.80f && out_mean < in_mean * 0.30f) {
        PS_LOGW("Tile validation failed: blackout in_mean=%.3f out_mean=%.3f in_zero=%.3f out_zero=%.3f",
                in_mean, out_mean, in_zero_frac, out_zero_frac);
        format_reason("blackout");
        return false;
    }
    if (in_mean < 0.30f && out_mean > 0.88f && (out_mean - in_mean) > 0.58f) {
        PS_LOGW("Tile validation failed: blowout in_mean=%.3f out_mean=%.3f", in_mean, out_mean);
        format_reason("blowout");
        return false;
    }
    if (in_mean > 0.28f && in_range > 0.15f) {
        for (int c = 0; c < 3; ++c) {
            const float ic = static_cast<float>(in_c_sum[c] / static_cast<double>(in_samples));
            const float oc = static_cast<float>(out_c_sum[c] / static_cast<double>(out_samples));
            if (ic > 0.25f && oc < ic * 0.15f && out_mean < in_mean * 0.75f) {
                PS_LOGW("Tile validation failed: channel %d collapse in=%.3f out=%.3f out_mean=%.3f",
                        c, ic, oc, out_mean);
                format_reason("channel");
                return false;
            }
        }
    }
    // Reject severe per-tile color tint shifts (e.g., alternating pink/blue Vulkan tile corruption).
    double max_ch_shift = 0.0;
    double sum_ch_shift = 0.0;
    for (int c = 0; c < 3; ++c) {
        const double ic = in_c_sum[c] / static_cast<double>(in_samples);
        const double oc = out_c_sum[c] / static_cast<double>(out_samples);
        const double diff = std::fabs(oc - ic);
        max_ch_shift = std::max(max_ch_shift, diff);
        sum_ch_shift += diff;
    }
    if (max_ch_shift > 0.26 || (sum_ch_shift / 3.0) > 0.21) {
        PS_LOGW("Tile validation failed: color shift max=%.3f avg=%.3f",
                max_ch_shift, sum_ch_shift / 3.0);
        if (out_reason) {
            char buf[128];
            std::snprintf(buf, sizeof(buf), "color_shift max=%.2f avg=%.2f",
                          max_ch_shift, sum_ch_shift / 3.0);
            *out_reason = buf;
        }
        return false;
    }
    // Reject severe high-frequency grid/weave corruption that preserves mean luminance.
    // Require widespread steep gradients so sparse anime ink lines or text do not false-fail.
    float in_high_frac = 0.0f;
    float out_high_frac = 0.0f;
    const float in_grad = compute_mat_adj_grad(in_mat, &in_high_frac);
    const float out_grad = compute_mat_adj_grad(out_mat, &out_high_frac);
    if (out_grad < -1.5f) {
        PS_LOGW("Tile validation failed: non-finite gradient sample");
        if (out_reason) *out_reason = "non-finite";
        return false;
    }
    if (in_grad >= 0.0f && out_grad >= 0.0f) {
        const bool widespread_noise = (out_high_frac > 0.50f) && (out_high_frac > in_high_frac + 0.30f);
        const bool smooth_noise_burst = widespread_noise &&
            (in_grad < 0.03f) && (out_grad > 0.10f) && (out_grad > in_grad * 4.0f);
        const bool hf_explosion = widespread_noise &&
            (out_grad > 0.13f) && (out_grad > std::max(0.01f, in_grad) * 2.8f);
        const bool extreme_noise =
            (out_grad > 0.22f) && (out_grad > std::max(0.02f, in_grad) * 5.0f);
        if (smooth_noise_burst || hf_explosion || extreme_noise) {
            PS_LOGW("Tile validation failed: high-freq corruption in_grad=%.3f out_grad=%.3f hi=%.2f->%.2f",
                    in_grad, out_grad, in_high_frac, out_high_frac);
            if (out_reason) {
                char buf[128];
                std::snprintf(buf, sizeof(buf), "hf_noise g=%.3f->%.3f hi=%.2f->%.2f",
                              in_grad, out_grad, in_high_frac, out_high_frac);
                *out_reason = buf;
            }
            return false;
        }
    }
    return true;
}

float compute_mat_mean_abs_diff_255(const ncnn::Mat& a, const ncnn::Mat& b) {
    if (a.empty() || b.empty() || a.c < 3 || b.c < 3 || a.w != b.w || a.h != b.h) {
        return -1.0f;
    }
    const size_t n = static_cast<size_t>(a.w) * a.h;
    const size_t step = std::max<size_t>(1, n / 4096);
    double sum = 0.0;
    size_t count = 0;
    for (int c = 0; c < 3; ++c) {
        const float* pa = a.channel(c);
        const float* pb = b.channel(c);
        for (size_t i = 0; i < n; i += step) {
            const float va = std::clamp(pa[i] * 255.0f, 0.0f, 255.0f);
            const float vb = std::clamp(pb[i] * 255.0f, 0.0f, 255.0f);
            sum += std::fabs(static_cast<double>(va - vb));
            ++count;
        }
    }
    return count > 0 ? static_cast<float>(sum / static_cast<double>(count)) : -1.0f;
}

// Reuse pooled Vulkan device/staging allocators across passes instead of reallocating per dispatch.
struct VkTileAllocGuard {
    const ncnn::VulkanDevice* vkdev = nullptr;
    ncnn::VkAllocator* blob_alloc = nullptr;
    ncnn::VkAllocator* staging_alloc = nullptr;
    explicit VkTileAllocGuard(const ncnn::Net& target_net) {
        // Skip cross-tile shared blob/workspace allocators when lightmode is disabled for safe Vulkan retries.
        if (target_net.opt.use_vulkan_compute && target_net.opt.lightmode) {
            vkdev = target_net.vulkan_device();
            if (vkdev) {
                blob_alloc = vkdev->acquire_blob_allocator();
                staging_alloc = vkdev->acquire_staging_allocator();
            }
        }
    }
    ~VkTileAllocGuard() {
        if (vkdev) {
            if (blob_alloc) vkdev->reclaim_blob_allocator(blob_alloc);
            if (staging_alloc) vkdev->reclaim_staging_allocator(staging_alloc);
        }
    }
    VkTileAllocGuard(const VkTileAllocGuard&) = delete;
    VkTileAllocGuard& operator=(const VkTileAllocGuard&) = delete;
};

bool run_benchmark_pass(
    ncnn::Net& net,
    const std::vector<uint8_t>& rgb_patch,
    int pw,
    int ph,
    const char* in_name,
    const char* out_name,
    ncnn::Mat& out_mat,
    double& elapsed_ms,
    ncnn::VkAllocator* blob_alloc = nullptr,
    ncnn::VkAllocator* staging_alloc = nullptr
) {
    ncnn::Mat in_mat = ncnn::Mat::from_pixels(rgb_patch.data(), ncnn::Mat::PIXEL_RGB, pw, ph);
    const float norm_vals[3] = {1.0f / 255.0f, 1.0f / 255.0f, 1.0f / 255.0f};
    in_mat.substract_mean_normalize(nullptr, norm_vals);

    // Time pure inference + device→host sync without host pixel conversion or validation overhead.
    const auto t0 = std::chrono::steady_clock::now();
    ncnn::Extractor ex = net.create_extractor();
    if (blob_alloc) {
        ex.set_blob_vkallocator(blob_alloc);
        ex.set_workspace_vkallocator(blob_alloc);
    }
    if (staging_alloc) {
        ex.set_staging_vkallocator(staging_alloc);
    }
    if (ex.input(in_name, in_mat) != 0) return false;
    if (ex.extract(out_name, out_mat) != 0) return false;
    if (out_mat.empty() || out_mat.c < 3 || out_mat.w <= 0 || out_mat.h <= 0) return false;
    const volatile float sync_first = out_mat.channel(0)[0];
    const volatile float sync_last = out_mat.channel(2)[static_cast<size_t>(out_mat.w) * out_mat.h - 1];
    (void)sync_first;
    (void)sync_last;
    const auto t1 = std::chrono::steady_clock::now();

    if (!validate_mat_output(out_mat)) return false;
    elapsed_ms = std::max(0.1, std::chrono::duration<double, std::milli>(t1 - t0).count());
    return true;
}

bool asset_exists(AAssetManager* mgr, const std::string& path) {
#ifdef __ANDROID__
    if (!mgr) return false;
    AAsset* a = AAssetManager_open(mgr, path.c_str(), AASSET_MODE_UNKNOWN);
    if (!a) return false;
    AAsset_close(a);
    return true;
#else
    (void)mgr;
    (void)path;
    return false;
#endif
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

// Derived 3x photo .param graphs reuse their parent 4x bundled weights to avoid duplicating .bin assets.
std::string resolve_bundled_bin_id(const std::string& model_id) {
    if (model_id == "compact_c3_x3") return "compact_c3";
    if (model_id == "clear_reality_v1_x3") return "clear_reality_v1";
    if (model_id == "general_v3_x3") return "general_v3";
    return model_id;
}

bool load_net_weights(
    ncnn::Net& net,
    const std::string& model_id,
    const std::string& models_dir,
#ifdef __ANDROID__
    AAssetManager* asset_mgr,
#else
    void* asset_mgr,
#endif
    std::string* out_err = nullptr
) {
    if (!is_safe_model_id(model_id)) {
        if (out_err) *out_err = "Invalid model id";
        return false;
    }
    std::string last_err;
    namespace fs = std::filesystem;
    if (!models_dir.empty()) {
        const fs::path p_param = fs::path(models_dir) / (model_id + ".param");
        const fs::path p_bin = fs::path(models_dir) / (model_id + ".bin");
        std::error_code ec;
        const bool files_ok =
            fs::is_regular_file(p_param, ec) && !ec &&
            fs::is_regular_file(p_bin, ec) && !ec &&
            fs::file_size(p_param, ec) > 0 && !ec &&
            fs::file_size(p_bin, ec) > 0 && !ec;
        if (files_ok) {
            const int prc = net.load_param(p_param.string().c_str());
            if (prc == 0) {
                const int brc = net.load_model(p_bin.string().c_str());
                if (brc == 0) {
                    return true;
                }
                last_err = "Failed to load weights file (rc=" + std::to_string(brc) + ")";
                PS_LOGW("load_model failed model=%s path=%s rc=%d",
                        model_id.c_str(), p_bin.string().c_str(), brc);
            } else {
                last_err = "Failed to load graph file (rc=" + std::to_string(prc) + ")";
                PS_LOGW("load_param failed model=%s path=%s rc=%d",
                        model_id.c_str(), p_param.string().c_str(), prc);
            }
            net.clear();
        }
    }

#ifdef __ANDROID__
    if (asset_mgr) {
        const std::string a_param = "models/" + model_id + ".param";
        const std::string a_bin = "models/" + resolve_bundled_bin_id(model_id) + ".bin";
        if (asset_exists(asset_mgr, a_param) && asset_exists(asset_mgr, a_bin)) {
            const int prc = net.load_param(asset_mgr, a_param.c_str());
            if (prc == 0) {
                const int brc = net.load_model(asset_mgr, a_bin.c_str());
                if (brc == 0) {
                    return true;
                }
                last_err = "Failed to load bundled weights (rc=" + std::to_string(brc) + ")";
                PS_LOGW("load_model asset failed model=%s asset=%s rc=%d",
                        model_id.c_str(), a_bin.c_str(), brc);
            } else {
                last_err = "Failed to load bundled graph (rc=" + std::to_string(prc) + ")";
                PS_LOGW("load_param asset failed model=%s asset=%s rc=%d",
                        model_id.c_str(), a_param.c_str(), prc);
            }
            net.clear();
        }
    }
#else
    (void)asset_mgr;
#endif
    if (out_err) {
        *out_err = last_err.empty() ? ("Model weights not found for " + model_id) : last_err;
    }
    return false;
}

bool run_tiled_with_net(
    ncnn::Net& net,
    const RgbaImage& src,
    int tile_size,
    int pre_padding,
    int tile_alignment,
    int net_scale_hint,
    const std::atomic<bool>* cancel_flag,
    const std::function<void(float)>& on_progress,
    RgbaImage& out_img,
    int& out_net_scale,
    std::string& err
) {
    const auto input_names = net.input_names();
    const auto output_names = net.output_names();
    if (input_names.empty() || output_names.empty()) {
        err = "Model graph missing input/output blobs";
        return false;
    }
    const char* in_name = input_names.front();
    const char* out_name = output_names.front();

    const int align = std::max(1, tile_alignment);
    const int pad = std::max(4, pre_padding);
    const int base_step = align_up(std::max(64, tile_size), align);

    // Avoid launching an extra full-network tile row/column for a small <=24px trailing border sliver.
    auto resolve_grid = [align](int dim, int default_step, int& out_step, int& out_count) {
        out_step = default_step;
        out_count = std::max(1, (dim + out_step - 1) / out_step);
        if (out_count > 1) {
            const int rem = dim - (out_count - 1) * out_step;
            if (rem > 0 && rem <= 24) {
                const int balanced = align_up((dim + out_count - 2) / (out_count - 1), align);
                if (balanced <= out_step + 28) {
                    --out_count;
                    out_step = balanced;
                }
            }
        }
    };
    int step_x = base_step;
    int step_y = base_step;
    int cols = 1;
    int rows = 1;
    resolve_grid(src.width, base_step, step_x, cols);
    resolve_grid(src.height, base_step, step_y, rows);
    const int total_tiles = std::max(1, cols * rows);

    bool has_alpha = false;
    for (size_t i = 3; i < src.pixels.size(); i += 4) {
        if (src.pixels[i] < 254) {
            has_alpha = true;
            break;
        }
    }

    int net_scale = 0;
    int done_tiles = 0;
    if (on_progress) {
        on_progress(0.02f);
    }

    constexpr float kInv255 = 1.0f / 255.0f;
    ncnn::Mat in_mat;
    VkTileAllocGuard vk_alloc_guard(net);

    for (int ty = 0; ty < rows; ++ty) {
        const int core_y = ty * step_y;
        const int core_h = std::min(step_y, src.height - core_y);

        for (int tx = 0; tx < cols; ++tx) {
            if (is_cancelled(cancel_flag)) {
                err = "Cancelled";
                return false;
            }
            const int core_x = tx * step_x;
            const int core_w = std::min(step_x, src.width - core_x);

            const int pad_left = pad;
            const int pad_top = pad;
            const int raw_pw = core_w + pad_left + pad;
            const int raw_ph = core_h + pad_top + pad;
            const int pw = align_up(raw_pw, align);
            const int ph = align_up(raw_ph, align);

            // Only reallocate host input memory in forced safe Vulkan mode; otherwise overwrite in place.
            if (!g_hw_gpu_force_safe_vulkan || !net.opt.use_vulkan_compute) {
                if (in_mat.w != pw || in_mat.h != ph || in_mat.c != 3) {
                    in_mat.create(pw, ph, 3);
                }
            } else {
                in_mat.release();
                in_mat.create(pw, ph, 3);
            }
            if (in_mat.empty()) {
                err = "ncnn input allocation failed";
                return false;
            }
            float* dst_r = in_mat.channel(0);
            float* dst_g = in_mat.channel(1);
            float* dst_b = in_mat.channel(2);

            const int sx0 = core_x - pad_left;
            const int x_in_start = std::clamp(-sx0, 0, pw);
            const int x_in_end = std::clamp(src.width - sx0, x_in_start, pw);
            const int src_last_x_off = (src.width - 1) * 4;

            for (int py = 0; py < ph; ++py) {
                const int sy = std::clamp(core_y + py - pad_top, 0, src.height - 1);
                const uint8_t* src_row = src.pixels.data() + static_cast<size_t>(sy) * static_cast<size_t>(src.width) * 4;
                const size_t row_off = static_cast<size_t>(py) * static_cast<size_t>(pw);
                float* r_row = dst_r + row_off;
                float* g_row = dst_g + row_off;
                float* b_row = dst_b + row_off;

                if (x_in_start > 0) {
                    const float r0 = static_cast<float>(src_row[0]) * kInv255;
                    const float g0 = static_cast<float>(src_row[1]) * kInv255;
                    const float b0 = static_cast<float>(src_row[2]) * kInv255;
                    for (int px = 0; px < x_in_start; ++px) {
                        r_row[px] = r0;
                        g_row[px] = g0;
                        b_row[px] = b0;
                    }
                }
                if (x_in_end > x_in_start) {
                    const uint8_t* seq_ptr = src_row + static_cast<size_t>(sx0 + x_in_start) * 4;
                    for (int px = x_in_start; px < x_in_end; ++px, seq_ptr += 4) {
                        r_row[px] = static_cast<float>(seq_ptr[0]) * kInv255;
                        g_row[px] = static_cast<float>(seq_ptr[1]) * kInv255;
                        b_row[px] = static_cast<float>(seq_ptr[2]) * kInv255;
                    }
                }
                if (x_in_end < pw) {
                    const float r1 = static_cast<float>(src_row[src_last_x_off]) * kInv255;
                    const float g1 = static_cast<float>(src_row[src_last_x_off + 1]) * kInv255;
                    const float b1 = static_cast<float>(src_row[src_last_x_off + 2]) * kInv255;
                    for (int px = x_in_end; px < pw; ++px) {
                        r_row[px] = r1;
                        g_row[px] = g1;
                        b_row[px] = b1;
                    }
                }
            }

            ncnn::Extractor ex = net.create_extractor();
            if (vk_alloc_guard.blob_alloc) {
                ex.set_blob_vkallocator(vk_alloc_guard.blob_alloc);
                ex.set_workspace_vkallocator(vk_alloc_guard.blob_alloc);
            }
            if (vk_alloc_guard.staging_alloc) {
                ex.set_staging_vkallocator(vk_alloc_guard.staging_alloc);
            }
            if (ex.input(in_name, in_mat) != 0) {
                err = "ncnn input bind failed";
                return false;
            }
            ncnn::Mat out_mat;
            const int extract_rc = ex.extract(out_name, out_mat);
            if (extract_rc != 0) {
                err = "ncnn tile extract failed (rc=" + std::to_string(extract_rc) +
                      ", tile=" + std::to_string(done_tiles + 1) + "/" + std::to_string(total_tiles) +
                      ", " + std::to_string(pw) + "x" + std::to_string(ph) + ")";
                return false;
            }
            std::string val_reason;
            if (!validate_tile_output(in_mat, out_mat, net.opt.use_vulkan_compute, &val_reason)) {
                err = "ncnn tile failed validation [" + val_reason + "] (tile=" +
                      std::to_string(done_tiles + 1) + "/" + std::to_string(total_tiles) +
                      ", " + std::to_string(pw) + "x" + std::to_string(ph) + ")";
                return false;
            }

            if (net_scale == 0) {
                if (net_scale_hint >= 1 && net_scale_hint <= 8) {
                    net_scale = net_scale_hint;
                } else {
                    const float r_full = static_cast<float>(out_mat.w) / static_cast<float>(pw);
                    const float r_core = static_cast<float>(out_mat.w) / static_cast<float>(std::max(1, pw - 2 * pad));
                    // Pick the integer scale (2, 3, or 4) closest to either same-padded or valid-padded output.
                    const float d2 = std::min(std::abs(r_full - 2.0f), std::abs(r_core - 2.0f));
                    const float d3 = std::min(std::abs(r_full - 3.0f), std::abs(r_core - 3.0f));
                    const float d4 = std::min(std::abs(r_full - 4.0f), std::abs(r_core - 4.0f));
                    net_scale = (d2 <= d3 && d2 <= d4) ? 2 : ((d3 <= d4) ? 3 : 4);
                }
                const size_t ow = static_cast<size_t>(src.width) * static_cast<size_t>(net_scale);
                const size_t oh = static_cast<size_t>(src.height) * static_cast<size_t>(net_scale);
                if (ow == 0 || oh == 0 || ow > (std::numeric_limits<size_t>::max() / 4) / oh) {
                    err = "Output dimensions overflow";
                    return false;
                }
                out_img.width = static_cast<int>(ow);
                out_img.height = static_cast<int>(oh);
                out_img.pixels.assign(ow * oh * 4, 255);
            }

            const int trim_x = std::max(0, (pw * net_scale - out_mat.w) / 2);
            const int trim_y = std::max(0, (ph * net_scale - out_mat.h) / 2);
            const int ox_start = std::max(0, pad_left * net_scale - trim_x);
            const int oy_start = std::max(0, pad_top * net_scale - trim_y);
            const int dst_x0 = core_x * net_scale;
            const int dst_y0 = core_y * net_scale;
            const int cw_out = std::min(core_w * net_scale, out_img.width - dst_x0);
            const int ch_out = std::min(core_h * net_scale, out_img.height - dst_y0);

            const float* ch_r = out_mat.channel(0);
            const float* ch_g = out_mat.channel(1);
            const float* ch_b = out_mat.channel(2);
            const int mw = out_mat.w;
            const int mh = out_mat.h;
            const bool direct_x = (ox_start >= 0 && (ox_start + cw_out) <= mw);

            for (int y = 0; y < ch_out; ++y) {
                const int my = std::clamp(oy_start + y, 0, mh - 1);
                const size_t src_off_row = static_cast<size_t>(my) * static_cast<size_t>(mw);
                uint8_t* dst_ptr = out_img.pixels.data() +
                    (static_cast<size_t>(dst_y0 + y) * static_cast<size_t>(out_img.width) + static_cast<size_t>(dst_x0)) * 4;
                if (direct_x) {
                    const float* sr = ch_r + src_off_row + static_cast<size_t>(ox_start);
                    const float* sg = ch_g + src_off_row + static_cast<size_t>(ox_start);
                    const float* sb = ch_b + src_off_row + static_cast<size_t>(ox_start);
                    for (int x = 0; x < cw_out; ++x, dst_ptr += 4) {
                        const float rv = std::clamp(sr[x] * 255.0f, 0.0f, 255.0f);
                        const float gv = std::clamp(sg[x] * 255.0f, 0.0f, 255.0f);
                        const float bv = std::clamp(sb[x] * 255.0f, 0.0f, 255.0f);
                        dst_ptr[0] = static_cast<uint8_t>(rv + 0.5f);
                        dst_ptr[1] = static_cast<uint8_t>(gv + 0.5f);
                        dst_ptr[2] = static_cast<uint8_t>(bv + 0.5f);
                    }
                } else {
                    for (int x = 0; x < cw_out; ++x, dst_ptr += 4) {
                        const size_t mi = src_off_row + static_cast<size_t>(std::clamp(ox_start + x, 0, mw - 1));
                        const float rv = std::clamp(ch_r[mi] * 255.0f, 0.0f, 255.0f);
                        const float gv = std::clamp(ch_g[mi] * 255.0f, 0.0f, 255.0f);
                        const float bv = std::clamp(ch_b[mi] * 255.0f, 0.0f, 255.0f);
                        dst_ptr[0] = static_cast<uint8_t>(rv + 0.5f);
                        dst_ptr[1] = static_cast<uint8_t>(gv + 0.5f);
                        dst_ptr[2] = static_cast<uint8_t>(bv + 0.5f);
                    }
                }
            }

            // Detect sharp checkerboard/parity seams between adjacent Vulkan tiles relative to both
            // the source image and the neighboring interior steps inside each tile so real edges do not false-fail.
            if (net.opt.use_vulkan_compute) {
                constexpr float kInv255F = 1.0f / 255.0f;
                auto check_vertical_seam = [&]() -> bool {
                    if (tx <= 0 || dst_x0 < 2 || dst_x0 + 1 >= out_img.width || core_x <= 0 || ch_out < 16 || core_h < 4) return true;
                    const int samples = std::min(32, ch_out);
                    double out_sum = 0.0;
                    double nbr_sum = 0.0;
                    double in_sum = 0.0;
                    double out_signed[3] = {0.0, 0.0, 0.0};
                    double nbr_signed[3] = {0.0, 0.0, 0.0};
                    double in_signed[3] = {0.0, 0.0, 0.0};
                    int sample_od[32][3];
                    for (int s = 0; s < samples; ++s) {
                        const int oy = dst_y0 + (s * ch_out) / samples;
                        const int sy = std::clamp(core_y + (s * core_h) / samples, 0, src.height - 1);
                        const uint8_t* op_l = out_img.pixels.data() +
                            (static_cast<size_t>(oy) * static_cast<size_t>(out_img.width) + static_cast<size_t>(dst_x0 - 1)) * 4;
                        const uint8_t* op_ll = op_l - 4;
                        const uint8_t* op_r = op_l + 4;
                        const uint8_t* op_rr = op_r + 4;
                        const uint8_t* ip_l = src.pixels.data() +
                            (static_cast<size_t>(sy) * static_cast<size_t>(src.width) + static_cast<size_t>(core_x - 1)) * 4;
                        const uint8_t* ip_r = ip_l + 4;
                        for (int c = 0; c < 3; ++c) {
                            const int od = int(op_r[c]) - int(op_l[c]);
                            const int nd_l = int(op_l[c]) - int(op_ll[c]);
                            const int nd_r = int(op_rr[c]) - int(op_r[c]);
                            const int id = int(ip_r[c]) - int(ip_l[c]);
                            sample_od[s][c] = od;
                            out_sum += std::abs(od) * (kInv255F / 3.0f);
                            nbr_sum += (std::abs(nd_l) + std::abs(nd_r)) * (0.5f * kInv255F / 3.0f);
                            in_sum += std::abs(id) * (kInv255F / 3.0f);
                            out_signed[c] += od * kInv255F;
                            nbr_signed[c] += (nd_l + nd_r) * (0.5f * kInv255F);
                            in_signed[c] += id * kInv255F;
                        }
                    }
                    const double out_avg = out_sum / samples;
                    const double nbr_avg = nbr_sum / samples;
                    const double in_avg = in_sum / samples;
                    double max_tint_jump = 0.0;
                    double max_tint_excess = 0.0;
                    int dom_c = 0;
                    double dom_val = 0.0;
                    for (int c = 0; c < 3; ++c) {
                        const double tj = std::fabs((out_signed[c] - in_signed[c]) / samples);
                        const double te = std::fabs((out_signed[c] - nbr_signed[c]) / samples);
                        if (tj > max_tint_jump) {
                            max_tint_jump = tj;
                            dom_c = c;
                            dom_val = out_signed[c] - in_signed[c];
                        }
                        max_tint_excess = std::max(max_tint_excess, te);
                    }
                    int consistent = 0;
                    const int sign = (dom_val >= 0.0) ? 1 : -1;
                    for (int s = 0; s < samples; ++s) {
                        if (sample_od[s][dom_c] * sign > 8) ++consistent;
                    }
                    const double consistent_frac = static_cast<double>(consistent) / samples;
                    const bool not_just_sharpened = (out_avg > in_avg * 1.60 + 0.08);
                    const bool polarity_flip = (max_tint_jump > 0.45 && consistent_frac >= 0.80);
                    const bool abs_jump = not_just_sharpened &&
                        (out_avg > 0.16 && out_avg > in_avg + 0.12 &&
                         out_avg > nbr_avg + 0.08 && consistent_frac >= 0.70);
                    const bool tint_jump = (not_just_sharpened || polarity_flip) &&
                        (max_tint_excess > 0.085 && out_avg > in_avg + 0.055 &&
                         out_avg > nbr_avg + 0.04 && consistent_frac >= 0.75);
                    // Catch alternating striped/tinted seams even if both sides have diagonal stripes raising nbr_avg.
                    const bool striped_tint_jump = (not_just_sharpened || polarity_flip) &&
                        (max_tint_jump > 0.12 && out_avg > in_avg + 0.09 &&
                         consistent_frac >= 0.80);
                    if (abs_jump || tint_jump || striped_tint_jump) {
                        PS_LOGW("Tile validation failed: vertical seam jump in=%.3f out=%.3f nbr=%.3f tint=%.3f tex=%.3f cons=%.2f tile=(%d,%d)",
                                in_avg, out_avg, nbr_avg, max_tint_jump, max_tint_excess, consistent_frac, tx, ty);
                        err = std::string((tint_jump || striped_tint_jump) && !abs_jump ? "ncnn tile failed validation [seam_tint_v] (tile=" : "ncnn tile failed validation [seam_jump_v] (tile=") +
                              std::to_string(done_tiles + 1) + "/" + std::to_string(total_tiles) + ")";
                        return false;
                    }
                    return true;
                };
                auto check_horizontal_seam = [&]() -> bool {
                    if (ty <= 0 || dst_y0 < 2 || dst_y0 + 1 >= out_img.height || core_y <= 0 || cw_out < 16 || core_w < 4) return true;
                    const int samples = std::min(32, cw_out);
                    double out_sum = 0.0;
                    double nbr_sum = 0.0;
                    double in_sum = 0.0;
                    double out_signed[3] = {0.0, 0.0, 0.0};
                    double nbr_signed[3] = {0.0, 0.0, 0.0};
                    double in_signed[3] = {0.0, 0.0, 0.0};
                    int sample_od[32][3];
                    const size_t out_row_bytes = static_cast<size_t>(out_img.width) * 4;
                    const size_t in_row_bytes = static_cast<size_t>(src.width) * 4;
                    for (int s = 0; s < samples; ++s) {
                        const int ox = dst_x0 + (s * cw_out) / samples;
                        const int sx = std::clamp(core_x + (s * core_w) / samples, 0, src.width - 1);
                        const uint8_t* op_t = out_img.pixels.data() +
                            (static_cast<size_t>(dst_y0 - 1) * static_cast<size_t>(out_img.width) + static_cast<size_t>(ox)) * 4;
                        const uint8_t* op_tt = op_t - out_row_bytes;
                        const uint8_t* op_b = op_t + out_row_bytes;
                        const uint8_t* op_bb = op_b + out_row_bytes;
                        const uint8_t* ip_t = src.pixels.data() +
                            (static_cast<size_t>(core_y - 1) * static_cast<size_t>(src.width) + static_cast<size_t>(sx)) * 4;
                        const uint8_t* ip_b = ip_t + in_row_bytes;
                        for (int c = 0; c < 3; ++c) {
                            const int od = int(op_b[c]) - int(op_t[c]);
                            const int nd_t = int(op_t[c]) - int(op_tt[c]);
                            const int nd_b = int(op_bb[c]) - int(op_b[c]);
                            const int id = int(ip_b[c]) - int(ip_t[c]);
                            sample_od[s][c] = od;
                            out_sum += std::abs(od) * (kInv255F / 3.0f);
                            nbr_sum += (std::abs(nd_t) + std::abs(nd_b)) * (0.5f * kInv255F / 3.0f);
                            in_sum += std::abs(id) * (kInv255F / 3.0f);
                            out_signed[c] += od * kInv255F;
                            nbr_signed[c] += (nd_t + nd_b) * (0.5f * kInv255F);
                            in_signed[c] += id * kInv255F;
                        }
                    }
                    const double out_avg = out_sum / samples;
                    const double nbr_avg = nbr_sum / samples;
                    const double in_avg = in_sum / samples;
                    double max_tint_jump = 0.0;
                    double max_tint_excess = 0.0;
                    int dom_c = 0;
                    double dom_val = 0.0;
                    for (int c = 0; c < 3; ++c) {
                        const double tj = std::fabs((out_signed[c] - in_signed[c]) / samples);
                        const double te = std::fabs((out_signed[c] - nbr_signed[c]) / samples);
                        if (tj > max_tint_jump) {
                            max_tint_jump = tj;
                            dom_c = c;
                            dom_val = out_signed[c] - in_signed[c];
                        }
                        max_tint_excess = std::max(max_tint_excess, te);
                    }
                    int consistent = 0;
                    const int sign = (dom_val >= 0.0) ? 1 : -1;
                    for (int s = 0; s < samples; ++s) {
                        if (sample_od[s][dom_c] * sign > 8) ++consistent;
                    }
                    const double consistent_frac = static_cast<double>(consistent) / samples;
                    const bool not_just_sharpened = (out_avg > in_avg * 1.60 + 0.08);
                    const bool polarity_flip = (max_tint_jump > 0.45 && consistent_frac >= 0.80);
                    const bool abs_jump = not_just_sharpened &&
                        (out_avg > 0.16 && out_avg > in_avg + 0.12 &&
                         out_avg > nbr_avg + 0.08 && consistent_frac >= 0.70);
                    const bool tint_jump = (not_just_sharpened || polarity_flip) &&
                        (max_tint_excess > 0.085 && out_avg > in_avg + 0.055 &&
                         out_avg > nbr_avg + 0.04 && consistent_frac >= 0.75);
                    const bool striped_tint_jump = (not_just_sharpened || polarity_flip) &&
                        (max_tint_jump > 0.12 && out_avg > in_avg + 0.09 &&
                         consistent_frac >= 0.80);
                    if (abs_jump || tint_jump || striped_tint_jump) {
                        PS_LOGW("Tile validation failed: horizontal seam jump in=%.3f out=%.3f nbr=%.3f tint=%.3f tex=%.3f cons=%.2f tile=(%d,%d)",
                                in_avg, out_avg, nbr_avg, max_tint_jump, max_tint_excess, consistent_frac, tx, ty);
                        err = std::string((tint_jump || striped_tint_jump) && !abs_jump ? "ncnn tile failed validation [seam_tint_h] (tile=" : "ncnn tile failed validation [seam_jump_h] (tile=") +
                              std::to_string(done_tiles + 1) + "/" + std::to_string(total_tiles) + ")";
                        return false;
                    }
                    return true;
                };
                if (!check_vertical_seam() || !check_horizontal_seam()) {
                    return false;
                }
            }

            done_tiles++;
            if (on_progress) {
                on_progress(static_cast<float>(done_tiles) / static_cast<float>(total_tiles));
            }
        }
    }

    if (has_alpha && out_img.width > 0 && out_img.height > 0) {
        const float sx_scale = static_cast<float>(src.width) / static_cast<float>(out_img.width);
        const float sy_scale = static_cast<float>(src.height) / static_cast<float>(out_img.height);
        std::vector<int> x0_lut(static_cast<size_t>(out_img.width));
        std::vector<int> x1_lut(static_cast<size_t>(out_img.width));
        std::vector<float> tx_lut(static_cast<size_t>(out_img.width));
        for (int x = 0; x < out_img.width; ++x) {
            const float fx = (static_cast<float>(x) + 0.5f) * sx_scale - 0.5f;
            const int x0 = std::clamp(static_cast<int>(std::floor(fx)), 0, src.width - 1);
            x0_lut[static_cast<size_t>(x)] = x0 * 4 + 3;
            x1_lut[static_cast<size_t>(x)] = std::min(x0 + 1, src.width - 1) * 4 + 3;
            tx_lut[static_cast<size_t>(x)] = std::clamp(fx - static_cast<float>(x0), 0.0f, 1.0f);
        }
        for (int y = 0; y < out_img.height; ++y) {
            const float fy = (static_cast<float>(y) + 0.5f) * sy_scale - 0.5f;
            const int y0 = std::clamp(static_cast<int>(std::floor(fy)), 0, src.height - 1);
            const int y1 = std::min(y0 + 1, src.height - 1);
            const float ty = std::clamp(fy - static_cast<float>(y0), 0.0f, 1.0f);
            const uint8_t* row0 = src.pixels.data() + static_cast<size_t>(y0) * static_cast<size_t>(src.width) * 4;
            const uint8_t* row1 = src.pixels.data() + static_cast<size_t>(y1) * static_cast<size_t>(src.width) * 4;
            uint8_t* dst_alpha = out_img.pixels.data() + static_cast<size_t>(y) * static_cast<size_t>(out_img.width) * 4 + 3;
            for (int x = 0; x < out_img.width; ++x, dst_alpha += 4) {
                const int o0 = x0_lut[static_cast<size_t>(x)];
                const int o1 = x1_lut[static_cast<size_t>(x)];
                const float tx = tx_lut[static_cast<size_t>(x)];
                const float a00 = static_cast<float>(row0[o0]);
                const float a10 = static_cast<float>(row0[o1]);
                const float a01 = static_cast<float>(row1[o0]);
                const float a11 = static_cast<float>(row1[o1]);
                const float top = a00 + (a10 - a00) * tx;
                const float bot = a01 + (a11 - a01) * tx;
                *dst_alpha = static_cast<uint8_t>(std::clamp(top + (bot - top) * ty, 0.0f, 255.0f) + 0.5f);
            }
        }
    }

    out_net_scale = net_scale;
    return true;
}
#endif

} // namespace

void init_ncnn_runtime() {
#ifdef PURESCALE_ENABLE_NCNN
    std::lock_guard<std::mutex> lock(g_net_mutex);
    ensure_gpu_initialized_locked();
#endif
}

int get_ncnn_gpu_count() {
#ifdef PURESCALE_ENABLE_NCNN
    std::lock_guard<std::mutex> lock(g_net_mutex);
    ensure_gpu_initialized_locked();
    return g_gpu_count;
#else
    return 0;
#endif
}

int get_ncnn_gpu_count_if_initialized() {
#ifdef PURESCALE_ENABLE_NCNN
    return g_gpu_initialized.load(std::memory_order_acquire) ? g_gpu_count : -1;
#else
    return 0;
#endif
}

std::string get_last_vk_benchmark_detail() {
#ifdef PURESCALE_ENABLE_NCNN
    std::lock_guard<std::mutex> lock(g_net_mutex);
    return g_last_vk_benchmark_detail;
#else
    return {};
#endif
}

void clear_ncnn_cache() {
#ifdef PURESCALE_ENABLE_NCNN
    std::lock_guard<std::mutex> lock(g_net_mutex);
    clear_cached_net_locked();
#endif
}

bool has_model_available(
    const std::string& model_id,
    const std::string& models_dir,
#ifdef __ANDROID__
    AAssetManager* asset_mgr
#else
    void* asset_mgr
#endif
) {
#ifdef PURESCALE_ENABLE_NCNN
    if (!is_safe_model_id(model_id)) return false;
    namespace fs = std::filesystem;
    if (!models_dir.empty()) {
        std::error_code ec;
        const fs::path p_param = fs::path(models_dir) / (model_id + ".param");
        const fs::path p_bin = fs::path(models_dir) / (model_id + ".bin");
        if (fs::is_regular_file(p_param, ec) && !ec &&
            fs::is_regular_file(p_bin, ec) && !ec &&
            fs::file_size(p_param, ec) >= 8 && !ec &&
            fs::file_size(p_bin, ec) >= 1024 && !ec) {
            return true;
        }
    }
#ifdef __ANDROID__
    return asset_exists(asset_mgr, "models/" + model_id + ".param") &&
           asset_exists(asset_mgr, "models/" + resolve_bundled_bin_id(model_id) + ".bin");
#else
    (void)asset_mgr;
    return false;
#endif
#else
    (void)model_id;
    (void)models_dir;
    (void)asset_mgr;
    return false;
#endif
}

NcnnBenchmarkResult run_ncnn_benchmark(
    const std::string& model_id,
    const std::string& models_dir,
#ifdef __ANDROID__
    AAssetManager* asset_mgr
#else
    void* asset_mgr
#endif
) {
    NcnnBenchmarkResult res{};
#ifndef PURESCALE_ENABLE_NCNN
    (void)model_id;
    (void)models_dir;
    (void)asset_mgr;
    return res;
#else
    // Use 256x256 for light models (matches real mobile tiles so dispatch overhead does not skew toward CPU)
    // and 128x128 for heavy graphs (both divisible by 1..64) to avoid watchdog timeouts during benchmarking.
    const bool heavy_bench_graph = is_heavy_rrdb_model(model_id) || model_id == "winky_v2_detailed";
    const int kDim = heavy_bench_graph ? 128 : 256;
    constexpr int kRuns = 3;
    std::vector<uint8_t> rgb_patch(static_cast<size_t>(kDim) * kDim * 3);
    for (int y = 0; y < kDim; ++y) {
        for (int x = 0; x < kDim; ++x) {
            const size_t o = (static_cast<size_t>(y) * kDim + x) * 3;
            const int stripe = ((x / 8) + (y / 8)) & 1 ? 48 : 0;
            const int diag = ((x ^ y) * 255) / kDim;
            rgb_patch[o] = static_cast<uint8_t>(std::clamp((x * 255) / kDim + stripe, 0, 255));
            rgb_patch[o + 1] = static_cast<uint8_t>(std::clamp((y * 255) / kDim + (stripe / 2), 0, 255));
            rgb_patch[o + 2] = static_cast<uint8_t>(std::clamp(diag, 0, 255));
        }
    }

    std::lock_guard<std::mutex> lock(g_net_mutex);
    clear_cached_net_locked();

    ncnn::Mat cpu_ref{};

    // 1. CPU benchmark (model loaded outside timing; symmetric warmup + 3 timed runs).
    const int kWarmups = heavy_bench_graph ? 1 : 2;
    {
        ncnn::Net cpu_net;
        configure_net_options(cpu_net, /*use_vulkan=*/false, /*allow_fp16_storage=*/false, /*allow_winograd=*/true);

        if (load_net_weights(cpu_net, model_id, models_dir, asset_mgr)) {
            const auto in_names = cpu_net.input_names();
            const auto out_names = cpu_net.output_names();
            if (!in_names.empty() && !out_names.empty()) {
                res.used_ncnn = true;
                double dummy_ms = 0.0;
                bool warm_ok = run_benchmark_pass(cpu_net, rgb_patch, kDim, kDim, in_names.front(), out_names.front(), cpu_ref, dummy_ms);
                for (int w = 1; warm_ok && w < kWarmups; ++w) {
                    ncnn::Mat warm_tmp{};
                    warm_ok = run_benchmark_pass(cpu_net, rgb_patch, kDim, kDim, in_names.front(), out_names.front(), warm_tmp, dummy_ms);
                }
                if (warm_ok) {
                    std::vector<double> samples;
                    samples.reserve(kRuns);
                    bool ok = true;
                    for (int r = 0; r < kRuns; ++r) {
                        ncnn::Mat tmp{};
                        double ms = 0.0;
                        if (!run_benchmark_pass(cpu_net, rgb_patch, kDim, kDim, in_names.front(), out_names.front(), tmp, ms)) {
                            ok = false;
                            break;
                        }
                        samples.push_back(ms);
                    }
                    if (ok && samples.size() == kRuns) {
                        std::sort(samples.begin(), samples.end());
                        res.cpu_min_ms = static_cast<float>(samples.front());
                        res.cpu_median_ms = static_cast<float>(samples[kRuns / 2]);
                        res.cpu_max_ms = static_cast<float>(samples.back());
                    }
                }
            }
        }
    }

    if (!res.used_ncnn || res.cpu_median_ms <= 0.0f) {
        return res;
    }

    // 2. Hardware Vulkan GPU benchmark (skips software adapters type == 3).
    ensure_gpu_initialized_locked();
    const bool has_hw_gpu = (g_gpu_count > 0 && g_hw_gpu_index >= 0);
    if (has_hw_gpu) {
        g_last_vk_benchmark_detail.clear();
        res.gpu_device_name = g_hw_gpu_name;
        auto try_gpu_benchmark = [&](const VkProfile& prof, bool& out_accuracy_fail, float& out_min, float& out_med, float& out_max, float& out_diff) -> bool {
            out_accuracy_fail = false;
            out_min = -1.0f;
            out_med = -1.0f;
            out_max = -1.0f;
            out_diff = -1.0f;
            if (g_gpu_count <= 0 || g_hw_gpu_index < 0) return false;
            ncnn::Net gpu_net;
            configure_net_options(
                gpu_net,
                /*use_vulkan=*/true,
                prof.fp16_storage,
                prof.allow_winograd,
                prof.allow_packing,
                prof.lightmode,
                prof.allow_local_memory,
                prof.fp16_arithmetic
            );
            if (!load_net_weights(gpu_net, model_id, models_dir, asset_mgr)) return false;
            const auto in_names = gpu_net.input_names();
            const auto out_names = gpu_net.output_names();
            if (in_names.empty() || out_names.empty()) return false;

            VkTileAllocGuard vk_alloc(gpu_net);
            ncnn::Mat gpu_ref{};
            double dummy_ms = 0.0;
            // Warmup 1 compiles Vulkan SPIR-V shaders; warmup 2 ramps mobile GPU DVFS clocks out of idle.
            if (!run_benchmark_pass(gpu_net, rgb_patch, kDim, kDim, in_names.front(), out_names.front(), gpu_ref, dummy_ms, vk_alloc.blob_alloc, vk_alloc.staging_alloc)) {
                if (!run_benchmark_pass(gpu_net, rgb_patch, kDim, kDim, in_names.front(), out_names.front(), gpu_ref, dummy_ms, vk_alloc.blob_alloc, vk_alloc.staging_alloc)) {
                    return false;
                }
            }
            float worst_diff = compute_mat_mean_abs_diff_255(cpu_ref, gpu_ref);
            out_diff = worst_diff;
            // FP16 Vulkan typically differs by < 2/255 from CPU; 10/255 avoids Winograd FP16 false fails while catching corruption.
            if (worst_diff < 0.0f || worst_diff > 10.0f) {
                out_accuracy_fail = true;
                PS_LOGW("Benchmark profile rejected (accuracy diff=%.2f) model=%s profile=%s",
                        worst_diff, model_id.c_str(), prof.name);
                return false;
            }
            for (int w = 1; w < kWarmups; ++w) {
                ncnn::Mat warm_tmp{};
                if (!run_benchmark_pass(gpu_net, rgb_patch, kDim, kDim, in_names.front(), out_names.front(), warm_tmp, dummy_ms, vk_alloc.blob_alloc, vk_alloc.staging_alloc)) {
                    return false;
                }
                const float warm_diff = compute_mat_mean_abs_diff_255(cpu_ref, warm_tmp);
                worst_diff = std::max(worst_diff, warm_diff);
                out_diff = worst_diff;
                if (warm_diff < 0.0f || warm_diff > 10.0f) {
                    out_accuracy_fail = true;
                    PS_LOGW("Benchmark profile rejected on warmup %d (diff=%.2f) model=%s profile=%s",
                            w + 1, warm_diff, model_id.c_str(), prof.name);
                    return false;
                }
            }

            std::vector<double> samples;
            samples.reserve(kRuns);
            for (int r = 0; r < kRuns; ++r) {
                ncnn::Mat tmp{};
                double ms = 0.0;
                if (!run_benchmark_pass(gpu_net, rgb_patch, kDim, kDim, in_names.front(), out_names.front(), tmp, ms, vk_alloc.blob_alloc, vk_alloc.staging_alloc)) {
                    return false;
                }
                // Verify every repeated pass to catch alternating parity/buffer-reuse corruption.
                const float run_diff = compute_mat_mean_abs_diff_255(cpu_ref, tmp);
                worst_diff = std::max(worst_diff, run_diff);
                out_diff = worst_diff;
                if (run_diff < 0.0f || run_diff > 10.0f) {
                    out_accuracy_fail = true;
                    PS_LOGW("Benchmark profile rejected on pass %d (diff=%.2f) model=%s profile=%s",
                            r + 1, run_diff, model_id.c_str(), prof.name);
                    return false;
                }
                samples.push_back(ms);
            }
            std::sort(samples.begin(), samples.end());
            out_min = static_cast<float>(samples.front());
            out_med = static_cast<float>(samples[kRuns / 2]);
            out_max = static_cast<float>(samples.back());
            return true;
        };

        const bool default_winograd =
            !is_heavy_rrdb_model(model_id) && model_id != "winky_v2_detailed";
        const bool allow_fp16_arith = !is_heavy_rrdb_model(model_id);
        const std::vector<VkProfile> ladder = build_vk_profile_ladder(default_winograd, allow_fp16_arith);
        bool gpu_ok = false;
        VkProfile best_prof{};
        bool has_best = false;
        const char* last_failed_name = nullptr;
        float last_failed_diff = -1.0f;
        bool last_failed_was_acc = false;
        int fp16a_rungs_in_ladder = 0;
        int fp16_rungs_in_ladder = 0;
        int fp32_pack_rungs_in_ladder = 0;
        for (const VkProfile& p : ladder) {
            if (p.fp16_arithmetic) ++fp16a_rungs_in_ladder;
            else if (p.fp16_storage) ++fp16_rungs_in_ladder;
            else if (p.allow_packing) ++fp32_pack_rungs_in_ladder;
        }
        int fp16a_acc_fails = 0;
        int fp16_acc_fails = 0;
        int fp32_pack_acc_fails = 0;
        bool fp16a_passed = false;
        bool fp16_passed = false;
        bool pack_passed = false;
        bool tested_fp16_noarith_probe = false;
        bool tested_fp16_nolm_probe = false;

        for (size_t i = 0; i < ladder.size(); ++i) {
            const VkProfile& prof = ladder[i];
            if (has_best) {
                const bool same_tier_variant =
                    prof.fp16_storage == best_prof.fp16_storage &&
                    prof.fp16_arithmetic == best_prof.fp16_arithmetic &&
                    prof.allow_packing == best_prof.allow_packing &&
                    prof.lightmode == best_prof.lightmode &&
                    (prof.allow_winograd != best_prof.allow_winograd ||
                     prof.allow_local_memory != best_prof.allow_local_memory);
                const bool gpu_already_fast = res.gpu_median_ms < res.cpu_median_ms * 0.90f;
                if (gpu_already_fast) {
                    // Already beating CPU: finish comparing Winograd/local-memory siblings in this tier only.
                    if (!same_tier_variant) break;
                } else {
                    // GPU is unexpectedly trailing CPU: probe one FP16 (no fp16a) and one no-lightmode
                    // rung to catch Qualcomm/Mali shader compiler stalls without testing every duplicate.
                    const bool fp16_noarith_probe =
                        !tested_fp16_noarith_probe &&
                        best_prof.fp16_arithmetic &&
                        prof.fp16_storage && !prof.fp16_arithmetic &&
                        prof.allow_packing && prof.lightmode && !prof.allow_winograd;
                    const bool fp16_nolm_probe =
                        !tested_fp16_nolm_probe &&
                        best_prof.fp16_storage && best_prof.lightmode &&
                        prof.fp16_storage && !prof.fp16_arithmetic &&
                        prof.allow_packing && !prof.lightmode;
                    if (!same_tier_variant && !fp16_noarith_probe && !fp16_nolm_probe) {
                        if (!prof.fp16_storage || !prof.allow_packing) break;
                        continue;
                    }
                    if (fp16_noarith_probe) tested_fp16_noarith_probe = true;
                    if (fp16_nolm_probe) tested_fp16_nolm_probe = true;
                }
            }
            bool acc_fail = false;
            float p_min = -1.0f, p_med = -1.0f, p_max = -1.0f, p_diff = -1.0f;
            bool ok = try_gpu_benchmark(prof, acc_fail, p_min, p_med, p_max, p_diff);
            if (!ok && !acc_fail && i == 0 && !has_best) {
                // Recover VkInstance once if the primary profile hit a transient VK_ERROR_DEVICE_LOST.
                recover_gpu_instance_locked();
                ok = try_gpu_benchmark(prof, acc_fail, p_min, p_med, p_max, p_diff);
            }
            if (ok) {
                if (prof.fp16_arithmetic) fp16a_passed = true;
                else if (prof.fp16_storage) fp16_passed = true;
                if (prof.allow_packing) pack_passed = true;
                PS_LOGI("Benchmark verified GPU profile model=%s profile=%s dim=%d wino=%d lmem=%d fp16a=%d lm=%d median=%.1fms diff=%.2f",
                        model_id.c_str(), prof.name, kDim,
                        prof.allow_winograd ? 1 : 0, prof.allow_local_memory ? 1 : 0,
                        prof.fp16_arithmetic ? 1 : 0, prof.lightmode ? 1 : 0,
                        p_med, p_diff);
                if (!has_best || p_med < res.gpu_median_ms) {
                    has_best = true;
                    best_prof = prof;
                    res.gpu_verified = true;
                    res.gpu_profile_name = prof.name;
                    res.gpu_min_ms = p_min;
                    res.gpu_median_ms = p_med;
                    res.gpu_max_ms = p_max;
                    res.gpu_mean_abs_diff = p_diff;
                }
                gpu_ok = true;
                continue;
            }
            last_failed_name = prof.name;
            last_failed_was_acc = acc_fail;
            if (p_diff >= 0.0f) {
                last_failed_diff = p_diff;
            }
            if (!has_best && p_diff >= 0.0f) {
                res.gpu_mean_abs_diff = p_diff;
            }
            if (acc_fail) {
                if (prof.fp16_arithmetic) ++fp16a_acc_fails;
                else if (prof.fp16_storage) ++fp16_acc_fails;
                else if (prof.allow_packing) ++fp32_pack_acc_fails;
            } else if (!has_best && i + 1 < ladder.size()) {
                recover_gpu_instance_locked();
            }
        }
        if (has_best) {
            g_verified_vk_profiles[model_id] = best_prof;
            g_has_verified_default_vk_profile = true;
            g_verified_default_vk_profile = best_prof;
            std::string fallback_note;
            if (!best_prof.fp16_storage) {
                if (g_hw_gpu_force_safe_vulkan) {
                    fallback_note = "safe_flag";
                } else if (g_hw_gpu_avoid_fp16) {
                    fallback_note = "no_fp16";
                } else if (last_failed_name != nullptr) {
                    char nbuf[96];
                    if (last_failed_was_acc && last_failed_diff >= 0.0f) {
                        std::snprintf(nbuf, sizeof(nbuf), "acc %.1f", last_failed_diff);
                    } else {
                        std::snprintf(nbuf, sizeof(nbuf), "err %s", last_failed_name);
                    }
                    fallback_note = nbuf;
                }
            }
            g_last_vk_benchmark_detail = format_vk_benchmark_detail(
                res.gpu_device_name, best_prof.name, res.gpu_mean_abs_diff, true, fallback_note);
            PS_LOGI("Benchmark selected GPU profile model=%s profile=%s median=%.1fms diff=%.2f note=%s",
                    model_id.c_str(), best_prof.name, res.gpu_median_ms, res.gpu_mean_abs_diff,
                    fallback_note.c_str());
        } else {
            g_last_vk_benchmark_detail = format_vk_benchmark_detail(
                res.gpu_device_name, last_failed_name, last_failed_diff, false);
        }
        // Only disable a tier globally when every rung in that tier genuinely failed accuracy checks.
        if (gpu_ok && !fp16a_passed && fp16a_rungs_in_ladder > 0 && fp16a_acc_fails == fp16a_rungs_in_ladder) {
            g_learned_avoid_fp16_arith = true;
            PS_LOGW("GPU %s failed FP16 arithmetic accuracy checks; using FP32 arithmetic with FP16 storage",
                    g_hw_gpu_name.c_str());
        }
        if (gpu_ok && !fp16a_passed && !fp16_passed && fp16_rungs_in_ladder > 0 && fp16_acc_fails == fp16_rungs_in_ladder) {
            g_learned_avoid_fp16 = true;
            PS_LOGW("GPU %s failed all FP16 accuracy checks; skipping FP16 on future runs",
                    g_hw_gpu_name.c_str());
        }
        if (gpu_ok && !pack_passed && fp32_pack_rungs_in_ladder > 0 && fp32_pack_acc_fails == fp32_pack_rungs_in_ladder) {
            g_learned_avoid_packing = true;
            PS_LOGW("GPU %s failed all packed FP32 accuracy checks; skipping packing on future runs",
                    g_hw_gpu_name.c_str());
        }
        (void)gpu_ok;
    } else {
        g_last_vk_benchmark_detail.clear();
    }

    if (res.gpu_verified && res.gpu_median_ms > 0.0f) {
        // Require a clear >5% win for GPU to avoid flip-flopping on driver jitter/ties.
        res.faster_code = (res.gpu_median_ms < res.cpu_median_ms * 0.95f) ? 2 : 1;
    } else if (has_hw_gpu) {
        res.faster_code = 3;
    } else {
        res.faster_code = 0;
    }
    PS_LOGI("Benchmark result model=%s gpu=%s profile=%s dim=%d cpu=%.1fms gpu=%.1fms diff=%.2f verified=%d faster=%d",
            model_id.c_str(), res.gpu_device_name.c_str(), res.gpu_profile_name.c_str(), kDim,
            res.cpu_median_ms, res.gpu_median_ms, res.gpu_mean_abs_diff,
            res.gpu_verified ? 1 : 0, res.faster_code);
    return res;
#endif
}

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
) {
    NcnnUpscaleResult result{};
#ifndef PURESCALE_ENABLE_NCNN
    (void)src;
    (void)cfg;
    (void)asset_mgr;
    (void)cancel_flag;
    (void)on_progress;
    result.error = "ncnn runtime not linked";
    return result;
#else
    if (src.width <= 0 || src.height <= 0 || src.pixels.empty()) {
        result.error = "Empty input image";
        return result;
    }
    const size_t src_w = static_cast<size_t>(src.width);
    const size_t src_h = static_cast<size_t>(src.height);
    if (src_w > (std::numeric_limits<size_t>::max() / 4) / src_h ||
        src.pixels.size() < src_w * src_h * 4) {
        result.error = "Invalid input image buffer";
        return result;
    }

    std::lock_guard<std::mutex> lock(g_net_mutex);
    const bool probe_gpu = (cfg.backend == BackendMode::Gpu);
    if (probe_gpu) {
        ensure_gpu_initialized_locked();
    }
    const bool want_gpu = probe_gpu && g_gpu_count > 0 && g_hw_gpu_index >= 0;
    const bool is_compact_srvgg =
        cfg.model_id == "compact_c3" ||
        cfg.model_id == "compact_c3_x3" ||
        cfg.model_id == "parimg_compact_2x" ||
        cfg.model_id == "nomos_uni_2x" ||
        cfg.model_id == "nomos_uni_otf_2x" ||
        cfg.model_id == "general_v3" ||
        cfg.model_id == "general_v3_x3" ||
        cfg.model_id == "general_wdn_v3" ||
        cfg.model_id == "clear_reality_v1" ||
        cfg.model_id == "clear_reality_v1_x3" ||
        cfg.model_id == "anime_video_v3" ||
        cfg.model_id == "anime_video_v3_x2" ||
        cfg.model_id == "anime_video_v3_x3" ||
        cfg.model_id == "illustrationjanai_span";
    const bool is_cugan_unet =
        cfg.model_id == "realcugan_manga" ||
        cfg.model_id == "realcugan_pro_3x_nodenoise" ||
        cfg.model_id == "realcugan_pro_3x_denoise" ||
        cfg.model_id == "realcugan_pro_3x_conservative";
    const bool is_reorg_esrgan =
        cfg.model_id == "mangajanai";
    const bool is_mid_rrdb =
        cfg.model_id == "x4plus_anime";
    const bool is_winky_fast =
        cfg.model_id == "winky_v2_fast";
    const bool is_winky_detailed =
        cfg.model_id == "winky_v2_detailed";
    // Remacri ships as an unfused 1370-layer graph (371 extra ReLU dispatches vs fused 999-layer RRDBs).
    const bool is_unfused_rrdb =
        cfg.model_id == "remacri";

    int final_w = src.width;
    int final_h = src.height;
    compute_output_size(
        src.width,
        src.height,
        cfg.target_scale,
        cfg.max_output_dim,
        final_w,
        final_h,
        cfg.max_output_pixels
    );

    // Pre-scale oversized 3x/4x inputs to match the output MP/dimension budget before running heavy tiling.
    RgbaImage prescaled_src{};
    const RgbaImage* active_src = &src;
    if (cfg.target_scale >= 3 && cfg.net_scale_hint >= 3) {
        const int pre_w = std::min(src.width, std::max(64, (final_w + cfg.net_scale_hint - 1) / cfg.net_scale_hint));
        const int pre_h = std::min(src.height, std::max(64, (final_h + cfg.net_scale_hint - 1) / cfg.net_scale_hint));
        if (pre_w + 64 < src.width || pre_h + 64 < src.height) {
            resample_lanczos3(src, prescaled_src, pre_w, pre_h, 0.0f, cancel_flag);
            const size_t pw_sz = prescaled_src.width > 0 ? static_cast<size_t>(prescaled_src.width) : 0;
            const size_t ph_sz = prescaled_src.height > 0 ? static_cast<size_t>(prescaled_src.height) : 0;
            if (is_cancelled(cancel_flag) || pw_sz == 0 || ph_sz == 0 ||
                pw_sz > (std::numeric_limits<size_t>::max() / 4) / ph_sz ||
                prescaled_src.pixels.size() < pw_sz * ph_sz * 4) {
                return result;
            }
            active_src = &prescaled_src;
        }
    }

    const bool heavy_rrdb = is_heavy_rrdb_model(cfg.model_id);
    const bool heavy_4x_rrdb = heavy_rrdb && !is_reorg_esrgan && !is_mid_rrdb;

    auto resolve_tile_size = [&](bool use_vulkan, bool eff_fp16, int tile_override) -> int {
        if (tile_override > 0) return tile_override;
        if (!use_vulkan) {
            const SocTier cpu_tier = detect_cpu_tier();
            if (is_compact_srvgg) {
                return (cpu_tier == SocTier::High) ? 320 : ((cpu_tier == SocTier::Mid) ? 256 : 192);
            }
            if (is_reorg_esrgan) {
                return (cpu_tier == SocTier::High) ? 256 : ((cpu_tier == SocTier::Mid) ? 224 : 160);
            }
            if (is_cugan_unet || is_winky_fast) {
                return (cpu_tier == SocTier::High) ? 240 : ((cpu_tier == SocTier::Mid) ? 208 : 160);
            }
            if (is_unfused_rrdb) {
                return (cpu_tier == SocTier::High) ? 160 : ((cpu_tier == SocTier::Mid) ? 144 : 112);
            }
            // x4plus_anime, winky_v2_detailed, and fused 23-block RRDBs: larger tiles on flagship big-core CPUs reduce border overhead.
            return (cpu_tier == SocTier::High) ? 192 : ((cpu_tier == SocTier::Mid) ? 160 : 128);
        }

        const bool is_adreno_or_xclipse =
            (g_hw_gpu_vendor == GpuVendor::Adreno || g_hw_gpu_vendor == GpuVendor::Xclipse);
        const bool is_mali = (g_hw_gpu_vendor == GpuVendor::Mali);
        const SocTier gpu_tier = g_hw_gpu_tier;
        if (!eff_fp16) {
            if (is_compact_srvgg) return (gpu_tier == SocTier::High) ? 224 : 192;
            if (is_cugan_unet || is_winky_fast) return (gpu_tier == SocTier::High) ? 160 : 144;
            if (is_mid_rrdb || is_winky_detailed) return (gpu_tier == SocTier::High) ? 96 : 80;
            if (is_reorg_esrgan) return 80;
            if (is_unfused_rrdb) return 64;
            return (gpu_tier == SocTier::High) ? 72 : 64;
        }
        if (is_compact_srvgg) {
            if (is_adreno_or_xclipse) return (gpu_tier == SocTier::High) ? 384 : ((gpu_tier == SocTier::Mid) ? 320 : 256);
            if (is_mali) return (gpu_tier == SocTier::High) ? 320 : ((gpu_tier == SocTier::Mid) ? 288 : 224);
            return (gpu_tier == SocTier::High) ? 320 : 256;
        }
        if (is_cugan_unet || is_winky_fast) {
            if (is_adreno_or_xclipse) return (gpu_tier == SocTier::High) ? 256 : ((gpu_tier == SocTier::Mid) ? 224 : 192);
            if (is_mali) return (gpu_tier == SocTier::High) ? 224 : ((gpu_tier == SocTier::Mid) ? 192 : 160);
            return (gpu_tier == SocTier::High) ? 224 : 192;
        }
        // Keep single VkQueueSubmit safely under mobile watchdog timeouts on heavier RRDB and 20-block Winky graphs.
        if (is_mid_rrdb || is_winky_detailed) {
            if (is_adreno_or_xclipse) return (gpu_tier == SocTier::High) ? 160 : ((gpu_tier == SocTier::Mid) ? 128 : 96);
            if (is_mali) return (gpu_tier == SocTier::High) ? 128 : ((gpu_tier == SocTier::Mid) ? 112 : 88);
            return 112;
        }
        if (is_reorg_esrgan) {
            if (is_adreno_or_xclipse) return (gpu_tier == SocTier::High) ? 160 : ((gpu_tier == SocTier::Mid) ? 128 : 96);
            if (is_mali) return (gpu_tier == SocTier::High) ? 128 : ((gpu_tier == SocTier::Mid) ? 112 : 80);
            return 112;
        }
        if (is_unfused_rrdb) {
            if (is_adreno_or_xclipse) return (gpu_tier == SocTier::High) ? 96 : ((gpu_tier == SocTier::Mid) ? 80 : 64);
            if (is_mali) return (gpu_tier == SocTier::High) ? 88 : ((gpu_tier == SocTier::Mid) ? 72 : 64);
            return 72;
        }
        // 23-block fused 4x RRDB: balanced between watchdog safety and fewer tile boundaries.
        if (is_adreno_or_xclipse) return (gpu_tier == SocTier::High) ? 112 : ((gpu_tier == SocTier::Mid) ? 96 : 72);
        if (is_mali) return (gpu_tier == SocTier::High) ? 96 : ((gpu_tier == SocTier::Mid) ? 80 : 64);
        return (gpu_tier == SocTier::High) ? 96 : 72;
    };

    const bool allow_fp16_arith = !heavy_rrdb;
    const bool skip_vk_winograd = heavy_rrdb || is_winky_detailed;
    int attempt_count = 0;
    const auto upscale_t0 = std::chrono::steady_clock::now();

    auto is_hard_corruption_err = [](const std::string& e) -> bool {
        return e.find("[non-finite]") != std::string::npos ||
               e.find("[flat ") != std::string::npos ||
               e.find("[collapse ") != std::string::npos ||
               e.find("[blackout ") != std::string::npos ||
               e.find("[blowout ") != std::string::npos ||
               e.find("[channel ") != std::string::npos ||
               e.find("[black_flood ") != std::string::npos ||
               e.find("[empty ") != std::string::npos;
    };

    auto try_backend = [&](
        bool use_vulkan,
        bool allow_fp16_storage,
        int tile_override,
        bool allow_packing = true,
        bool force_no_winograd = false,
        bool lightmode = true,
        bool request_local_memory = true,
        bool req_fp16_arithmetic = false,
        const char* profile_label = "cpu"
    ) -> bool {
        ++attempt_count;
        const bool eff_fp16 = use_vulkan && allow_fp16_storage &&
            !g_hw_gpu_avoid_fp16 && !g_learned_avoid_fp16;
        const bool eff_fp16_arith = eff_fp16 && allow_fp16_arith && req_fp16_arithmetic &&
            g_hw_gpu_support_fp16_arithmetic && !g_learned_avoid_fp16_arith;
        const bool allow_winograd = !force_no_winograd && (!use_vulkan || !skip_vk_winograd);
        const bool allow_local_memory = use_vulkan && lightmode && request_local_memory &&
            !g_hw_gpu_force_safe_vulkan && !g_hw_gpu_disable_local_memory;
        const bool cache_hit = g_cached_net.net &&
            g_cached_net.model_id == cfg.model_id &&
            g_cached_net.models_dir == cfg.models_dir &&
            g_cached_net.use_vulkan == use_vulkan &&
            g_cached_net.allow_fp16_storage == eff_fp16 &&
            g_cached_net.allow_fp16_arithmetic == eff_fp16_arith &&
            g_cached_net.allow_winograd == allow_winograd &&
            g_cached_net.allow_packing == allow_packing &&
            g_cached_net.lightmode == lightmode &&
            g_cached_net.allow_local_memory == allow_local_memory;

        const auto load_t0 = std::chrono::steady_clock::now();
        if (!cache_hit) {
            clear_cached_net_locked();
            auto candidate = std::make_unique<ncnn::Net>();
            configure_net_options(
                *candidate,
                use_vulkan,
                allow_fp16_storage,
                allow_winograd,
                allow_packing,
                lightmode,
                allow_local_memory,
                eff_fp16_arith
            );
            if (!load_net_weights(*candidate, cfg.model_id, cfg.models_dir, asset_mgr, &result.error)) {
                PS_LOGW("Weight load failed model=%s vulkan=%d: %s",
                        cfg.model_id.c_str(), use_vulkan ? 1 : 0, result.error.c_str());
                return false;
            }
            g_cached_net.net = std::move(candidate);
            g_cached_net.model_id = cfg.model_id;
            g_cached_net.models_dir = cfg.models_dir;
            g_cached_net.use_vulkan = use_vulkan;
            g_cached_net.allow_fp16_storage = eff_fp16;
            g_cached_net.allow_fp16_arithmetic = eff_fp16_arith;
            g_cached_net.allow_winograd = allow_winograd;
            g_cached_net.allow_packing = allow_packing;
            g_cached_net.lightmode = lightmode;
            g_cached_net.allow_local_memory = allow_local_memory;
        }
        const auto neural_t0 = std::chrono::steady_clock::now();

        int tile_size = resolve_tile_size(use_vulkan, eff_fp16, tile_override);
        // Cap compact SRVGG tile size under Vulkan Winograd so F(6,3) scratch buffers do not spill UMA bandwidth.
        if (use_vulkan && allow_winograd && is_compact_srvgg && tile_size > 256) {
            tile_size = 256;
        }
        RgbaImage net_out{};
        int net_scale = 1;
        if (!run_tiled_with_net(
                *g_cached_net.net,
                *active_src,
                tile_size,
                cfg.pre_padding,
                cfg.tile_alignment,
                cfg.net_scale_hint,
                cancel_flag,
                on_progress,
                net_out,
                net_scale,
                result.error
            )) {
            const double fail_ms = std::chrono::duration<double, std::milli>(
                std::chrono::steady_clock::now() - neural_t0).count();
            PS_LOGW("Backend failed model=%s profile=%s vulkan=%d fp16=%d fp16a=%d pack=%d wino=%d lm=%d lmem=%d tile=%d pad=%d ms=%.0f: %s",
                    cfg.model_id.c_str(), profile_label, use_vulkan ? 1 : 0, eff_fp16 ? 1 : 0,
                    eff_fp16_arith ? 1 : 0, allow_packing ? 1 : 0, allow_winograd ? 1 : 0,
                    lightmode ? 1 : 0, allow_local_memory ? 1 : 0, tile_size, cfg.pre_padding,
                    fail_ms, result.error.c_str());
            clear_cached_net_locked();
            return false;
        }
        const auto resample_t0 = std::chrono::steady_clock::now();

        if (net_out.width != final_w || net_out.height != final_h) {
            resample_lanczos3(net_out, result.image, final_w, final_h, 0.0f, cancel_flag);
            net_out.pixels.clear();
            net_out.pixels.shrink_to_fit();
        } else {
            result.image = std::move(net_out);
        }
        const auto done_t = std::chrono::steady_clock::now();
        result.net_scale = net_scale;
        result.used_vulkan = use_vulkan;
        result.success = !is_cancelled(cancel_flag) && !result.image.pixels.empty();
        if (!result.success) {
            clear_cached_net_locked();
        } else {
            const double load_ms = std::chrono::duration<double, std::milli>(neural_t0 - load_t0).count();
            const double neural_ms = std::chrono::duration<double, std::milli>(resample_t0 - neural_t0).count();
            const double resample_ms = std::chrono::duration<double, std::milli>(done_t - resample_t0).count();
            const double total_ms = std::chrono::duration<double, std::milli>(done_t - upscale_t0).count();
            PS_LOGI("Upscale done model=%s profile=%s %dx%d->%dx%d tile=%d hit=%d load=%.0fms neural=%.0fms resample=%.0fms total=%.0fms attempts=%d",
                    cfg.model_id.c_str(), profile_label, active_src->width, active_src->height,
                    final_w, final_h, tile_size, cache_hit ? 1 : 0,
                    load_ms, neural_ms, resample_ms, total_ms, attempt_count);
        }
        return result.success;
    };

    if (want_gpu) {
        std::vector<VkProfile> ladder = build_vk_profile_ladder(!skip_vk_winograd, allow_fp16_arith);
        bool has_cached = false;
        VkProfile cached_pref{};
        // Move the previously verified profile for this model (or the benchmark-winning default
        // tuning for this GPU) to the front so fast clean paths run immediately.
        const auto cached_it = g_verified_vk_profiles.find(cfg.model_id);
        if (cached_it != g_verified_vk_profiles.end()) {
            has_cached = true;
            cached_pref = cached_it->second;
            const auto found = std::find_if(ladder.begin(), ladder.end(), [&](const VkProfile& p) {
                return same_vk_profile(p, cached_pref);
            });
            if (found != ladder.end() && found != ladder.begin()) {
                VkProfile chosen = *found;
                ladder.erase(found);
                ladder.insert(ladder.begin(), chosen);
            }
        } else if (g_has_verified_default_vk_profile) {
            const VkProfile& def = g_verified_default_vk_profile;
            auto found = std::find_if(ladder.begin(), ladder.end(), [&](const VkProfile& p) {
                return same_vk_profile(p, def);
            });
            if (found == ladder.end()) {
                // For heavy RRDB / non-Winograd graphs, inherit lightmode and local-memory tuning.
                found = std::find_if(ladder.begin(), ladder.end(), [&](const VkProfile& p) {
                    return p.fp16_storage == def.fp16_storage &&
                           p.allow_packing == def.allow_packing &&
                           p.lightmode == def.lightmode &&
                           p.allow_local_memory == def.allow_local_memory;
                });
            }
            if (found != ladder.end() && found != ladder.begin()) {
                VkProfile chosen = *found;
                ladder.erase(found);
                ladder.insert(ladder.begin(), chosen);
            }
        }

        int fp16a_rungs_in_ladder = 0;
        int fp16_rungs_in_ladder = 0;
        int fp32_pack_rungs_in_ladder = 0;
        for (const VkProfile& p : ladder) {
            if (p.fp16_arithmetic) ++fp16a_rungs_in_ladder;
            else if (p.fp16_storage) ++fp16_rungs_in_ladder;
            else if (p.allow_packing) ++fp32_pack_rungs_in_ladder;
        }
        int fp16a_hard_fails = 0;
        int fp16_hard_fails = 0;
        int fp32_pack_hard_fails = 0;
        bool any_val_err = false;
        bool any_non_val_fail = false;
        bool tried_step_down_fp16 = false;
        bool tried_step_down_fp32 = false;

        auto record_verified_profile = [&](const VkProfile& prof) {
            // Avoid permanently pinning a slower profile solely due to a transient OOM/timeout on one image.
            if (!any_non_val_fail || any_val_err) {
                g_verified_vk_profiles[cfg.model_id] = prof;
            }
            // Only learn global disables from unambiguous hard corruption so a single edge-aligned seam
            // heuristic failure cannot permanently poison the entire process to unpacked FP32.
            if (!prof.fp16_arithmetic && fp16a_rungs_in_ladder > 0 && fp16a_hard_fails == fp16a_rungs_in_ladder) {
                g_learned_avoid_fp16_arith = true;
                PS_LOGW("GPU %s failed all FP16 arithmetic rungs with hard corruption; disabling FP16 arithmetic",
                        g_hw_gpu_name.c_str());
            }
            if (!prof.fp16_storage && fp16_rungs_in_ladder > 0 && fp16_hard_fails == fp16_rungs_in_ladder) {
                g_learned_avoid_fp16 = true;
                PS_LOGW("GPU %s failed all FP16 validation rungs with hard corruption; skipping FP16 on future runs",
                        g_hw_gpu_name.c_str());
            }
            if (!prof.allow_packing && fp32_pack_rungs_in_ladder > 0 && fp32_pack_hard_fails == fp32_pack_rungs_in_ladder) {
                g_learned_avoid_packing = true;
                PS_LOGW("GPU %s failed all packed FP32 validation rungs with hard corruption; skipping packing on future runs",
                        g_hw_gpu_name.c_str());
            }
        };

        for (size_t i = 0; i < ladder.size(); ++i) {
            if (g_gpu_count <= 0 || g_hw_gpu_index < 0) break;
            const VkProfile& prof = ladder[i];

            const int primary_tile = resolve_tile_size(/*use_vulkan=*/true, prof.fp16_storage, 0);
            if (try_backend(
                    true,
                    prof.fp16_storage,
                    primary_tile,
                    prof.allow_packing,
                    !prof.allow_winograd,
                    prof.lightmode,
                    prof.allow_local_memory,
                    prof.fp16_arithmetic,
                    prof.name
                )) {
                record_verified_profile(prof);
                return result;
            }

            if (is_cancelled(cancel_flag)) {
                recover_gpu_instance_locked();
                return result;
            }

            const bool is_val_err = (result.error.find("failed validation") != std::string::npos);
            if (is_val_err) {
                any_val_err = true;
                const bool is_hard = is_hard_corruption_err(result.error);
                if (is_hard && has_cached && same_vk_profile(prof, cached_pref)) {
                    g_verified_vk_profiles.erase(cfg.model_id);
                    has_cached = false;
                }
                if (is_hard) {
                    if (prof.fp16_arithmetic) ++fp16a_hard_fails;
                    else if (prof.fp16_storage) ++fp16_hard_fails;
                    else if (prof.allow_packing) ++fp32_pack_hard_fails;
                }
                // Skip stepping down tile size on corruption since the shader configuration will repeat it.
                continue;
            }
            any_non_val_fail = true;

            // Rebuild Vulkan device after timeout/OOM and try a smaller tile once per precision tier.
            recover_gpu_instance_locked();
            if (g_gpu_count <= 0 || g_hw_gpu_index < 0) break;

            const bool can_step_down = prof.fp16_storage ? !tried_step_down_fp16 : !tried_step_down_fp32;
            if (can_step_down) {
                const int step_down_tile = is_unfused_rrdb
                    ? 64
                    : (heavy_4x_rrdb
                        ? 72
                        : ((is_reorg_esrgan || is_mid_rrdb || is_winky_detailed)
                            ? (prof.fp16_storage ? 80 : 64)
                            : std::max(96, primary_tile / 2)));
                if (step_down_tile < primary_tile) {
                    if (prof.fp16_storage) tried_step_down_fp16 = true;
                    else tried_step_down_fp32 = true;
                    if (try_backend(
                            true,
                            prof.fp16_storage,
                            step_down_tile,
                            prof.allow_packing,
                            !prof.allow_winograd,
                            prof.lightmode,
                            prof.allow_local_memory,
                            prof.fp16_arithmetic,
                            prof.name
                        )) {
                        record_verified_profile(prof);
                        return result;
                    }
                    if (is_cancelled(cancel_flag)) {
                        recover_gpu_instance_locked();
                        return result;
                    }
                    const bool step_val_err = (result.error.find("failed validation") != std::string::npos);
                    if (step_val_err) {
                        any_val_err = true;
                        const bool step_hard = is_hard_corruption_err(result.error);
                        if (step_hard && has_cached && same_vk_profile(prof, cached_pref)) {
                            g_verified_vk_profiles.erase(cfg.model_id);
                            has_cached = false;
                        }
                        if (step_hard) {
                            if (prof.fp16_arithmetic) ++fp16a_hard_fails;
                            else if (prof.fp16_storage) ++fp16_hard_fails;
                            else if (prof.allow_packing) ++fp32_pack_hard_fails;
                        }
                    } else {
                        recover_gpu_instance_locked();
                    }
                }
            }
        }
        PS_LOGW("Falling back to CPU for model=%s after Vulkan retries failed", cfg.model_id.c_str());
    }
    if (!try_backend(false, false, 0, /*allow_packing=*/true, /*force_no_winograd=*/false, /*lightmode=*/true, /*request_local_memory=*/false, /*req_fp16_arithmetic=*/false, "cpu")) {
        if (!is_cancelled(cancel_flag)) {
            constexpr int safe_cpu_tile = 128;
            PS_LOGW("Retrying CPU backend safely model=%s tile=%d (pack=0 wino=0) after: %s",
                    cfg.model_id.c_str(), safe_cpu_tile, result.error.c_str());
            if (!try_backend(false, false, safe_cpu_tile, /*allow_packing=*/false, /*force_no_winograd=*/true, /*lightmode=*/true, /*request_local_memory=*/false, /*req_fp16_arithmetic=*/false, "cpu_safe")) {
                PS_LOGW("CPU backend failed model=%s: %s", cfg.model_id.c_str(), result.error.c_str());
            }
        }
    }
    return result;
#endif
}

} // namespace purescale
