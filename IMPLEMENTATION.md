# Color Control — инженерный гайд (пиши приложение по этому файлу)

Аудит решений после исследования. Правило: сначала этот файл,
потом код. Каждый пункт — «делать так / не делать так».

## 0. Архитектура — одно решение, две функции

**Приложение = live-обои (`WallpaperService`) + UI управления.**

- Палитра: `Engine.onComputeColors()` возвращает выбранные цвета —
  система строит из них Monet-палитру. Без root, без разрешений,
  независимо от чужих статичных обоев.
- Ротация обоев на home: рисуем текущую картинку в `Engine.onDraw`
  на `SurfaceHolder` — не через `WallpaperManager.setBitmap`.
- Ротация на lockscreen: `WallpaperManager.setBitmap(..., FLAG_LOCK)`
  (разрешение `SET_WALLPAPER` — обычное, выдаётся автоматом).

Стек: **нативный Kotlin + Jetpack Compose**, minSdk 30
(HyperOS-устройства = Android 14/15+, упрощает API).
Никаких Flutter/RN — весь нужный API это чистый Android framework.

### Почему live-обои, а не setBitmap для всего

`setBitmap` на home **заменяет** live-обои → `onComputeColors`
перестаёт вызываться → палитра слетает. Для главного экрана
единственный способ совместить «свои обои» и «свои цвета» —
рисовать внутри engine.

## 1. Live Wallpaper Engine — правильно

```kotlin
class MyWallpaperService : WallpaperService() {
    override fun onCreateEngine() = MyEngine()

    inner class MyEngine : Engine() {
        private var canvas: Canvas? = null
        private var current: Bitmap? = null   // ТОЛЬКО одна текущая картинка

        override fun onSurfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {
            redraw()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            if (visible) { reloadIndex(); maybeRotate(); redraw() }
            // invisible → ничего не делаем: таймер можно оставить,
            // но redraw() и decode пропускаем
        }

        override fun onComputeColors(): WallpaperColors =
            PaletteStore.colors // WallpaperColors(primary, secondary, tertiary)

        private fun redraw() {
            val c = canvas ?: return
            // рисуем current через Matrix по режиму заполнения
        }
    }
}
```

### Обязательные правила батареи (главное в проекте)

1. **Нет цикла анимации.** Обои статичные → рисуем ТОЛЬКО при
   смене картинки, `onSurfaceChanged`, `onVisibilityChanged(true)`.
   НЕ запускать `Choreographer`/`postInvalidateOnAnimation` —
   это 60fps впустую. Рисуем разово: `lockCanvas()` → `drawBitmap`
   → `unlockCanvasAndPost`.
2. **`onVisibilityChanged(false)` = стоп.** Когда приложение
   поверх домашнего экрана — ноль CPU/GPU. Это самый большой
   выигрыш по батарее (подтверждено практикой).
3. **Декодировать вне main thread** — свой `HandlerThread`/coroutine
   в engine или `Dispatchers.Default`.
4. **Держать в памяти только текущий bitmap** (+может 1 next в
   префетче). Никогда не загружать все 20k.
5. Таймер ротации — `Handler.postDelayed` внутри engine.
   Engine живёт, пока обои назначены (service прибит SystemUI),
   `onVisibilityChanged` только гейтит отрисовку.
   При `postDelayed` проверять `visible` перед redraw/decode.

### Манифест и res/xml/wallpaper.xml — как в PALETTE-RESEARCH.md §3.3.

## 2. Палитра — правильно

- `onComputeColors()` → `new WallpaperColors(primary, secondary,
  tertiary)` (API 27+, у нас minSdk 30 — без проверок).
  Можно 4-аргументный конструктор с `colorHints`:
  `HINT_SUPPORTS_DARK_TEXT=1`, `HINT_SUPPORTS_DARK_THEME=2`.
- **Всего 3 опорных цвета** — система сама разложит в 65.
  Пресеты = готовые тройки цветов. «Гибкая настройка» =
  3 пикера цвета + подсказки. НЕ пытаться задавать 65 цветов —
  API не даёт.
- После смены в настройках: `engine.notifyColorsChanged()`
  (rate-limit ~секунды — для ручной смены норм).
- Превью палитры в UI: показывать 3 выбранных цвета + опционально
  развернуть через `material-color-utilities` (Kotlin-порт
  `material-kolor`, репо Renoir). Для MVP хватает 3–5 свотчей.
- Как достучаться до engine из UI: `WallpaperManager` не отдаёт
  engine. Варианты: (а) singleton `object PaletteBus`/SharedFlow —
  engine читает при `onComputeColors`, UI пишет в prefs и эмитит;
  (б) `notifyColorsChanged` дергаем через reflection нельзя —
  просто меняем prefs, engine подхватит при следующем вызове;
  для мгновенного применения можно держать static-ссылку на engine
  в companion service (engine создаётся сервисом — сохраняем ссылку).

## 3. Сканирование папок и 20k изображений — правильно

### Выбор доступа к файлам

**Рекомендуется: `MANAGE_EXTERNAL_STORAGE` («Все файлы»).**

- Выдаётся пользователем один раз: Настройки → Приложения →
  Спец. доступ → «Доступ ко всем файлам». В онбординге — кнопка-
  диплинк `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`.
- Даёт `java.io.File` — сканирование дерева **быстрое**:
  бенчмарк ~2 сек на 45 000 файлов.
- Никаких content provider'ов, DocumentFile, MediaStore.
- Ограничение: для Google Play политика запрещает — нам не нужно,
  приложение личное.

**Альтернатива (если MANAGE_ALL не устроит):** `READ_MEDIA_IMAGES`
(обычное runtime-разрешение) + `MediaStore` buckets
(`BUCKET_ID`/`BUCKET_DISPLAY_NAME`) как «папки». Медиа-индекс
полный для галерейных фото, но: файлы под `.nomedia`, в Android/data
и т.п. могут не индексироваться; пути через content:// URI —
медленнее; дерево папок реконструировать по `relative_path`.
Документируем как fallback, не реализуем в MVP.

### Чего НЕ делать (проверено, катастрофа)

- ❌ `DocumentFile.listFiles()` в цикле — **~203 сек на 45k файлов**
  (каждый файл = отдельный IPC к provider'у). Даже оптимизированный
  `DocumentsContract` query — ~15 сек. Только для SAF-дерева,
  которого у нас нет.
- ❌ `MediaStore` per-file запросы в цикле — то же.
- ❌ `File.walkTopDown` на main thread — только `Dispatchers.IO`,
  один раз на папку, результат кешировать.

### Индекс изображений

- При добавлении папки: рекурсивный обход, фильтр расширений
  `{jpg, jpeg, png, webp, heic}` (HEIC — ImageDecoder API 28+
  читает нативно; если на HyperOS глючит — выкинуть из списка).
  GIF/видео — не берём.
- Храним **список путей** (или relative paths), не bitmap'ы.
- Хранилище индекса: JSON-файл в filesDir / SharedPreferences —
  20k строк ~1–2 МБ, грузится один раз при старте. Room —
  overkill для MVP.
- Превью в списке папок: `BitmapFactory` + `inSampleSize`
  до ~256px, через Coil/Glide в UI ( Coil уже стандарт).

## 4. Декодирование bitmap — правильно

```kotlin
fun decodeWallpaper(path: String, reqW: Int, reqH: Int): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, opts)          // только размеры, 0 аллокаций пикселей
    var sample = 1
    while (opts.outWidth / (sample * 2) >= reqW &&
           opts.outHeight / (sample * 2) >= reqH) sample *= 2
    return BitmapFactory.decodeFile(path,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565  // вдвое меньше памяти
        })
}
```

- Целевой размер = `surfaceFrame` (реальные пиксели экрана),
  НЕ размер raw-файла. 4K-фото → декодировать до ~1440×3200,
  иначе OOM и лишняя память (ARGB_8888 4 байта/px).
- `inSampleSize` работает степенями двойки — цикл выше даёт
  ближайшую степень.
- Старый bitmap `recycle()`/`null` после замены. Декод на
  `Dispatchers.Default`, применение на главном.
- Альтернатива API 28+: `ImageDecoder` + `ALLOCATOR_HARDWARE` —
  для UI-превью; для canvas-рисования обычный Bitmap надёжнее,
  не переусложняем.

## 5. Режимы заполнения — реализация в engine

`Matrix` + `drawBitmap`:

- **Fill (center crop)**: scale = max(w/iw, h/ih), центрируем.
- **Fit**: scale = min(w/iw, h/ih), фон — solid/blur (MVP: solid
  цвет из палитры или чёрный; blur — потом).
- **Stretch**: `canvas.drawBitmap(bmp, null, Rect(0,0,w,h), null)`.

Тот же код для lockscreen не нужен — `setBitmap` сам кропит
(`visibleCropHint=null` = система решает).

## 6. Ротация — алгоритмы (просто, без over-engineering)

Состояние: плоский `List<String>` путей + указатель.

| Режим | Реализация |
|---|---|
| По кругу | `idx = (idx + 1) % size` |
| Случайно | `next = random(); if (next == last) retry ≤ N раз (N=10), потом принять`. Не запоминаем историю — для 20k вероятность повтора подряд и так низкая, retry покрывает случай «всего 2 картинки». |
| По папкам | Держим per-folder перемешанные «мешки»: указатель по папкам + Fisher-Yates на папку при входе; внутри папки — случайный порядок без повтора до конца мешка. |
| По очереди папок | Round-robin: указатель на папку, берём следующий элемент каждой по кругу; пустые папки пропускаем. |

Персистентность: сохранять `currentIndex`/состояние в prefs —
после ребута/смерти процесса продолжаем, а не с нуля.
Если интервал истёк, пока engine был мёртв — просто применить
текущее, не «догонять» пропущенные.

## 7. Расписание и батарея

- Home-ротация: `Handler` в engine, `postDelayed(interval)`.
  При `visible=false` — колбэк может срабатывать, но пропускаем
  decode+draw (дешёвый no-op). Можно паузить и пересчитывать
  при `visible=true` — выбрать при реализации, оба норм.
- Lock-ротация: тот же engine-handler (service жив) →
  `WallpaperManager.setBitmap(bmp, null, true, FLAG_LOCK)`
  в фоне. `SET_WALLPAPER` — normal permission, в манифест.
- WorkManager НЕ использовать: минимальный интервал 15 мин,
  а нужно от 30 сек. Foreground service НЕ нужен — engine и так
  прибит системой.
- Интервал хранить в ms; UI — пресеты + custom (30с…24ч).

## 8. UI (Compose) — структура

```
Scaffold
├── TopAppBar/Panel: палитра (3–5 свотчей) + ⚙ (preset/custom)
├── Кнопки: [Open home img] [Open lock img] [Open in files] [Use same folders]
└── TabRow: [Главный экран] [Экран блокировки]
    └── FolderTab:
        ├── "+ Добавить папки" → кастомный directory picker
        │   (java.io.File tree, мультивыбор галочками, рекурсия)
        ├── Список: дерево папок (expand → подпапки + превью
        │   3–4 thumb + "+N" + имя + путь + счётчик)
        │   ☐ включена в ротацию    🗑 удалить
        └── ⚙ → RotationSettings: вкл/выкл, интервал,
            порядок, режим заполнения
```

- Directory picker — свой, на `java.io.File` (быстро, дерево
  родное). Не SAF — он для этого медленный.
- «Текущий файл» для кнопок: engine/service пишет путь
  в prefs при каждой смене.
- EN/RU строки — с первого дня (strings.xml + values-en/ru).

## 9. Структура проекта (предложение)

```
app/src/main/
├── AndroidManifest.xml        # WallpaperService, SET_WALLPAPER,
│                              # MANAGE_EXTERNAL_STORAGE (uses-permission
│                              # + intent-filter для special access)
├── java/com/colorcontrol/
│   ├── ui/                    # Compose экраны: palette bar, tabs,
│   │                          # folder tree, pickers, settings
│   ├── wallpaper/
│   │   ├── ColorWallpaperService.kt   # Service + Engine
│   │   ├── Renderer.kt                # drawBitmap + Matrix (fill/fit/stretch)
│   │   └── RotationScheduler.kt       # Handler-таймер, порядок, индекс
│   ├── data/
│   │   ├── FolderIndex.kt             # скан, дерево, ImageSource
│   │   ├── SettingsStore.kt           # SharedPreferences/DataStore
│   │   └── PaletteStore.kt            # пресеты + текущие цвета
│   └── util/Decode.kt                 # decodeWallpaper() §4
└── res/xml/wallpaper.xml
```

## 10. Чеклист «как НЕ делать» (свод)

| ❌ Не делать | Почему | ✅ Вместо |
|---|---|---|
| `setBitmap` на home | убивает live-обои и палитру | рисовать в Engine |
| Цикл отрисовки 60fps | батарея | рисовать по событию |
| Рисовать когда invisible | батарея | гейт `onVisibilityChanged` |
| `DocumentFile`/`MediaStore` per-file | 200с на 45k | `java.io.File` walk |
| Декод full-res 4K фото | OOM | `inSampleSize` до размера экрана |
| Хранить все bitmap'ы | OOM | только текущий |
| WorkManager для 30с | min 15 мин | Handler в engine |
| Secure settings / root | лишняя сложность | `onComputeColors` |
| Свой ImageDecoder для всего | overkill | BitmapFactory + inSampleSize |

## 11. Проверить на устройстве (Redmi Note 14, HyperOS)

- [x] `onComputeColors` реально красит Google-приложения и
      MIUI-оболочку — **ПОДТВЕРЖДЕНО на устройстве**: коричневый
      баг HyperOS доказывает, что пайплайн wallpaper→цвета работает
      (сейчас цвета извлекаются из обоев WallShift и всё коричневое:
      Chrome, часы, lockscreen, уведомления). Значит наши цвета
      из `onComputeColors` подхватятся тем же путём.
- [ ] Смена обоев через ДРУГОЕ приложение не сбрасывает палитру
      (пока активны наши live-обои — должна держаться; если юзер
      поставил статичные обои — live-обои слетели, палитра
      вернётся к системной — это ожидаемо, кнопка «вернуть»).
- [ ] `FLAG_LOCK` setBitmap работает на HyperOS и отдельный
      lockscreen-образ реально показывается.
- [ ] Live-обои видны на lockscreen/AOD или нет — влияет на то,
      нужны ли вообще отдельные lock-обои.
- [ ] HEIC декодируется ImageDecoder'ом на данной прошивке.
- [ ] Батарея: %/час при включённой ротации.
- [ ] 20k индекс: время скана папки, память.

## 11.1 Известные недоделки (отложено по решению пользователя)

- [ ] **ОТКРЫТЫЙ БАГ — галерея под системными кнопками (HyperOS 4,
      Redmi Note 14)**: в полноэкранном `ImageGalleryDialog` сетка
      картинок прокручивается под системной панелью навигации.
      Пробовали: `navigationBarsPadding`, `contentPadding` (не
      работает — это отступ конца контента, при скролле элементы
      проходят сквозь него), `Modifier.padding` на гриде,
      `WindowInsets` (в диалогах Android 15 приходят нулями —
      известный баг), `decorFitsSystemWindows=false` (официальный
      API), замер `rootWindowInsets` activity-окна + dimen
      `navigation_bar_height` + пол 40dp. Полоса не появилась
      на v0.2.2 — нужен `adb shell dumpsys window` / лог inset'ов
      на устройстве, чтобы понять, что HyperOS делает с окном
      диалога. Обходной вариант: показывать галерею не Dialog'ом,
      а отдельным Activity/экраном внутри NavHost.
- [ ] **Видео-обои**: проигрывание в live wallpaper не взлетело
      (ExoPlayer + Surface: 30с задержка, чёрный экран, краш).
      Сейчас видео вообще исключены из ротации (`isWallpaper`),
      в галерее превью/плеер работают. Если вернёмся — пробовать
      `setVideoSurfaceHolder` + SurfaceView-обёртку, смотреть logcat.
- [ ] **«Открыть в проводнике»**: открывает папку через chooser
      файловых менеджеров (SAF document URI / FileProvider /
      resource/folder), но НЕ переносит к конкретному файлу —
      стандартный intent не умеет «выделить файл в папке».
      Универсального решения нет; вариант — цепочка intent'ов
      под конкретные менеджеры (Solid Explorer и др.) с их
      проприетарными extras.

## 12. Источники

- AOSP WallpaperService.Engine (onComputeColors, notifyColorsChanged,
  onVisibilityChanged): developer.android.com/reference/android/service/wallpaper/WallpaperService.Engine
- CubeLiveWallpaper sample (правило «draw only when visible»):
  android.googlesource.com/platform/development/+/master/samples/CubeLiveWallpaper
- Battery-оптимизация live-обоев (Choreographer, visibility gate,
  thermal gate): myandroidsolutions.com/2026/06/12/android-live-wallpaper-battery-optimization/
  antigravitylab.net/en/articles/app-dev/antigravity-android-live-wallpaper-power-budget-frame-pacing-design
- Загрузка bitmap'ов (inSampleSize, ImageDecoder):
  developer.android.com/topic/performance/graphics/load-bitmap
- DocumentFile медленный: stackoverflow.com/q/42186820,
  github.com/davidliu/SAFTraversal (203s/45k),
  github.com/AlanHuang99/Voyager/issues/179 (MediaStore 0.2s vs walk 5–24s)
- java.io.File traversal ~1.9s/45k: github.com/davidliu/SAFTraversal
- WallpaperManager FLAG_LOCK/setBitmap(which): developer.android.com/reference/android/app/WallpaperManager
- PALETTE-RESEARCH.md — механизм палитры и референсы приложений.
