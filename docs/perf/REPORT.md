# تقرير الأداء — المرحلة 0: حلقة القياس

> **حالة المرحلة: غير مكتملة.** بُنيت الحلقة كاملةً وتعمل، لكن القياس المعتمد على **جهاز حقيقي**
> لم يحدث: البيئة المتاحة لا تحتوي إلا محاكيًا، والخطة ترفض أرقام المحاكي صراحةً. رحلتان من ثلاث
> أنتجتا أرقامًا (غير معتمدة)، ورحلة تقليب الصفحات لم تكتمل على المحاكي. لا تحسينات في هذه المرحلة.

## 1. ما بُني

| المكوّن | الملف | الغرض |
|---|---|---|
| وحدة `:macrobenchmark` | `macrobenchmark/` | ثلاث رحلات: `coldStartup`، `libraryScroll`، `readerPageTurn` |
| وحدة `:baselineprofile` | `baselineprofile/` | مولّد الملف الأساسي (يُفعَّل في المرحلة 1) |
| إضافة اتفاق `com.android.test` | `build-logic/.../mylibrary.android.test.gradle.kts` | بلا `kotlin.android`، كما يفرض AGP 9 |
| نوع بناء `benchmark` | `app/build.gradle.kts` | `initWith(release)` + R8 + shrink + `profileable` + توقيع debug |
| وسوم الاختبار | `MyLibraryApp.kt`، `LibraryScreen.kt`، `ReaderScreen.kt` | `testTagsAsResourceId` + `library_grid`، `library_list`، `reader_page`، `reader_toolbar`، `folder_chips`، `library_add` |
| `reportFullyDrawn()` | `MyLibraryApp.kt` | يجعل `timeToFullDisplayMs` متاحًا لمقياس الإقلاع |
| مولّد البيانات | `scripts/make-fixtures.py` | 1200 كتاب + 3 كتب للقارئ + 5 أغلفة محذوفة |
| بذر المكتبة عبر SAF | `scripts/seed-library.sh` + `scripts/seed_library.py` | يدفع الملفات ويدير منتقي SAF الحقيقي ويستورد المجلدات |
| تهيئة الجهاز | `scripts/prepare-device.sh` | شاشة مضاءة، طيران، بلا رسوم متحركة، بلا تطبيقات خلفية |
| تشغيل القياس | `scripts/run-benchmarks.sh` | يشغّل الرحلات ويجمع الأساس |
| جامع الأساس | `scripts/collect-baseline.py` | P50/P90/P99 من مخرجات JSON، مع هوية الجهاز والبناء |

### الثوابت التي تحققت

- **صفر صلاحيات:** لم تُضف أي صلاحية؛ `INTERNET` غائب. (تحقق: `app/src/main/AndroidManifest.xml` لم يتغير.)
- **`core-domain` JVM صِرفة:** لم تُمَس.
- **`feature/*` لا تعتمد على `format/*`:** لم تُمَس.
- **Hilt كما هو:** لم يُمَس.
- **لا اعتماديات جديدة خارج المصرّح:** أُضيفت فقط `androidx.benchmark` (1.5.0)، `androidx.baselineprofile` (1.5.0)، `androidx.test.uiautomator` (2.4.1)، `androidx.test:runner` (1.7.0)، `androidx.profileinstaller` (1.4.1).
- **`room.generateKotlin=false`:** لم يُمَس.
- **التراخيص:** لم تُمَس.

## 2. البروتوكول

- نوع البناء: `benchmark` = `initWith(release)`، نفس R8 و shrink، `isProfileable = true`،
  `isDebuggable = false`، توقيع debug محلي. **`profileable` ليس في `release` المشحون.**
- 10 تكرارات لكل رحلة + إحماء واحد.
- المقاييس: `StartupTimingMetric` + `FrameTimingMetric` + `MemoryUsageMetric(Mode.Max)`.
- `CompilationMode.None()` — لا ملف أساسي بعد؛ المرحلة 1 تنقله إلى
  `Partial(BaselineProfileMode.Require)`.
- الجهاز: `sdk_gphone64_x86_64`، API 35، x86_64، GPU برمجي `swiftshader_indirect`،
  محاكي — **غير معتمد**.

## 3. الأرقام

### الإقلاع البارد (`coldStartup`)

| المقياس (ms) | P50 | P90 | P99 | أدنى | أقصى |
|---|---:|---:|---:|---:|---:|
| `timeToInitialDisplayMs` | 836.06 | — | — | 684.63 | 1032.22 |
| `timeToFullDisplayMs` | 2036.20 | — | — | 1869.49 | 2409.93 |

P90/P99 غير متاحين لأن ملف JSON الأصلي حُذف عند إعادة بناء الوحدة قبل سحبه؛ القيم المتاحة من
الملف هي `minimum`/`median`/`maximum` لعشر تكرارات. إعادة التشغيل على جهاز حقيقي ستنتجها.

### تمرير المكتبة (`libraryScroll`، 1200 كتاب)

| المقياس (ms) | P50 | P90 | P95 | P99 |
|---|---:|---:|---:|---:|
| `frameDurationCpuMs` | 66.1 | 86.6 | 94.9 | 139.9 |
| `frameOverrunMs` | 78.0 | 109.0 | 121.0 | 217.7 |

| الذاكرة | الوسيط | أدنى | أقصى |
|---|---:|---:|---:|
| `memoryRssAnonMaxKb` | 114,826 | 92,588 | 137,828 |
| `memoryHeapSizeMaxKb` | 16,392 | 14,316 | 19,550 |
| `frameCount` (وسيط) | 249 | 178 | 323 |

هذه الأرقام كارثية بالمقاييس الحقيقية (P50 = 66ms للإطار)، وهذا متوقع: محاكي بمعالج رسوميات
برمجي، بلا ملف أساسي، وبناء R8. **لا تصلح أساسًا للمرحلة 1.**

### تقليب الصفحات (`readerPageTurn`)

**لم تكتمل.** جُرّبت طريقتان:

1. `UiObject2.fling`: ينتظر 5 ثوانٍ لسكون الواجهة، وحركة تقليب الصفحة على المحاكي لا تسكن داخل
   هذه النافذة، فكل تقليبة تستهلك ~5 ثوانٍ. لم تنتهِ التكرارة الأولى في ~18 دقيقة.
2. `UiDevice.swipe` (بلا انتظار سكون): توقّف داخل
   `androidx.test.uiautomator.InteractionController.swipe` (حقن اللمس الأصلي) ولم يعد؛ أظهر
   `trace_00` أن خيط الاختبار عالق هناك. المحاكي لا يستجيب لحقن اللمس بالسرعة الكافية.

الشيفرة موجودة وجاهزة للتشغيل على جهاز حقيقي؛ الرحلتان الأخريان أثبتتا أن بقية الحلقة سليمة.

## 4. الجهاز والبناء

| | |
|---|---|
| الجهاز | محاكي `sdk_gphone64_x86_64` (AVD `almaktaba_bench`)، API 35، x86_64 |
| GPU | `swiftshader_indirect` (برمجي) |
| البناء | `benchmark`، R8 + shrink، `profileable`، توقيع debug |
| التطبيق | `versionName 1.0.1`، `versionCode 2` |
| البيانات | 1208 كتابًا، 3 مجلدات، 5 أغلفة محذوفة |
| CBR | لم تُولَّد: لا يوجد كاتب RAR على المضيف (`rar` غير مثبّت) |

## 5. ما لم ينجح ولماذا

1. **لا جهاز حقيقي.** هذا هو الحاجز الجوهري. الخطة تشترط جهازًا حقيقيًا، Release + R8،
   والمتاح محاكي فقط. كل الأرقام أعلاه `authoritative: false`.
2. **المحاكي غير مستقر.** تعرّض للقتل عدة مرات (OOM) بسبب مشاركة المضيف (14GB) مع محاكي
   مشروع آخر وGradle daemon. أُعيد تشغيله أكثر من مرة، وظهرت حوارات ANR لـ Pixel Launcher
   وSystem UI. هذا يجعل حتى الفحص الدخاني غير موثوق.
3. **رحلة القارئ لم تكتمل** بسبب مهلة `fling` (5s) كما هو موضح.
4. **بيانات CBR ناقصة:** 1200 بدل 1205 لأن `rar` غير متاح. الرحلات الثلاث لا تعتمد على CBR.
5. **15 اختبارًا في `format-pdf` يفشل على هذا المضيف** بـ `UnsupportedClassVersionError`:
   `pdfiumandroid 2.0.3` بايت‑كود Java 21 (class 65)، وJDK الوحيد المتاح للبناء هو 17
   (class 61). هذا **ليس انحدارًا من هذه المرحلة** (لم تُمَس `format-pdf`)، وهو قيد بيئة.
   بقية الاختبارات: **628/643 ناجحة، صفر فشل**. المجموع الكلي ما زال **643**.

## 6. كيف تُعاد

```bash
# 1) بيانات الاختبار
python3 scripts/make-fixtures.py

# 2) بناء نسخة القياس وتثبيتها وبذر المكتبة (جهاز حقيقي موصول)
scripts/seed-library.sh

# 3) تهيئة الجهاز وتشغيل الرحلات الثلاث وجمع الأساس
scripts/run-benchmarks.sh --authoritative
```

على محاكٍ للفحص الدخاني فقط:

```bash
./gradlew :macrobenchmark:connectedBenchmarkAndroidTest \
  -Pbenchmark.suppressEmulator=true
```

`-Pbenchmark.suppressEmulator=true` هو الخروج الوحيد المسموح لرفض `androidx.benchmark` للمحاكي،
وهو **غير مفعّل افتراضيًا** حتى لا يُنتج أحد أساسًا من محاكٍ بالخطأ. الجامع يضع
`authoritative: false` تلقائيًا لأي جهاز محاكٍ.

## 7. بوابة المرحلة 0

| الشرط | الحالة |
|---|---|
| الوحدتان تبنيان | ✅ |
| الرحلات الثلاث تعمل | ⚠️ رحلتان تعملان؛ الثالثة لم تكتمل على المحاكي |
| أرقام مستقرة (تباين < 10% بين تشغيلين) | ❌ لم تُقَس مرتين على جهاز مستقر |
| `docs/perf/baseline.json` | ✅ موجود، لكنه `authoritative: false` |
| لا تحسين بعد | ✅ |

**البوابة غير مجتازة.** المطلوب لإغلاقها: جهاز حقيقي واحد، وتشغيل
`scripts/run-benchmarks.sh --authoritative` مرتين متتاليتين، ثم مقارنة التباين. بعدها فقط
تبدأ المرحلة 1 (Baseline Profile).

## 8. الخطوات التالية

1. وصّل جهازًا حقيقيًا (أو وفّر محاكيًا مخصصًا بموارد كافية ومستقرة).
2. `scripts/seed-library.sh` ثم `scripts/run-benchmarks.sh --authoritative` مرتين.
3. أعد تشغيل رحلة القارئ؛ إن تكرر انتهاء المهلة، قلّل `waitForIdle` أو استخدم لمسة بدل
   `fling` بعد قياس الفرق — لكن لا تغيّر الرحلة قبل أن تُقاس على الجهاز.
4. بعد اجتياز البوابة: المرحلة 1 (توليد Baseline Profile وربطه بالـ APK وCI).
