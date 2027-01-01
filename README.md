# PureScale

![Min SDK](https://img.shields.io/badge/API-26%2B-0C584F?style=flat-square)
![Target SDK](https://img.shields.io/badge/Target%20SDK-36-0C584F?style=flat-square)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat-square)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-M3E-4285F4?style=flat-square)
![Native](https://img.shields.io/badge/C%2B%2B17-ncnn%20Vulkan-00897B?style=flat-square)
![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square)

On-device neural and DSP image upscaler and signal editor for Android. PureScale pairs a Jetpack Compose Material 3 Expressive interface with a native C++17 core (`PureDSP` + Tencent `ncnn` over Vulkan GPU and OpenMP CPU).

All image enhancement, model inference, signal diagnostics, and gallery exports run locally on the device. Network access is used only when downloading optional model weights.

---

## Features

- **Three Upscaling Modes**
  - **Pure DSP (`1x–4x`)**: C++17 Lanczos-3 resampling with anti-ringing clamping plus pre/post-processing filters. Model selection is hidden in this mode.
  - **Neural AI (`2x`, `3x`, `4x`)**: Direct `ncnn` neural super-resolution using the model's native scale factor. Adjustment tools are bypassed in this mode.
  - **Hybrid (`2x`, `3x`, `4x`)**: Pre-DSP cleanup, tiled `ncnn` super-resolution, Lanczos-3 target sizing, and post-DSP tone/detail enhancement.
- **Single & Batch Processing (Up to 4 Images)**
  - Imports up to 4 images at once using the zero-permission Android Photo Picker (`PickMultipleVisualMedia`).
  - Simultaneous 4-slot batch queue in the editor with inline add/remove actions, a 2-to-4 step progress bar, and a 2-column result grid.
- **C++17 Adjustments & Interactive Compare**
  - **Cleanup**: Denoise (luma/chroma), Fix JPEG (8x8 block seam feathering), and Dehaze (halo-guarded Dark Channel Prior with sky protection).
  - **Tone & Detail**: Auto Tone, multi-octave Detail sharpening, White Balance (Shades-of-Gray + temperature/tint), and skin-protected Vibrance.
  - Interactive split-slider comparison and pan/zoom magnifier before and after upscaling.
- **Signal Diagnostics**
  - Per-channel RGB and luminance histograms, Haar HH1 MAD noise, Laplacian sharpness variance, Shannon entropy, DCP veiling, and semantic region overlay inspection.
- **Model Manager & Execution Settings**
  - 19 bundled lightweight neural presets (~32.9 MB total) plus 9 optional FP16 models (~32 MB each) downloadable over HTTPS with Wi-Fi-only gating, progress tracking, cancellation, and removal.
  - Automatic GPU-vs-CPU benchmark on first launch (`Vulkan` vs `OpenMP CPU`) with manual override and benchmark re-test in Settings.
  - Material 3 Expressive adaptive layout for phones, foldables, and tablets, supporting System/Light/Dark themes, Dynamic Wallpaper Color (Android 12+), and Pure Black AMOLED dark surfaces.

- **Export & Format Control**
  - Saves upscaled images to `Pictures/PureScale` via scoped `MediaStore` as lossless PNG or JPEG (92% quality), preserving GPS EXIF metadata when enabled in Settings.

---

## Processing Pipeline

1. **Pre-DSP (C++17)**: Optional JPEG 8x8 block seam feathering, edge-gated luma/chroma denoising, and halo-guarded Dark Channel Prior dehazing.
2. **Upscaling**: Tiled `ncnn` super-resolution (`Vulkan` compute on supported hardware GPUs with FP32 arithmetic and automatic `OpenMP CPU` fallback), or direct C++17 separable Lanczos-3 resampling in Pure DSP mode.
3. **Post-DSP (C++17)**: Shades-of-Gray white balance, temperature/tint, ratio-preserving auto-brighten, multi-octave detail sharpening, and skin-protected vibrance.

---

## Requirements

| Component | Version / Target |
|---|---|
| Minimum Android | Android 8.0 (API 26) |
| Compile & Target SDK | Android 16 (API 36) |
| Supported ABIs | `arm64-v8a`, `x86_64` (16 KB page-size aligned) |
| JDK | Java 21 |
| Android Gradle Plugin | `9.1.1` |
| Kotlin | `2.4.21` |
| NDK / CMake | `28.2.13676358` / `3.22.1` |
| Inference Runtime | Tencent `ncnn` (`20250916`, Vulkan + OpenMP + SimpleVK) |

---

## Building from Source

### 1. Clone and Restore Debug Keystore

The repository stores the shared debug keystore base64-encoded in `debug.keystore.base64` (`debug.keystore` itself is gitignored). Decode it before running Gradle:

```bash
chmod +x gradlew
base64 --decode debug.keystore.base64 > debug.keystore
```

On Windows PowerShell:

```powershell
[IO.File]::WriteAllBytes("debug.keystore", [Convert]::FromBase64String((Get-Content debug.keystore.base64 -Raw)))
```

### 2. Build via Android Studio or Gradle

Open the project root in Android Studio (JDK 21 + NDK `28.2.13676358` + CMake `3.22.1` installed via SDK Manager) and run **Build > Make Project**, or build from the command line:

```bash
# Debug APK
./gradlew :app:assembleDebug

# Release APK (R8 minified & resource-shrunk, signed with debugConfig by default)
./gradlew :app:assembleRelease

# Android Lint
./gradlew :app:lintDebug
```

Build outputs are generated at:
- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

### 3. Release Signing in GitHub Actions (Optional)

By default, [`.github/workflows/android-ci.yml`](./.github/workflows/android-ci.yml) produces a debug-signed release APK (`app-release.apk`). To sign release APKs and `.aab` bundles with your own upload/release key, configure these four repository secrets under **Settings > Secrets and variables > Actions**:

| Secret Name | Value |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | Base64-encoded `.jks` keystore file |
| `SIGNING_ALIAS` | Key alias inside the keystore |
| `SIGNING_STORE_PASSWORD` | Keystore password |
| `SIGNING_KEY_PASSWORD` | Key password |

---

## Permissions & Privacy

- **Media Access**: Uses Android's zero-permission Photo Picker for input selection and scoped `MediaStore` (`Pictures/PureScale`) for saving outputs. No broad storage or media read permissions (`READ_MEDIA_IMAGES`, `READ_EXTERNAL_STORAGE`) are declared.
- **Network (`INTERNET`, `ACCESS_NETWORK_STATE`)**: Used solely to download optional external neural model weights in **Settings > Models** (with optional Wi-Fi-only restriction).

---

## Project Structure

```text
.
├── .github/workflows/android-ci.yml   # Debug, lint, R8 release build, signing & Release upload
├── app/
│   ├── build.gradle.kts               # Android, NDK/CMake, ABI, R8, and Compose configuration
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/models/             # models.json + 19 bundled ncnn weight pairs (.param/.bin)
│       ├── cpp/
│       │   ├── CMakeLists.txt
│       │   ├── jni/purescale_jni.cpp  # JNI bridge with RAII bitmap locking & cancellation
│       │   ├── puredsp/               # ncnn upscaler, PureDSP filters, Lanczos-3, diagnostics
│       │   └── third_party/ncnn/      # Prebuilt ncnn libraries (arm64-v8a, x86_64)
│       ├── java/com/example/
│       │   ├── MainActivity.kt
│       │   ├── data/                  # ModelRegistry, ModelDownloader, SettingsRepository
│       │   ├── dsp/                   # NativeEngine JNI bindings, DspModels, ImageIoHelper
│       │   └── ui/                    # ViewModel, design tokens, reusable widgets, 11 Compose screens
│       └── res/                       # Adaptive & legacy icons, splash logo, strings, themes
├── AGENT.md / AGENTS.md / GUARDRAILS.md
└── gradle/libs.versions.toml
```

---

## Models (`app/src/main/assets/models/models.json`)

Models are grouped by **Photo**, **Anime**, and **Manga**, and sorted `2x -> 3x -> 4x` in the picker and Model Manager.

### Bundled Presets (19 Presets, ~32.9 MB Shared Assets)

| Category | Scale | Model Name | Asset ID | License |
|---|---|---|---|---|
| Photo | `2x` | ParimgCompact | `parimg_compact_2x` | CC BY 4.0 |
| Photo | `2x` | NomosUni Compact | `nomos_uni_2x` | CC BY 4.0 |
| Photo | `2x` | NomosUni OTF | `nomos_uni_otf_2x` | CC BY 4.0 |
| Photo | `3x` | CompactC3 | `compact_c3_x3` | CC BY 4.0 |
| Photo | `3x` | ClearReality V1 | `clear_reality_v1_x3` | Apache-2.0 |
| Photo | `3x` | General v3 | `general_v3_x3` | BSD-3-Clause |
| Photo | `4x` | CompactC3 | `compact_c3` | CC BY 4.0 |
| Photo | `4x` | General v3 | `general_v3` | BSD-3-Clause |
| Photo | `4x` | General WDN v3 | `general_wdn_v3` | BSD-3-Clause |
| Photo | `4x` | ClearReality V1 | `clear_reality_v1` | Apache-2.0 |
| Anime | `2x` | Anime Video v3 | `anime_video_v3_x2` | BSD-3-Clause |
| Anime | `2x` | IllustrationJaNai | `illustrationjanai_span` | CC BY-NC-SA 4.0 |
| Anime | `3x` | Anime Video v3 | `anime_video_v3_x3` | BSD-3-Clause |
| Anime | `3x` | Real-CUGAN Pro | `realcugan_pro_3x_nodenoise` | MIT |
| Anime | `3x` | Real-CUGAN Pro Denoise | `realcugan_pro_3x_denoise` | MIT |
| Anime | `4x` | Anime Video v3 | `anime_video_v3` | BSD-3-Clause |
| Anime | `4x` | x4plus Anime | `x4plus_anime` | BSD-3-Clause |
| Manga | `2x` | Real-CUGAN Manga | `realcugan_manga` | MIT |
| Manga | `3x` | Real-CUGAN Pro Conservative | `realcugan_pro_3x_conservative` | MIT |

### Optional Downloadable Models (9 FP16 Models, ~32 MB Each)

- **Photo (`4x`)**: `x4plus` (BSD-3-Clause), `nomos8k_sc` (CC BY 4.0), `lsdir_plus_c` (CC BY 4.0), `remacri` (CC BY-NC-SA 4.0), `ultrasharp` (CC BY-NC-SA 4.0)
- **Anime (`4x`)**: `hfa2k` (CC BY 4.0), `animesharp` (CC BY-NC-SA 4.0)
- **Manga (`2x`, `4x`)**: `mangajanai` (`2x`, CC BY-NC 4.0), `mangajanai_4x` (`4x`, CC BY-NC 4.0)

---

## License

PureScale is licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [`LICENSE`](./LICENSE) for the full text.

Third-party components retain their respective licenses:
- **Tencent `ncnn`**: BSD-3-Clause
- **Bundled and downloadable neural model weights**: Individually licensed (`MIT`, `BSD-3-Clause`, `Apache-2.0`, `CC BY 4.0`, `CC BY-NC-SA 4.0`, and `CC BY-NC 4.0`), as listed in the model tables above and in `app/src/main/assets/models/models.json`.