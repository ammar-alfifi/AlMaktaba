# تقرير الأداء — المرحلة 0: حلقة القياس

> **حالة المرحلة: الحلقة مكتملة على المحاكي، والبوابة المعتمدة غير مجتازة.** الرحلات الثلاث
> أنتجت أرقامًا على `emulator-5556` مرتين، وفروق المقاييس الرئيسية أقل من 10%. لكن الخطة تقبل
> **جهازًا حقيقيًا فقط** كأساس معتمد؛ لذلك `docs/perf/baseline.json` يحمل قصدًا
> `authoritative: false`. لا تحسينات في هذه المرحلة.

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
| مقارنة التشغيلين | `scripts/compare-baselines.py` | فروق P50/P90/P99 وبوابة 10% بين تشغيلين متتاليين |

### الثوابت التي تحققت

- **صفر صلاحيات:** لم تُضف أي صلاحية؛ `INTERNET` غائب.
- **`core-domain` JVM صِرفة:** لم تُمَس.
- **`feature/*` لا تعتمد على `format/*`:** لم تُمَس.
- **Hilt كما هو:** لم يُمَس.
- **لا اعتماديات جديدة خارج المصرّح:** `androidx.benchmark` 1.5.0، `androidx.baselineprofile` 1.5.0، `androidx.test.uiautomator` 2.4.1، `androidx.test:runner` 1.7.0، `androidx.profileinstaller` 1.4.1.
- **`room.generateKotlin=false`** والتراخيص: لم يُمَسّا.

## 2. البروتوكول

- نوع البناء: `benchmark` = `initWith(release)`، نفس R8 و shrink، `isProfileable = true`،
  `isDebuggable = false`، توقيع debug محلي. **`profileable` ليس في `release` المشحون.**
- 10 تكرارات لكل رحلة + إحماء واحد، وتشغيلان متتاليان كاملان.
- المقاييس: `StartupTimingMetric` + `FrameTimingMetric` + `MemoryUsageMetric(Mode.Max)`.
- `CompilationMode.None()` — لا ملف أساسي بعد؛ المرحلة 1 تنقله إلى
  `Partial(BaselineProfileMode.Require)`.
- الجهاز: محاكي AOSP `emu64x`، API 35، x86_64، 4 أنوية/4GB، GPU مضيف
  (AMD Radeon 820M / radeonsi) — **غير معتمد**.

## 3. الأرقام (التشغيل الثاني؛ التشغيل الأول محفوظ في `baseline-run1.json`)

### الإقلاع البارد (`coldStartup`)

| المقياس (ms) | P50 | P90 | P99 | أدنى | أقصى |
|---|---:|---:|---:|---:|---:|
| `timeToInitialDisplayMs` | 161.857 | 181.621 | 187.307 | 151.288 | 187.938 |
| `timeToFullDisplayMs` | **291.537** | 304.225 | 321.648 | 268.693 | 323.584 |

### تمرير المكتبة (`libraryScroll`، 1200 كتاب)

| المقياس (ms) | P50 | P90 | P95 | P99 |
|---|---:|---:|---:|---:|
| `frameDurationCpuMs` | **2.719** | 3.950 | — | 5.108 |
| `frameOverrunMs` | -12.385 | -11.236 | — | -8.614 |

| الذاكرة | P50 | P90 | P99 | أدنى | أقصى |
|---|---:|---:|---:|---:|---:|
| `memoryRssAnonMaxKb` | 115,680 | 125,236 | 130,254 | 102,808 | 130,812 |
| `memoryHeapSizeMaxKb` | 13,656 | 14,385 | 15,204 | 12,835 | 15,295 |
| `frameCount` (وسيط) | 950.5 | 962 | 962 | 905 | 962 |

### تقليب الصفحات (`readerPageTurn`، CBZ من 100 صفحة)

| المقياس (ms) | P50 | P90 | P95 | P99 |
|---|---:|---:|---:|---:|
| `frameDurationCpuMs` | **3.810** | 7.886 | — | 18.569 |
| `frameOverrunMs` | -4.081 | -0.356 | — | 3.848 |

| الذاكرة | P50 | P90 | P99 | أدنى | أقصى |
|---|---:|---:|---:|---:|---:|
| `memoryRssAnonMaxKb` | 304,258 | 305,004 | 307,600 | 288,996 | 307,888 |
| `memoryHeapSizeMaxKb` | 52,310 | 52,485 | 52,501 | 52,264 | 52,503 |
| `frameCount` (وسيط) | 848 | 863.1 | 863.9 | 793 | 864 |

هذه أرقام محاكٍ بمعالج رسوميات مُترجَم، بلا ملف أساسي. **لا تصلح أساسًا للمرحلة 1.**

### إصلاح رحلة القارئ

`UiObject2.fling` و`UiDevice.swipe` كلاهما يمرّ عبر
`androidx.test.uiautomator.InteractionController`، الذي ينتظر إطار `Choreographer` في عملية
الاختبار — وهذه العملية بلا نافذة، فينتظر إلى الأبد (أو 5 ثوانٍ لكل تقليبة). استبدلتُهما بحقن
`input swipe` عبر `device.executeShellCommand(...)`: العملية منفصلة، واللمسة حقيقية، و
`FrameTimingMetric` ما زال يقيس إطارات التطبيق. تحققتُ يدويًا أن مؤشر الصفحة انتقل من
«١ من ١٠٠» إلى «٢ من ١٠٠» بعد تمريرة واحدة، وأن الرحلة أكملت 10 تكرارات.

## 4. الجهاز والبناء

| | |
|---|---|
| الجهاز | محاكي AOSP `emu64x` (AVD `almaktaba_bench`)، API 35، x86_64، 4 أنوية، 4096MB |
| GPU | مضيف: `AMD Radeon 820M (radeonsi, gfx1153, ACO)` عبر OpenGL ES translation |
| البناء | `benchmark`، R8 + shrink، `profileable`، توقيع debug |
| التطبيق | `versionName 1.0.1`، `versionCode 2` |
| البيانات | 1208 كتابًا، 3 مجلدات، 5 أغلفة محذوفة |
| CBR | لم تُولَّد: لا يوجد كاتب RAR على المضيف (`rar` غير مثبّت) |

## 5. التباين بين تشغيلين متتاليين

| الرحلة | المقياس الرئيسي | التشغيل 1 | التشغيل 2 | الفرق |
|---|---|---:|---:|---:|
| `coldStartup` | `timeToFullDisplayMs` P50 | 297.079 | 291.537 | **-1.9%** |
| `libraryScroll` | `frameDurationCpuMs` P50 | 2.895 | 2.719 | **-6.1%** |
| `readerPageTurn` | `frameDurationCpuMs` P50 | 3.916 | 3.810 | **-2.7%** |

المقاييس الرئيسية الثلاثة داخل حد 10%. لكن **ليس كل مقياس كذلك**: `frameDurationCpuMs` P99
لـ `libraryScroll` تحرّك -30.7%، و`memoryRssAnonMaxKb` P50 تحرّك -20.2%، وP99 للقارئ -13.7%.
الأسباب المرجّحة: ذاكرة التشغيل الأول كانت أدفأ بعد فحص دخاني سابق، وتcriptors المحاكي تُضغط
بتباين عالٍ. الفحص الكامل في `docs/perf/baseline.json` تحت `repeatability.checks`.

## 6. كيف تُعاد

```bash
# التحضير (مرة واحدة، وبعد كل تشغيل لأن connectedBenchmarkAndroidTest يعيد تثبيت التطبيق
# فيمسح بياناته):
python3 scripts/make-fixtures.py
scripts/seed-library.sh

# تشغيلان كاملان على محاكٍ للفحص الدخاني فقط:
./gradlew :macrobenchmark:connectedBenchmarkAndroidTest -Pbenchmark.suppressEmulator=true
python3 scripts/collect-baseline.py --output docs/perf/baseline-runN.json
scripts/seed-library.sh          # إعادة البذر بعد كل تشغيل
...

python3 scripts/compare-baselines.py docs/perf/baseline-run1.json docs/perf/baseline-run2.json --write
```

على جهاز حقيقي:

```bash
scripts/seed-library.sh
scripts/run-benchmarks.sh --authoritative   # مرتين
```

`-Pbenchmark.suppressEmulator=true` هو الخروج الوحيد المسموح لرفض `androidx.benchmark`
للمحاكي، وهو **غير مفعّل افتراضيًا**. الجامع يضع `authoritative: false` تلقائيًا لأي محاكٍ
(بما فيها صورة AOSP التي لا يحمل جهازها كلمة `sdk_gphone`).

## 7. بوابة المرحلة 0

| الشرط | الحالة |
|---|---|
| الوحدتان تبنيان | ✅ |
| الرحلات الثلاث تعمل | ✅ على المحاكي، 10 تكرارات لكل منها |
| أرقام مستقرة (تباين < 10% بين تشغيلين) | ✅ للمقاييس الرئيسية؛ ❌ لبعض الذيل/الذاكرة |
| `docs/perf/baseline.json` | ✅ موجود، `authoritative: false` |
| لا تحسين بعد | ✅ |
| **قياس معتمد على جهاز حقيقي** | ❌ **لم يحدث — البوابة غير مجتازة** |

**البوابة غير مجتازة.** المطلوب لإغلاقها: جهاز حقيقي واحد، وتشغيل
`scripts/run-benchmarks.sh --authoritative` مرتين متتاليتين، ثم مقارنة التباين. بعدها فقط
تبدأ المرحلة 1 (Baseline Profile).

## 8. ما لم ينجح ولماذا

1. **لا جهاز حقيقي.** الحاجز الجوهري؛ كل الأرقام `authoritative: false`.
2. **المحاكي تعرّض لانهيار GPU مرة** (`DisplaySurfaceGlContextHelper context was preempted`)
   أثناء التشغيل الثاني الأول، فأُعيد تشغيله وأُعيد التشغيل على نفس الإعدادات.
3. **المقاييس الذيلية والذاكرة غير مستقرة** بين التشغيلين على المحاكي (انظر §5).
4. **بيانات CBR ناقصة:** 1200 بدل 1205 لأن `rar` غير متاح. الرحلات الثلاث لا تعتمد على CBR.
5. **15 اختبارًا في `format-pdf` يفشل على هذا المضيف** بـ `UnsupportedClassVersionError`:
   `pdfiumandroid 2.0.3` بايت‑كود Java 21 (class 65)، وJDK الوحيد المتاح للبناء هو 17
   (class 61). هذا **ليس انحدارًا من هذه المرحلة**؛ 628/643 ناجحة، صفر فشل في الوحدات المُغيّرة.

## 8.1 الخطوات التالية

1. وصّل جهازًا حقيقيًا، ثم `scripts/seed-library.sh` و`scripts/run-benchmarks.sh --authoritative`
   مرتين.
2. قارن بالتشغيل الحالي، ثم افتح المرحلة 1: توليد Baseline Profile وربطه بالـ APK وCI.

---

## 9. ملحق: تحسين بيئة المحاكي (غير معتمد للقياس)

هذا الملحق يوثّق تحسين **أداة التطوير/التحقق البصري فقط**؛ لا يغيّر حكم المرحلة 0:
نتائج المحاكي تظل `authoritative: false`، والقياس المعتمد يتطلب جهازًا حقيقيًا.

### القياس قبل/بعد (نفس المضيف المحمّل، تمرير إعدادات في `com.android.settings`)

| المقياس | قبل (swiftshader_indirect، نواتان، 2GB، google_apis) | بعد (gpu host، 4 أنوية، 4GB، AOSP) |
|---|---:|---:|
| إطارات مرسومة | 104 | **252** |
| إطارات متلعثمة | 75% | **2.38%** |
| p50 | 57ms | **16ms** |
| p90 | 89ms | **16ms** |
| p95 | 101ms | **16ms** |
| إقلاع بارد | ~72s | **16s** |
| ذاكرة متاحة في الضيف | ~886MB | **2.6GB** |
| swap مستخدم في الضيف | ~950MB | **~22MB** |
| حمل المضيف (load avg) | 15.52 | **0.88** |
| حزم Google/GMS في الضيف | 82 | **0** |

القياس النهائي أُجري على `almaktaba_bench` بعد إعادة بنائه وتثبيت ضبط المضيف؛
`tvt35` أعطى أرقاماً قريبة (251 إطاراً، 7.17% jank، p90=34ms) قبل ضبط المضيف.
`dumpsys SurfaceFlinger` يُظهر `AMD Radeon 820M (radeonsi, gfx1153, ACO)` بدل SwiftShader.

### ما تغيّر

- تحديث emulator إلى 37.3.10 وplatform-tools إلى 37.0.3.
- صورة `system-images;android-35;default;x86_64` بدل `google_apis`.
- إعادة بناء `tvt35` و`almaktaba_bench` بنفس الاسم وبإعدادات ASCII صحيحة
  (4 أنوية، 4096MB، GPU=host، قسم بيانات دائم 8G، بلا كاميرا/صوت).
- `scripts/emu.sh` في tvt-app يستخدم الآن `-gpu host` بلا snapshot.
- `scripts/prepare-device.sh` يعطّل Wi-Fi/Bluetooth ويُصحّح `rotational=0` و`scheduler=none`
  و`read_ahead_kb` للأقراص الافتراضية داخل الضيف.
- الخطة الكاملة وسكربتات ضبط المضيف (تتطلب sudo، لم تُطبّق): `~/reports/`.

### حدود التحسين

- ضبط المضيف طُبّق فعلياً بصلاحية root عبر نافذة رسومية: `platform_profile=performance`
  (أنويتان حتى 4.56GHz و6 حتى 3.39GHz حسب تصميم الشريحة)، `governor=performance`،
  `EPP=performance`، `swappiness=10`، وإيقاف `tuned`. التراجع: `~/reports/host-tune-revert.sh`.
  **هذه الإعدادات قد لا تبقى بعد إعادة تشغيل المضيف**؛ أعد تشغيل `host-tune.sh` عند الحاجة.
- المحاكي مثبّت على الأنوية الفيزيائية 0-3 (`taskset -c 0-3`) كي تبقى 4-7 للبناء.
- حتى مع هذه التحسينات، المحاكي ليس جهاز قياس معتمدًا؛ بوابة المرحلة 0 في §7 ما زالت غير مجتازة.
