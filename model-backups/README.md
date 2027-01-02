# Downloadable Model Backups

Backup copies of the 9 optional `ncnn` FP16 weight pairs referenced by `app/src/main/assets/models/models.json` (`"bundled": false`). Kept outside `app/src/main/assets/models/` so the APK build stays ~67 MB.

## Files

| Model ID | Category | Scale | Author | Upstream License | Source Repository |
|---|---|---|---|---|---|
| `x4plus` | Photo | `4x` | Xintao Wang et al. | BSD-3-Clause | `edgetools/realesrgan` |
| `nomos8k_sc` | Photo | `4x` | Philip Hofmann | CC BY 4.0 | `upscayl/custom-models` |
| `lsdir_plus_c` | Photo | `4x` | Philip Hofmann | CC BY 4.0 | `upscayl/custom-models` |
| `remacri` | Photo | `4x` | FoolhardyVEVO | CC BY-NC-SA 4.0 | `aigchacker/realesrgan-x4` |
| `ultrasharp` | Photo | `4x` | Kim2091 | CC BY-NC-SA 4.0 | `Kim2091/UltraSharp` |
| `hfa2k` | Anime | `4x` | Philip Hofmann | CC BY 4.0 | `upscayl/custom-models` |
| `animesharp` | Anime | `4x` | Kim2091 | CC BY-NC-SA 4.0 | `Kim2091/AnimeSharp` |
| `mangajanai` | Manga | `2x` | the-database | CC BY-NC 4.0 | `GuptaAman777/mangajanai-illustrationjanai-ncnn-vulkan` |
| `mangajanai_4x` | Manga | `4x` | the-database | CC BY-NC 4.0 | `GuptaAman777/mangajanai-illustrationjanai-ncnn-vulkan` |

## Verification & Manual Import

- Verify integrity against `SHA256SUMS.txt`:
  ```bash
  cd model-backups && sha256sum -c SHA256SUMS.txt
  ```
- Files are named `<id>.param` and `<id>.bin` so they can be imported directly in the app from **Settings > Models > Import** without renaming.
- Each model weight pair retains its upstream license listed above rather than the application's GPL-3.0 license.
