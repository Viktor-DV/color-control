# Color Control — исследование: управление палитрой Monet

Инструкция для себя на этап реализации. Источники — в конце.

## 1. Суть проблемы

Material You (Monet, Android 12+) извлекает 3 опорных цвета из обоев
(`WallpaperColors`) и расширяет их в ~65-цветную динамическую палитру
(`system_accent1_0`…`system_neutral2_0`, 13 тонов каждый).
На HyperOS/MIUI этот пайплайн либо отсутствует, либо глючит —
фирменный баг: все Google-приложения и системные акценты становятся
коричнево-розовыми независимо от обоев. Штатной настройки нет.

## 2. Главный механизм: `theme_customization_overlay_packages`

Вся динамическая тема Android хранится в **одном JSON** в
`Settings.Secure` под ключом `theme_customization_overlay_packages`.
Это тот же ключ, который пишет штатный WallpaperPicker.

JSON (актуальный формат, Android 13+, подтверждён на MIUI 14/A13
и Android 16/17):

```json
{
  "android.theme.customization.system_palette": "7E57C2",
  "android.theme.customization.theme_style": "VIBRANT",
  "android.theme.customization.color_source": "preset",
  "android.theme.customization.contrast": "0.0"
}
```

Поля:

| Ключ | Значение |
|---|---|
| `system_palette` | Seed-цвет RRGGBB (верхний регистр, без `#`/`0x`). Система сама разложит его в 65 цветов. |
| `theme_style` | Алгоритм генерации палитры: `TONAL_SPOT` (дефолт), `VIBRANT`, `EXPRESSIVE`, `SPRITZ`, `FRUIT_SALAD`, `RAINBOW`, `MONOCHROMATIC`. `FIDELITY`/`CONTENT` игнорируются SystemUI. |
| `color_source` | `preset` = игнорировать обои и использовать `system_palette`. **Это и есть независимость от обоев** — работает, даже если обои поставило другое приложение. `home_wallpaper` = извлекать из обоев. |
| `accent_color` | Legacy, на Android 13+ игнорируется. Можно не писать. |
| `color_index` | Индекс варианта палитры (1–4), опционально. |
| `_applied_timestamp` | Микросекунды, по факту игнорируется — можно не писать. |
| `contrast` | Уровень контраста (строка-число), поддерживается не везде — Renoir пишет `"0.0"`. Проверить на HyperOS. |

Применение — **мгновенное**, без перезагрузки (подтверждено).

### ВАЖНОЕ ОГРАНИЧЕНИЕ (влияет на VISION)

Пользователь **не может задать произвольную палитру из N цветов**.
Система принимает ровно один seed-цвет + стиль + контраст и сама
строит все 65 цветов. «Гибкие настройки» в приложении =
выбор seed-цвета + `theme_style` + (опц.) контраст.
Полный контроль каждого из 65 цветов невозможен без root/Xposed
(ColorBlendr, MIUI-Monet-Project работают через Magisk).

### Permission

Запись в `Settings.Secure` требует `android.permission.WRITE_SECURE_SETTINGS`
— обычным приложениям не выдаётся, но **выдаётся один раз через ADB**:

```bash
adb shell pm grant <package> android.permission.WRITE_SECURE_SETTINGS
```

Permission персистентна между перезагрузками. Для личного приложения —
приемлемо (одно действие с ПК). Альтернативы:
- **Shizuku** — то же самое с устройства без ПК (Renoir поддерживает оба).
- **Root** — не нужен.

Проверено на MIUI 14/Android 13 (XDA) — работает. На HyperOS 4 надо
проверить на устройстве: MIUI-оболочка имеет свой SystemUI-плагин,
но Google-приложения и весь Android-12+ пайплайн читают именно этот ключ.

## 3. Примеры кода

### 3.1. Прямая запись из приложения (Kotlin)

Источник: `exaclast/renoir` → `util/ThemeApplier.kt`,
`util/RenoirCommandGenerator.kt` (github.com/exaclast/renoir).

```kotlin
// ThemeApplier.kt — применить тему напрямую
fun applyThemeDirectly(context: Context, jsonPayload: String) {
    try {
        val success = Settings.Secure.putString(
            context.contentResolver,
            "theme_customization_overlay_packages",
            jsonPayload
        )
        // success == true → тема применена
    } catch (e: SecurityException) {
        // WRITE_SECURE_SETTINGS не выдан → показать инструкцию adb
    }
}
```

```kotlin
// RenoirCommandGenerator.kt — генерация payload
fun generateJsonPayload(seedColor: Int, style: String): String {
    val hex = "%06X".format(seedColor and 0xFFFFFF)
    return """{"android.theme.customization.system_palette":"$hex",""" +
           """"android.theme.customization.theme_style":"$style",""" +
           """"android.theme.customization.color_source":"preset"}"""
}
```

ADB-эквивалент для ручной проверки на устройстве:

```bash
adb shell settings put secure theme_customization_overlay_packages \
  '{"android.theme.customization.color_source":"preset","android.theme.customization.system_palette":"FFFF2E88","android.theme.customization.accent_color":"FFFF2E88","android.theme.customization.theme_style":"VIBRANT"}'

# прочитать текущее значение:
adb shell settings get secure theme_customization_overlay_packages

# сброс (вернуть авто-режим от обоев):
adb shell settings delete secure theme_customization_overlay_packages
```

### 3.2. Чтение текущей палитры системы

```kotlin
val wm = WallpaperManager.getInstance(context)
val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) // API 27+
// colors?.primaryColor / secondaryColor / tertiaryColor — 3 опорных цвета
// Hint-флаги: HINT_SUPPORTS_DARK_TEXT (1), HINT_SUPPORTS_DARK_THEME (2)
```

Это то, что нужно для верхней панели «какие цвета сейчас у системы» —
но учти: она покажет только 3 цвета, а не все 65. Полную палитру
можно сгенерировать локально библиотекой `material-color-utilities`
(есть Kotlin-порт `material-kolor`, используется в Renoir) —
или проще: показывать seed + style + 3 опорных.

### 3.3. Альтернатива без permissions: Live Wallpaper + `onComputeColors()`

Если наше приложение — активные live-обои, его engine **сам сообщает
системе цвета** через `WallpaperService.Engine.onComputeColors()`
(API 27+). Никаких secure-настроек и разрешений не нужно.

```kotlin
class MyWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = MyEngine()

    inner class MyEngine : Engine() {
        // Вызывается системой когда нужны цвета обоев.
        // Возвращаем НАШИ цвета вместо извлечённых из bitmap.
        override fun onComputeColors(): WallpaperColors {
            return WallpaperColors(
                Color.valueOf(0xFF7E57C2),  // primary
                Color.valueOf(0xFF9C7BD4),  // secondary
                Color.valueOf(0xFF5E35B1)   // tertiary
            )
        }

        // После смены цветов в настройках — пнуть систему:
        fun applyNewColors() = notifyColorsChanged()
    }
}
```

Манифест:

```xml
<service
    android:name=".MyWallpaperService"
    android:permission="android.permission.BIND_WALLPAPER">
    <intent-filter>
        <action android:name="android.service.wallpaper.WallpaperService" />
    </intent-filter>
    <meta-data
        android:name="android.service.wallpaper"
        android:resource="@xml/wallpaper" />
</service>
```

`res/xml/wallpaper.xml`:

```xml
<wallpaper xmlns:android="http://schemas.android.com/apk/res/android"
    android:thumbnail="@drawable/ic_wallpaper"
    android:description="@string/wallpaper_desc" />
```

Нюансы:
- `notifyColorsChanged()` — rate limit ~1 раз в несколько секунд
  (внутри движка), для ручной смены палитры достаточно.
- Работает только пока активны ИМЕННО наши live-обои. Сменил обои
  через другое приложение → live-обои слетели → цвета вернулись к
  системным. Не подходит под требование «независимо от чужих обоев».
- На Android 12.0 был баг: система игнорировала цвета live-обоев —
  исправлено в последующих релизах. Проверить на HyperOS.
- Живой пример: `redwarp/gif-wallpaper` (`GifWallpaperService.kt`),
  `isaiahscape/diffuse` (`LiveWallpaperService.kt`).

### 3.4. Существующие приложения-референсы

| Приложение | Что делает | Ссылка |
|---|---|---|
| **LWP+ (Live Wallpaper Plus)** | Live-обои + контроль Dynamic Colors: primary/secondary/tertiary «to request the OS to generate Dynamic Colors». Закрытый код, но подход = `onComputeColors`. | play.google.com, AndroidDeveloperLB |
| **Renoir** | Генератор Monet-палитры из seed-цвета (`material-kolor` = Kotlin-порт material-color-utilities) + применение через `theme_customization_overlay_packages` (Settings.Secure / Shizuku). **Open source — главный референс.** | github.com/exaclast/renoir |
| **Monet Changer** | Смена алгоритма экстракции цветов (тот же ключ настроек), no-root через WRITE_SECURE_SETTINGS. | XDA thread 4418925 |
| **ColorBlendr** | Полный контроль Monet-цветов, root или Shizuku. | упомянут на GrapheneOS forum |
| **pixel-color-picker** | Веб-утилита (WebUSB+ADB), пишет те же ключи; таблица поддерживаемых `theme_style`. | github.com/OK111/pixel-color-picker |
| **MIUI-Monet-Project** | Monet для MIUI-оболочки через Magisk-модуль (SystemUI plugin). Нам не подходит (root), но показывает, что у MIUI свой пайплайн. | github.com/MIUI-Monet-Project/Module |

## 4. Выводы для архитектуры

1. **Палитра** = запись JSON в `Settings.Secure`. Требует
   `WRITE_SECURE_SETTINGS` (один `adb pm grant` — для личного
   приложения норм; в onboarding дать инструкцию + команду).
   `color_source:"preset"` даёт независимость от обоев —
   выполняет ключевое требование.
2. **Пресеты в приложении** = курированный список seed-цветов
   × `theme_style` (5–10 комбинаций). «Гибкая настройка» =
   произвольный seed-цвет + выбор стиля + контраст.
   В VISION уточнить: «палитра из N цветов» → «seed + стиль».
3. **Верхняя панель** = показать текущие 3 `WallpaperColors`
   (`getWallpaperColors`) + при желании развернуть в 65-цветную
   превью-палитру через `material-color-utilities`.
4. **Live-обои — запасной вариант**, если WRITE_SECURE_SETTINGS
   на HyperOS не сработает или покажется слишком навязчивым.
   Плюс: live-обои решают и ротацию картинок внутри engine.
   Минус: только пока активны наши обои.
5. **Ротация обоев** (второй этап) — отдельная тема:
   `WallpaperManager.setBitmap/setStream` + `FLAG_SYSTEM`/`FLAG_LOCK`
   (API 31+), live-обои как альтернатива. Исследовать отдельно.

## 5. Что проверить на устройстве (Redmi Note 14 / HyperOS)

- [ ] `adb shell pm grant` + `settings put secure` → меняются ли
      цвета Google-приложений и MIUI-системы (не только launcher).
- [ ] `color_source:"preset"` реально отключает экстракцию из обоев.
- [ ] `theme_style` значения: какие принимает HyperOS
      (`MONOCHROMATIC` есть в Android 16? `FIDELITY`/`CONTENT` — нет).
- [ ] `contrast` — поддерживается ли.
- [ ] Смена обоев другим приложением не сбрасывает пресет.
- [ ] Поведение после перезагрузки (значение персистентно).

## 6. Источники

- GrapheneOS forum — Monet customization via ADB (полный разбор JSON):
  https://discuss.grapheneos.org/d/23869-monet-dynamic-color-customization-options-setting-wadb
- XDA — Monet Changer (no-root, WRITE_SECURE_SETTINGS, MIUI 14 тест):
  https://xdaforums.com/t/app-android-13-no-root-monet-changer-change-the-color-extraction-algorithm.4418925/
- AOSP — Dynamic color docs (theme styles, JSON-формат):
  https://source.android.google.cn/docs/core/display/dynamic-color
- AOSP — Material You design (Step 5, THEME_CUSTOMIZATION_OVERLAY_PACKAGES):
  https://source.android.google.cn/docs/core/display/material
- Renoir (код ThemeApplier/CommandGenerator): github.com/exaclast/renoir
- pixel-color-picker (таблица theme_style): github.com/OK111/pixel-color-picker
- WallpaperColors API: developer.android.com/reference/android/app/WallpaperColors
- WallpaperService.Engine.onComputeColors/notifyColorsChanged:
  developer.android.com/reference/android/service/wallpaper/WallpaperService.Engine
- 9to5Google — Android 13 theme styles + ADB-команды:
  https://9to5google.com/2022/03/17/android-13-material-you-dynamic-color-styles/
- LWP+ (подтверждение подхода live-обоев для Dynamic Colors):
  play.google.com/store/apps/details?id=com.lb.lwp_plus
- xiaomi.eu — репорты о brown/red tint на HyperOS:
  https://xiaomi.eu/community/threads/google-app-tint-with-super-wallpaper.72387/
