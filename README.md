# Управление: палитра и обои / Color and Wallpapers Control

Android-приложение (Kotlin, Jetpack Compose): live-обои с ручным контролем системной палитры и ротацией обоев из пользовательских папок.

## Что делает

- **Палитра** — ручной выбор из 12 пресетов (включая тёмные) или свой цвет через HSV-пикер. Применяется через `WallpaperService.Engine.onComputeColors()` — независимо от того, какая картинка сейчас на обоях. Обходит баг HyperOS/MIUI, когда Monet-палитра «уезжает» в коричневый.
- **Ротация обоев** — до 20k+ изображений из папок и отдельных файлов. Режимы: по кругу, случайно (без частых повторов), по папкам, по очереди папок. Интервал от 30 сек, заполнение: заполнить / вписать (с фоном и без) / растянуть.
- **Два экрана** — отдельные настройки для главного экрана и экрана блокировки; опция «одинаковые обои на обоих экранах».
- **Без root и без WRITE_SECURE_SETTINGS** — только `MANAGE_EXTERNAL_STORAGE` для доступа к файлам.

## Сборка

```bash
./gradlew assembleDebug     # debug APK
./gradlew assembleRelease   # release APK (подписан debug-ключом, для личного использования)
```

Требуется Android SDK (compileSdk 35), `ANDROID_HOME`.

## Структура

- `wallpaper/` — WallpaperService, Engine, рендерер
- `data/` — SettingsStore (SharedPreferences+JSON), WallpaperRepository (очереди ротации), PaletteStore
- `ui/` — Compose-экраны: палитра, дерево папок, настройки
- `VISION.md`, `IMPLEMENTATION.md`, `PALETTE-RESEARCH.md` — спецификация и заметки по ресёрчу
