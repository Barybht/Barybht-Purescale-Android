# PureScale

![Min SDK](https://img.shields.io/badge/API-26%2B-0C584F?style=flat-square)
![Target SDK](https://img.shields.io/badge/Target%20SDK-36-0C584F?style=flat-square)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat-square)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-M3E-4285F4?style=flat-square)
![Native](https://img.shields.io/badge/C%2B%2B17-ncnn%20Vulkan-00897B?style=flat-square)
![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square)

On-device neural and DSP image upscaler and signal editor for Android, built with Jetpack Compose (Material 3 Expressive) and a native C++17 core (`PureDSP` + Tencent `ncnn`).

---

## Features

- **Upscaling Modes**
  - **Pure DSP (`1x–4x`)**: Separable C++17 Lanczos-3 resampling with anti-ringing clamping and pre/post filters. Model selection is disabled in this mode.
  - **Neural AI (`2x`, `3x`, `4x`)**: Tiled `ncnn` super-resolution at the selected model's native scale factor. Adjustment tools are bypassed in this mode.
  - **Hybrid (`2x`, `3x`, `4x`)**: Pre-DSP cleanup, tiled `ncnn` inference, Lanczos-3 target sizing, and post-DSP tone and detail adjustments.
- **Single & Batch Processing**
  - Selects up to 4 images via the Android Photo Picker (`PickMultipleVisualMedia`).
  - Editor displays all queued thumbnails in a 4-slot bar with per-item focus and removal, a segmented progress bar during execution, and a 2-column result grid.
- **C++17 Signal Adjustments**
  - **Cleanup**: Edge-gated luma/chroma denoising, JPEG 8x8 seam feathering, and Dark Channel Prior dehazing with sky protection.
  - **Tone & Detail**: Auto Tone, multi-octave detail sharpening, Shades-of-Gray white balance with temperature/tint, and skin-protected vibrance.
  - Real-time 1x preview, split-slider compare, and pan/zoom magnifier.
- **Signal Diagnostics**
  - Displays RGB/luminance histograms, Haar HH1 noise estimates, Laplacian sharpness variance, Shannon entropy, DCP veiling, and semantic region overlays.
- **Models & Execution**
  - Ships 19 bundled neural models (~32.9 MB shared weights) plus 9 optional FP16 models (~32 MB each) downloadable over HTTPS with Wi-Fi-only gating.
  - Benchmarks Vulkan GPU vs. OpenMP CPU on first launch, with manual backend switching and re-testing in Settings.
  - Exports lossless PNG or 92% quality JPEG to `Pictures/PureScale` via `MediaStore`, with optional GPS EXIF retention.
  - Adaptive layout for phones, foldables, and tablets with System/Light/Dark themes, Dynamic Color (Android 12+), and Pure Black AMOLED dark surfaces.

---

## Processing Pipeline

1. **Pre-DSP (`C++17`)**: Optional JPEG deblocking, luma/chroma denoise, and dehaze.
2. **Upscaling**: Tiled `ncnn` inference (`Vulkan` compute with FP32 arithmetic and automatic `OpenMP CPU` fallback), or Lanczos-3 resampling in Pure DSP mode.
3. **Post-DSP (`C++17`)**: White balance, auto tone, multi-octave detail sharpening, and vibrance.

---

## Build Requirements

| Component | Version / Target |
|---|---|
| Min / Target SDK | API 26 (Android 8.0) / API 36 (Android 16) |
| ABIs | `arm64-v8a`, `x86_64` (16 KB ELF page alignment) |
| JDK | 21 |
| AGP / Kotlin | `9.1.1` / `2.4.21` |
| NDK / CMake | `28.2.13676358` / `3.22.1` |
| `ncnn` | `20250916` (Vulkan + OpenMP + SimpleVK) |

---

## Building

Gradle reads `debug.keystore` at the repository root (decoded from `debug.keystore.base64` if present, or generated with `keytool` using alias `androiddebugkey` / password `android`).

```bash
chmod +x gradlew
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
./gradlew :app:lintDebug
```

Outputs are written to `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`.

### CI Signing (`.github/workflows/android-ci.yml`)

The GitHub Actions workflow runs debug builds, Android Lint, R8 release builds, and publishes `PureScale-latest.apk` to GitHub Releases. When the repository secrets below are set, release APKs and `.aab` bundles are signed with the provided keystore instead of `debug.keystore`:

- `SIGNING_KEYSTORE_BASE64`
- `SIGNING_ALIAS`
- `SIGNING_STORE_PASSWORD`
- `SIGNING_KEY_PASSWORD`

---

## Permissions

- **Media**: Input selection uses Android Photo Picker and output saving uses scoped `MediaStore`. No storage or `READ_MEDIA_*` permissions are requested.
- **Network (`INTERNET`, `ACCESS_NETWORK_STATE`)**: Used only for downloading optional neural models from **Settings > Models**.

---

## Project Structure

```text
.
├── .github/workflows/android-ci.yml   # Debug, lint, R8 release build, signing, and Release upload
├── app/
│   ├── build.gradle.kts               # Android, NDK/CMake, ABI, R8, and Compose configuration
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/models/             # models.json + 19 bundled ncnn weight pairs (.param/.bin)
│       ├── cpp/
│       │   ├── CMakeLists.txt
│       │   ├── jni/purescale_jni.cpp  # JNI bridge with RAII bitmap locking and cancellation
│       │   ├── puredsp/               # ncnn upscaler, PureDSP filters, Lanczos-3, diagnostics
│       │   └── third_party/ncnn/      # Prebuilt ncnn libraries (arm64-v8a, x86_64)
│       ├── java/com/example/
│       │   ├── MainActivity.kt
│       │   ├── data/                  # ModelRegistry, ModelDownloader, SettingsRepository
│       │   ├── dsp/                   # NativeEngine JNI bindings, DspModels, ImageIoHelper
│       │   └── ui/                    # ViewModel, design tokens, widgets, 11 Compose screens
│       └── res/                       # Adaptive/legacy launcher icons, splash logo, strings, themes
├── AGENT.md / AGENTS.md / GUARDRAILS.md
├── model-backups/                     # Backup copies of the 9 optional FP16 models + SHA256SUMS.txt
└── gradle/libs.versions.toml
```

---

## Models (`app/src/main/assets/models/models.json`)

Models are grouped by **Photo**, **Anime**, and **Manga**, ordered `2x -> 3x -> 4x`.

### Bundled Presets (21 Presets, ~55.6 MB Total)

| Category | Scale | Name | ID | License |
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
| Photo | `4x` | Winky v2 Fast | `winky_v2_fast` | Apache-2.0 |
| Photo | `4x` | Winky v2 Detailed | `winky_v2_detailed` | Apache-2.0 |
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

Backup `.param`/`.bin` pairs and `SHA256SUMS.txt` are stored in [`model-backups/`](./model-backups/) (kept outside `app/src/main/assets/` to avoid inflating APK size).

- **Photo (`4x`)**: `x4plus` (BSD-3-Clause), `nomos8k_sc` (CC BY 4.0), `lsdir_plus_c` (CC BY 4.0), `remacri` (CC BY-NC-SA 4.0), `ultrasharp` (CC BY-NC-SA 4.0)
- **Anime (`4x`)**: `hfa2k` (CC BY 4.0), `animesharp` (CC BY-NC-SA 4.0)
- **Manga (`2x`, `4x`)**: `mangajanai` (`2x`, CC BY-NC 4.0), `mangajanai_4x` (`4x`, CC BY-NC 4.0)

---

## License

PureScale is licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [`LICENSE`](./LICENSE).

Third-party components retain their respective licenses:
- **Tencent `ncnn`**: BSD-3-Clause
- **Bundled and downloadable neural model weights**: `MIT`, `BSD-3-Clause`, `Apache-2.0`, `CC BY 4.0`, `CC BY-NC-SA 4.0`, and `CC BY-NC 4.0`, as listed above and in `app/src/main/assets/models/models.json`.