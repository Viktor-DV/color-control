# Color and Wallpapers Control / Управление: палитра и обои

Android app (Kotlin, Jetpack Compose): a live wallpaper with manual system palette control and wallpaper rotation from user folders.

## Features

- **Palette** — pick from 12 presets (including dark variants) or a custom color via an HSV picker. Applied through `WallpaperService.Engine.onComputeColors()` — independent of the current wallpaper image. Works around the HyperOS/MIUI bug where the Monet palette turns brown.
- **Wallpaper rotation** — 20k+ images from folders and individual files. Orders: sequential, random (no immediate repeats), by folders, round-robin folders. Interval from 30 s; fill modes: fill / fit (with background) / fit (plain) / stretch.
- **Two screens** — separate settings for home and lock screen; "same wallpaper on both screens" option.
- **No root, no WRITE_SECURE_SETTINGS** — only `MANAGE_EXTERNAL_STORAGE` for file access.

## Build

```bash
./gradlew assembleDebug     # debug APK
./gradlew assembleRelease   # release APK (debug-key signed, for personal use)
```

Requires Android SDK (compileSdk 35), `ANDROID_HOME`.

## Structure

- `wallpaper/` — WallpaperService, Engine, renderer
- `data/` — SettingsStore (SharedPreferences+JSON), WallpaperRepository (rotation queues), PaletteStore
- `ui/` — Compose screens: palette, folder tree, settings
- `VISION.md`, `IMPLEMENTATION.md`, `PALETTE-RESEARCH.md` — spec and research notes
