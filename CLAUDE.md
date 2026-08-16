# CLAUDE.md

Guidance for Claude Code (claude.ai/code) and any other agent or contributor working in this
repository. Read this file before touching code. Where this file and `README.md` disagree, check the
source — both are meant to be true, and if one is wrong it gets fixed rather than out-voted.

> **Not tax advice.** SteuerApp is a preparation aid a taxpayer runs on their own return. It renders
> no Hilfeleistung in Steuersachen within the meaning of the StBerG, is not a Steuerberatung service,
> and neither the project nor its contributors accept liability for any figure it produces. Every
> figure is an estimate with a stated direction of error and must be checked by the filer, who alone
> signs and submits, through their own Mein ELSTER. No ERiC, no transmission, no backend, no account.

**Read this first.**

- Pass `--rerun-tasks` on every Gradle command. A bare `./gradlew` prints `BUILD SUCCESSFUL`, runs
  nothing, and is the standing false-green trap here.
- Count tests from `app/build/test-results/testDebugUnitTest/*.xml`, never from the console.
- `JAVA_HOME` must point at a JDK 17–21. JDK 25 fails before compiling anything.
- **Public repository.** <https://github.com/walidhemati/SteuerApp>. Anything you commit is public and
  permanent — never commit a key, a real receipt, or personal data.
- Money is `Long` cents, and income deductions and tax credits are never summed. Rates are integer
  basis points on the tariff side but integer *whole percent* in `TaxRule` — read
  [Money, rates and numeric types](#money-rates-and-numeric-types) before touching either.

## What this is

**SteuerApp** — a German personal income-tax receipt collector and return preparer. Android only,
Kotlin/Compose, single Gradle module, **single user**, sideloaded APK. It photographs receipts, OCRs
them on-device with ML Kit, **proposes** a per-receipt deductibility classification against a rules
corpus together with the § of the EStG it relies on, for the user to check, and generates a
categorised PDF plus a Mein-ELSTER field mapping. Since the v4 work it also answers the question the
deduction sums do not — **what the collected receipts are worth in euros**: it applies the §32a
tariff twice, with and without the deductions the Finanzamt would not grant anyway, adds
Solidaritätszuschlag and Kirchensteuer, and reports the difference. Alongside that it carries the
§149 AO filing deadlines, the Steuerberater-side document checklist (marking which papers the
Finanzamt already holds via the vorausgefüllte Steuererklärung), and a Pflichtveranlagung check. It
is a **preparer, not a filer**: no ERiC integration, no backend, no transmission to the Finanzamt, no
account of any kind. The user files themselves via their own Mein ELSTER.

The repository is being prepared for public release as FOSS ahead of a funding-application window
(1 October – 30 November 2026). That deadline is why the [Next up](#next-up) list is ordered the way
it is. It does not license lowering the evidence bar anywhere in this file.

---

## Status — keep this current

| Field | Value |
|---|---|
| Version | `versionName 1.0` / `versionCode 1` (`app/build.gradle.kts`) |
| Branch | `main` (only branch; no branches have been cut yet) |
| Last updated | 2026-08-16 (build, tests, release-variant build and repo docs all re-verified that day) |
| Build | `:app:assembleDebug` **succeeds** on JDK 21 → `app/build/outputs/apk/debug/app-debug.apk`, 84.8 MiB (debug, unminified, unstripped native libs). 0 Kotlin compiler warnings. `:app:assembleRelease` also succeeds → `app-release-unsigned.apk`, 77.7 MiB, **unsigned**. |
| Unit tests | **352 tests / 0 failures / 0 errors / 0 skipped**, 12 test classes, 2.6 s of test execution. Counted from `app/build/test-results/testDebugUnitTest/*.xml` after `--rerun-tasks` on 2026-08-16. |
| Instrumented tests | **5 tests, 0 failures** on `Medium_Phone_API_36.0`, 2026-08-16 — `app/src/androidTest/`, one class (`OcrPipelineInstrumentedTest`). They exist for one reason: ML Kit only runs on a real Android runtime, so `OcrService` is the one component the JVM suite cannot cover. Run with `:app:connectedDebugAndroidTest`; **not** part of CI, which has no emulator. |
| Room schema version | **4**, with `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, no `fallbackToDestructiveMigration`, `exportSchema = false` |
| Last device/emulator verification | 2026-08-12, emulator `Medium_Phone_API_36.0` (API 36). No verification on physical hardware, ever. |
| Repo state | Public on GitHub since 2026-08-16 (`walidhemati/SteuerApp`, default branch `main`). Licensed **Apache-2.0** (`LICENSE`), with `NOTICE` disclosing the proprietary ML Kit dependency. `CONTRIBUTING.md`, `SECURITY.md`, `PRIVACY.md`, two issue templates and GitHub Actions CI (JDK 17 + 21) all present. |
| Code size | 59 main sources / 12,156 lines; 12 test sources / 6,043 lines; 3,381 comment lines in `main` — ~28 % of all lines, ~30 % of non-blank lines, deliberately. |

**Known build warnings:**
1. ~~`bundesland_hinweis` non-positional format warning.~~ **Fixed 2026-08-16** with
   `formatted="false"` on that element — the string carries two literal `%` signs ("8 %", "9 %") and
   takes no format arguments, so positional arguments were never an option. Build re-verified clean
   afterwards. Any future string with a literal `%` and no arguments needs the same attribute.
2. `:app:stripDebugDebugSymbols` — cannot strip `libmlkit_google_ocr_pipeline.so`, `libsqlcipher.so`,
   `libandroidx.graphics.path.so`, `libimage_processing_util_jni.so`, `libsurface_util_jni.so`. Benign
   for debug; it is why the debug APK is ≈85 MiB. Still present, and expected.

### Works and verified

Verified means observed running, not merely compiled (see the maintenance protocol below).

- The 352 JVM unit tests pass from a forced re-run; the domain layer (`tax/`, `ocr/`) is genuinely
  covered, 11 of 12 test files sit there.
- On `Medium_Phone_API_36.0`, 2026-08-12: the app launches; `MIGRATION_3_4` upgrades a real v3
  database with no data loss; the new profile fields round-trip through SQLCipher; the tariff
  estimate matches hand calculation (60.000 € zvE 2025 → 14.415 € ESt, 523 € saved on 1.348 € of
  additional deductions, Soli 0 below the Freigrenze); the deadline dates and day counts are right;
  the CameraX preview starts; a 3-page PDF generates.
- A debug APK builds and installs.

### Built but unverified

- **The OCR path with a real photograph.** Still never done. As of 2026-08-16 the pipeline *has* been
  exercised end to end against genuine ML Kit output — `OcrPipelineInstrumentedTest` renders a receipt
  to a bitmap, runs the real recogniser, then the parser, then the classifier — and that immediately
  found a defect (see Known gaps). The 41 JVM tests in `ReceiptTextParserTest` still only see typed
  text. But a rendered bitmap is the easiest input an OCR engine ever gets: a camera capture adds
  skew, blur, uneven lighting, shadow, paper curl and thermal-print fade, none of which has been
  tested. The camera *preview* works; no photograph has been through OCR → parser → classifier.
- **The Claude/AI path against the live API.** The code, schema and error handling exist and are
  unit-tested at the coordinator level, but there is no record of an end-to-end call.
- **`MIGRATION_1_2` and `MIGRATION_2_3` on a device.** Only `3_4` has an emulator verification on
  record.
- **PDF sharing via `FileProvider`.** Generation was observed; the share intent was not.
- **`DataWiper.wipeAll()` on a device.** Reached from Settings → **„Alle Daten löschen"**
  (`R.string.alle_daten_loeschen`, `strings.xml:15`; confirm dialog → `wipeAll` → `finishAffinity`,
  `SettingsScreen.kt`). Unit-untested and unobserved; it is destructive by design.
- **The release build type — compiles, but has never been installed or run.** First built
  2026-08-16: `:app:assembleRelease --rerun-tasks` succeeds in ~86 s and produces
  `app-release-unsigned.apk`, 77.7 MiB, and `lintVitalRelease` passes. But `isMinifyEnabled = false`
  and there is **no `signingConfigs` block at all**, so the artefact is exactly what its name says —
  unsigned, and therefore not installable without signing it yourself. No release APK has ever been
  put on a device. Only debug-signed builds have ever run.

### Next up

Publication-critical items first (1–7), then the two largest standing technical risks (8–9).

1. ~~`LICENSE`.~~ **Done 2026-08-16: Apache-2.0.** The canonical text is in `LICENSE`
   (`Copyright 2026 Walid Hemati`) and `NOTICE` records the dependency licences. The one that matters:
   `com.google.mlkit:text-recognition` is a **proprietary** Google binary under the ML Kit terms, not
   FOSS — Apache-2.0 covers this repository's source but not that binary, so a fully free build would
   need a different OCR engine. Everything else (AndroidX/Compose/Room/CameraX, Tink,
   OkHttp/Retrofit, kotlinx) is Apache-2.0; SQLCipher Community is BSD-style; JUnit is EPL-1.0 and
   test-only. **Update `NOTICE` whenever a dependency is added or upgraded** — a stale licence
   inventory on a public repo is worse than none, because it reads as a checked claim.
2. ~~`git init` plus one reviewed initial commit.~~ **Done 2026-08-16.** `.kotlin/` was added to
   `.gitignore` first; `local.properties`, `*.keystore`, `*.jks`, `apikeys.properties`, `app/build/`
   and the APK were all confirmed excluded (92 files / 1.2 MB staged); a secret-pattern scan over the
   staged content found no key material. Commits are authored as
   `walidhemati@users.noreply.github.com` — keep it that way rather than the Shikenso work address,
   since this is personal side work and commit metadata is public and permanent.
3. ~~CI (GitHub Actions).~~ **Done 2026-08-16** — `.github/workflows/ci.yml`. Matrix over JDK 17 and
   21, `--rerun-tasks` on every Gradle invocation, test-results XML uploaded per JDK. It fails on:
   any Kotlin `w:` warning, any test failure or error, **an XML-file count that does not equal the
   test-source count** (a class that silently fails to run produces no XML and no complaint), and a
   test total in the Status table above that disagrees with the XML — so this file cannot drift from
   reality unnoticed. The `versionCode`-without-a-Version-history-row gate is **not** implemented
   yet; add it when the first bump happens. Do not add JDK 25 to the matrix expecting it to work.
4. ~~`PRIVACY.md`, `SECURITY.md`, `CONTRIBUTING.md`.~~ **Done 2026-08-16.** `SECURITY.md` carries the
   API-key threat-model caveat (the pattern does not survive store distribution), the `DataWiper`
   Keystore-entry residual, and the unsigned-release fact. `PRIVACY.md` is German with an English
   summary and names Anthropic as a US third-country recipient on the opt-in path. `CONTRIBUTING.md`
   is the ten rules a first PR would break, plus the false-green trap; it points here rather than
   duplicating.
5. ~~Two issue templates.~~ **Done 2026-08-16** — `.github/ISSUE_TEMPLATE/`. "Steuerregel falsch oder
   veraltet" requires the §, the Veranlagungszeitraum, a primary-source URL and expected-vs-actual.
   "Beleg falsch eingestuft" requires **anonymised** OCR text and asks explicitly for no photograph —
   the privacy-safe way to collect the one thing the project most lacks, real ML Kit output. Route
   security reports away from public issues via `config.yml`.
6. ~~Fix the README drift.~~ **Done 2026-08-16.** The intro now covers the euro estimate, the §149 AO
   deadlines and the checklist; the engine story is no longer inverted (local classifier first, AI
   optional and off, with the Settings toggle named); the Steuerprofil step names the fields that
   actually matter and says what breaks without them; the €4.500 Höchstbetrag is described as a
   warning rather than an applied cap; JDK guidance is 17–21-not-25; `local.properties` and a test
   command are in the build section; the wrapper-regeneration step is gone; and the Datenschutz
   section now matches the in-app string. "Build it yourself and sideload the debug APK" is stated.
7. ~~Fix `bundesland_hinweis`.~~ **Done 2026-08-16**, see Known build warnings above.
8. **Reunite amounts with their labels, then get a real photograph through the OCR path.** The
   `androidTest` source set now exists and immediately earned its keep: ML Kit detaches an amount from
   its label depending on layout, so `labourCostCents` and `vatCents` come back null on an invoice
   that states them plainly, and §35a is then computed on the gross. Fix that first — `OcrService`
   returns only `visionText.text` and throws away the per-block bounding boxes that would let a label
   and an amount on the same baseline be rejoined. Then get a **real photograph** through the path:
   a physical device, or `-camera-back webcam0`. Until that happens, nothing may describe the OCR path
   as verified against real captures.
9. **Decide the signing story.** The build half is done: `:app:assembleRelease` was run for the first
   time on 2026-08-16 and succeeds, `lintVitalRelease` included — so the release variant compiles and
   the question is purely distribution. It emits `app-release-unsigned.apk` (77.7 MiB), which cannot
   be installed as-is. The README now states that building it yourself and sideloading the **debug**
   APK is the only supported route, which is honest but is not a distribution story. Choose one:
   add a `signingConfigs` block reading credentials from `~/.gradle/gradle.properties` or CI secrets
   (**never** a keystore in the repo — `*.jks`/`*.keystore` are gitignored and must stay that way),
   or keep debug-sideload and say so permanently. Also decide `isMinifyEnabled`: it is `false`, so
   nothing is shrunk or obfuscated and the release APK is only ~8 % smaller than the debug one.

---

## Maintenance protocol

**This file is updated on every version bump, on every branch, and in the same edit as any code
change that invalidates a Status row.** Editing code without updating the Status block leaves this
file lying to the next agent, and this file is the first thing the next agent reads. Treat a stale
Status block as a defect of the same severity as a failing test.

**On any code change.** If the change alters a number or a claim in the Status block — build result,
test counts, Room schema version, code size, repo state, device verification — update that row and
`Last updated` **in the same edit**. This trigger binds today, with no git and no branches: there is
no branch to hang the update on, so it hangs on the edit itself.

**On a new branch.** Set the `Branch` field in the Status table, and add a `### Branch: <name>` entry
under [Branch log](#branch-log) stating its purpose, the scope of the change, and exactly what must
be re-verified before it merges (which tests, which screens, which migration path). Branch names are
`kind/short-slug` with `kind` one of `feat`, `fix`, `docs`, `chore`, `tax` (`tax/` for anything
touching `TaxRuleTable` or `TaxYearConstants`). Delete the entry when the branch merges and fold
anything durable — a new invariant, a new gap, a corrected number — into the main body of this file.
If a branch is abandoned, delete its entry and say so in one line in the next Version history row.

**On a version bump.** `versionName` is semver-ish `MAJOR.MINOR` (`MAJOR` on a Room schema break or
a change in what the app claims to compute, `MINOR` otherwise); `versionCode` is monotonic `+1` and
never reused. Bump both in `app/build.gradle.kts`, append a row to
[Version history](#version-history), refresh the entire Status block (build result, test counts, Room
schema version, last device verification, repo state), and once git exists, tag the commit
`v<versionName>` and name that tag as the rollback point in the same row.

**Definition of done for any change.** Before you call work finished: `:app:testDebugUnitTest
--rerun-tasks` counted from the XML with 0 failures/0 errors; `:app:compileDebugKotlin --rerun-tasks`
printing no `w:` line; every [invariant](#invariants-you-must-not-break) the change touches re-read
and still true; the Status block updated; and any new caveat added to
[Known gaps](#known-gaps--read-before-claiming-anything-works) rather than left in a commit message.

**Evidence rule — the one that matters.** You may write a test count, a build status, or the word
"verified" into this file only after running the command yourself and reading its output. Not from
memory, not from a previous session's summary, not from what this file said before.

Never trust gradle's console. `./gradlew :app:testDebugUnitTest` prints `BUILD SUCCESSFUL` with
everything `UP-TO-DATE` and executes **no tests at all**. A green console is not evidence. Always
pass `--rerun-tasks`, and always count from the XML:

```bash
export JAVA_HOME=/path/to/your/jdk-21    # any JDK 17–21; JDK 25 fails, see the JDK note below
./gradlew :app:testDebugUnitTest --rerun-tasks
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/*.xml |
  awk -F'"' '{t+=$2;s+=$4;f+=$6;e+=$8} END {print "tests="t,"skipped="s,"failures="f,"errors="e}'
# expected today: tests=352 skipped=0 failures=0 errors=0
```

Also check that the number of XML files equals the number of `.kt` files under `app/src/test/`
(currently 12 = 12). A test class that silently failed to run produces no XML and no complaint.

Compiler warnings need the same treatment. The old documented command
(`./gradlew :app:assembleDebug -q 2>&1 | grep "^w:"`) is a false green: without `--rerun-tasks`,
`compileDebugKotlin` stays `UP-TO-DATE` and prints nothing whether or not warnings exist. Use
`./gradlew :app:compileDebugKotlin --rerun-tasks -q 2>&1 | grep '^w:'` — it must print nothing.

**What "verified" means here.** Run on a real device or emulator — not merely compiled, not merely
unit-tested. "It compiles", "the tests pass" and "it works on device" are three different claims with
three different artefacts behind them (the compile log, the XML counts, the AVD name and date), and
this file must never blur them. Record the AVD or device and the date, as the `MIGRATION_3_4` line
does. Anything you cannot back with its artefact goes under "Built but unverified".

---

## Quick start / Commands

```bash
# One-time: create local.properties in the repo root (required, gitignored, never committed)
echo "sdk.dir=/path/to/your/Android/Sdk" > local.properties

export JAVA_HOME=/path/to/your/jdk-21   # any JDK 17–21; JDK 25 fails, see the JDK note below

./gradlew :app:assembleDebug --rerun-tasks                       # compile + debug APK
./gradlew :app:testDebugUnitTest --rerun-tasks                   # all JVM unit tests
./gradlew :app:testDebugUnitTest --tests "*RulesEngineTest*"     # one class
./gradlew :app:testDebugUnitTest --tests "*RulesEngineTest.2025 commute*"   # one test
./gradlew :app:compileDebugKotlin --rerun-tasks -q 2>&1 | grep '^w:'       # warnings; must be empty
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Timings on the reference machine: `testDebugUnitTest --rerun-tasks` ≈ 14 s end-to-end (of which only
2.6 s is test execution; the rest is KSP + Kotlin compile), `assembleDebug --rerun-tasks` ≈ 43 s cold
including daemon startup, 11–12 s warm.

**JDK.** The build sets `sourceCompatibility` / `targetCompatibility` / `jvmTarget` to **17** but
declares no `jvmToolchain`, so it *targets* Java 17 bytecode while compiling on whatever JDK Gradle
runs on. **Verified on JDK 21 (21.0.11) — that is the only version exercised here**; the reference
machine has exactly two JDKs installed, 21 and 8. JDK 17–21 should therefore work, but 17–20 have
never been run against this tree and 22–24 are untested. **JDK 25 definitively fails** (below). Do
not "fix" the missing toolchain by pinning 17 — that would break setups without a JDK 17 installed,
including this one.

**Do not use `JAVA_HOME=/snap/android-studio/current/jbr`,** which older notes in this project
recommend. The snap rolled forward and `current` now resolves to a JBR **25.0.2**, whose version
string the IntelliJ `JavaVersion` parser bundled in Kotlin 2.0.21 / Gradle 8.9 cannot parse: the
build dies with `IllegalArgumentException: 25.0.2` before compiling anything. It is also a
snap-revision path — not reproducible for anyone else and machine-specific, which is what a public
repo must not depend on.

**`local.properties`** with `sdk.dir` is required by AGP and is gitignored. It is the first thing a
fresh clone will trip over; it holds no secrets, but it does leak a local path, so never commit it.

**Toolchain:** Gradle 8.9 wrapper (`gradle-8.9-bin.zip`, no `distributionSha256Sum` pinned),
AGP 8.7.3, Kotlin 2.0.21, KSP 2.0.21-1.0.27, Compose BOM 2024.10.01, compileSdk/targetSdk 35,
minSdk 26 (Android 8.0). Dependencies are pinned in `gradle/libs.versions.toml` — add libraries
there, never inline in `build.gradle.kts`, and never with a dynamic (`+`) version. There is no lint
configuration (no `lint {}` block, no `lint.xml`, no ktlint/detekt/spotless). Almost every test is a
plain JVM JUnit 4 test, which is precisely why the tax layer is kept free of Android imports; the one
exception is `app/src/androidTest/`, which exists solely because ML Kit cannot run on the JVM.
**Anything testable without a device belongs in `test/`, not there** — instrumented tests are slower,
need an emulator, and are not run by CI. The JVM test dependency is `junit:junit:4.13.2` alone — no
Robolectric, no MockK, no Truth, no coroutines-test; `androidTest` adds only `androidx.test` runner,
`ext:junit` and `core-ktx`.

`gradle/wrapper/gradle-wrapper.jar` is present and is the one binary that *should* be committed. Do
not regenerate the wrapper from whatever `gradle` happens to be on your PATH.

**This is a public git repository** — <https://github.com/walidhemati/SteuerApp>, default branch
`main`, published 2026-08-16. Everything you commit is world-readable and permanent: a key, a real
receipt or a personal detail cannot be taken back by a later commit, only by a history rewrite on a
repo that may already have been cloned. Check `git status` before committing rather than reaching for
`git add -A`, and keep `.gitignore` ahead of anything that generates output. Commits are authored as
`walidhemati@users.noreply.github.com`; this is personal side work, so do not switch that to the
Shikenso address. Do not force-push `main`.

---

## Architecture

Single module `:app`, single package root `de.hemati.steuerapp`, 15 packages, 59 Kotlin files.

| Package | Files | LOC | What lives here |
|---|---:|---:|---|
| *(root)* | 3 | 140 | `SteuerApp` (Application), `MainActivity`, `ServiceLocator` |
| `analysis` | 2 | 277 | Engine-neutral verdict type + local/AI routing |
| `api` | 7 | 435 | Anthropic Messages API client — the entire optional path |
| `data/db` | 8 | 502 | Room + SQLCipher entities, DAOs, migrations |
| `data/model` | 3 | 126 | `DeductionCategory`, `TaxEffect`, `VerdictSource` |
| `data/prefs` | 1 | 55 | `AppPreferences` — plain, unencrypted settings |
| `data/repo` | 2 | 45 | Flow/suspend facades over the DAOs |
| `ocr` | 2 | 245 | On-device ML Kit OCR + `ReceiptTextParser` |
| `pdf` | 1 | 884 | `TaxReturnPdfGenerator` on raw `Canvas`, no third-party PDF lib |
| `security` | 5 | 289 | Tink / Keystore / SQLCipher key handling, `DataWiper` |
| `tax` | 12 | **5125** | The German income-tax domain core |
| `ui/navigation` | 1 | 121 | `Routes` + `AppNavGraph` |
| `ui/screens` | 7 | 2992 | Capture, TaxReturn, TaxProfile, ReceiptDetail, Documents, Settings, ReceiptList |
| `ui/theme` | 1 | 53 | Material 3, dynamic color deliberately disabled |
| `viewmodel` | 4 | 867 | ViewModels + UI state machines |

`AndroidManifest.xml` requests exactly two permissions — `CAMERA` and `INTERNET` — declares
`uses-feature camera required="false"`, sets `allowBackup="false"`, and registers one non-exported
`FileProvider` on authority `de.hemati.steuerapp.fileprovider`, which must stay in sync with
`FILE_PROVIDER_AUTHORITY` in `TaxReturnScreen.kt`.

### The classification pipeline — and its central inversion

```
CameraX → ImageCrypto (.enc on disk)      ← the image NEVER leaves the device
        → OcrService (ML Kit, on-device)
        → ReceiptTextParser  (date, vendor, gross, VAT — heuristic, best-effort)
        → ReceiptClassificationCoordinator
             ├── LocalClassifier          ← ALWAYS runs, first, unconditionally
             └── ReceiptAnalyzer (Claude) ← ONLY if user enabled AI *and* a key exists
        → ReceiptEntity (Room + SQLCipher)
```

The single most important design fact: **the local rules classifier is the default and the floor
under every branch.** `ReceiptClassificationCoordinator.classify()` computes the local verdict
*before it reads any preference*: the local classification is the first statement in the function,
above the `if (!isAiEnabled()) return@withContext …` guard, and the ordering is annotated in the
source with a greppable `INVARIANT:` comment. Do not reorder those two statements.
`LocalClassifier.classify()` has no failure path: non-nullable return type, no `throw` and no `!!` on
any path, degrading to `NICHT_ABSETZBAR` with `UNKNOWN_CONFIDENCE = 0.10` and a German explanation.
The Claude path is an optional enhancement layered on top, never the floor.

`AppPreferences.DEFAULT_AI_ENABLED = false`, which is also what an existing install lands on after an
upgrade, so nobody's receipt text starts leaving the device because they updated the app. When AI is
enabled and then fails — no key, network error, parse error — the local verdict is used and the user
gets a non-blocking German notice, never an error state. The only two surviving
`CaptureUiState.Error` branches are image-encryption failure and OCR failure; classification cannot
reach them, because the coordinator returns an `AnalysisOutcome` on every path.

When both engines produce a verdict, **the AI verdict wins unconditionally** — the user performed two
deliberate acts to enable it, and the two confidence numbers are not commensurable (Claude
self-reports; the local engine measures rule-match strength against a hard `MAX_CONFIDENCE = 0.90`,
further capped by `SINGLE_SIGNAL_CAP` 0.45, `AMBIGUOUS_CAP` 0.50, `NO_PROFILE_CAP` 0.60,
`UNTABULATED_YEAR_CAP` 0.70, `SECTION_35A_UNPROVEN_CAP` 0.40 and `CASH_PAYMENT_CAP` 0.40). The one
qualifier: the win is gated on `result.verdict.isUsable()`, so a schema-shaped but content-free
response falls back to local as `FAILED_PARSE` — an empty shell is not a verdict. The local verdict
is retained in `AnalysisOutcome.localAssessment` so the choice stays auditable, every receipt stores
`verdictSource` (LOCAL / AI / MANUAL), and the UI shows the provenance.

`ReceiptAssessment` is the engine-neutral finished assessment (`fromLocal` / `fromClaude`) and the
only type downstream code sees, which is what keeps the Claude wire type from leaking past `api/`.

### The tax layer (`tax/`) — pure Kotlin, no Android imports

Keep it that way; it is what makes the money math unit-testable. The only non-project imports across
all 12 files are `java.math.BigDecimal/MathContext/RoundingMode` and
`java.time.DayOfWeek/LocalDate/Month/YearMonth/temporal.ChronoUnit` (all fine at minSdk 26). Zero
`android.*` or `androidx.*`. Since there is no `androidTest` source set, an Android import here does
not make the logic awkward to test — it makes it untestable in this project.

There are two distinct halves, and the split is deliberate. `RulesEngine` is the only place they meet;
collapsing the split would drag tariff arithmetic into the classifier and make `IncomeTaxCalculator`
untestable without constructing receipts.

**What a receipt may be deducted as**

- **`TaxRuleTable`** (401 + `TaxRule.kt` 67) — year-keyed rule sets `RULES_2025` (9 rules) and
  `RULES_2026` (10), each citing its §. `knownYears = setOf(2025, 2026)`, with
  `isTabulated()` / `effectiveYear()` implementing an **explicit, never silent** fallback to the
  closest tabulated year. `TaxRule.verified` is true only for anchors actually checked against a
  primary source (EStG on gesetze-im-internet.de, or a BMF publication) recorded in `sourceNote`.
- **`ClassifierCorpus`** (986 lines) — the German vendor/keyword corpus as weighted signal groups
  (`SignalWeight` WEAK/MEDIUM/STRONG = 1/2/4), with normalisation, negation handling and negative
  keywords that veto. Signals are declared partly literally and partly through shared veto helpers
  (`privateSpendingVetoes`, `section35aVetoes`), so count them from the source, not from this file.
- **`LocalClassifier`** (446 lines) — scoring, vetoes, confidence caps. `MIN_CATEGORY_SCORE = 3`.

**What the state then does with the resulting income**

- **`TaxYearConstants`** (382) — the §32a Abs. 1 tariff zones and coefficients per year (a
  `TariffZone` sealed hierarchy), the SolzG Freigrenzen (2025: 19.950/39.900 €; 2026: 20.350/40.700 €)
  with the 5,5 % rate and 11,9 % Milderungszone, the §33 Abs. 3 table, a `Bundesland` enum carrying
  its Kirchensteuer rate in basis points (800/900) plus a display name, and the §6 Abs. 2 GWG limit
  (`GWG_NET_LIMIT_CENTS = 80_000`). Every rate **in this file** is integer basis points — other files
  use other units, see [Money, rates and numeric types](#money-rates-and-numeric-types). The statutory
  tariff coefficients are the only decimals, are **declared here** as `BigDecimal("…")` from string
  literals, and are **evaluated** only in `IncomeTaxCalculator`. Nothing is encoded here that the code does not
  compute with — Sparerpauschbetrag, Übungsleiterpauschale and Kinderfreibetrag are intentionally
  absent, because an unused constant is a number nobody re-verifies and eventually a wrong one
  somebody trusts. `knownYears` is kept identical to `TaxRuleTable.knownYears` and delegates its
  fallback to `TaxRuleTable.effectiveYear()`.
- **`IncomeTaxCalculator`** (478) — §32a including the double floor to whole euros and §32a Abs. 5
  splitting, Soli with its Nullzone/Milderungszone, Kirchensteuer, marginal and average rate,
  `TaxBurden`/`TaxSubject`, and `savingFromDeductionCents()`. The marginal rate is the **analytic
  slope of the applicable zone**, not a one-euro chord: a chord is wrong twice over — on assessed
  amounts it reports 0 or 10.000 bp because of the euro flooring, and on the unrounded polynomial it
  swallows the few cents by which the printed coefficients fail to meet at a boundary, which produced
  3.259 bp at a 2025 zvE of 68.480 € and 4.870 bp at a 2026 zvE of 69.878 € where the statute charges
  42 %.
- **`ZumutbareBelastung`** (239) — §33 Abs. 3, computed **stepwise** per BFH VI R 75/14 (19.01.2017).
  Applying the top percentage flat to the whole income would cost a user with 60.000 € and two
  children €664,70 of deduction (stepwise 1.735,30 € vs. flat 2.400 €).
- **`FilingDeadlines`** (463) — §149 Abs. 2/3 AO, the four-year Antragsveranlagung, §152 AO
  Verspätungszuschlag, and §355 AO with the **four**-day Bekanntgabevermutung (§122 Abs. 2 Nr. 1 AO as
  amended 01.01.2025 — it was three days before, and a stale value is a missed appeal). Takes "today"
  as a parameter and never calls `LocalDate.now()` internally, so weekend shifting and day counts can
  be tested against real calendar dates.
- **`DocumentChecklist`** (539) / **`MandatoryFilingCheck`** (292) — the Steuerberater-side document
  list keyed by `TaxpayerSituation` with an `availableViaVaSt` flag per item (which papers the
  Finanzamt already holds), and the Pflichtveranlagung test including the §46 Abs. 2 Nr. 1 EStG
  410 € boundary (it must *exceed* 410 €).
- **`RulesEngine`** (788) — pure `summarize()` producing `CategoryTotal`/`TaxReturnSummary`, plus
  `commuteAllowanceCents()` and `homeOfficeAllowanceCents()`, and `rulesPromptSummary`, which
  `PromptBuilder` embeds verbatim so the local rules and the model cite identical §§.
- **`AnlageMapping`** (44) — category → Mein-ELSTER Anlage/field target.

---

## Guidelines

Rules for anyone changing this code, human or agent. Every rule carries its *why*, because most of
them protect a load-bearing oddity that looks like something to clean up. Where a rule exists because
a real bug shipped, the bug is named.

### Invariants you must not break

**1. Income deductions and tax credits are different units and must never be summed.**
`DeductionCategory` carries a `TaxEffect`. Werbungskosten / Sonderausgaben / §33 reduce *taxable
income* (worth amount × marginal rate); §35a reduces *tax owed* one-for-one. `TaxReturnSummary`
therefore keeps `totalIncomeDeductionCents` and `totalTaxCreditCents` as two separate fields, and both
the UI card and the PDF print `tax_return_hinweis_einheiten` explaining they are not addable. **Real
bug:** a single combined total overstated the benefit and shipped into the ELSTER hand-off PDF the
user gives the Finanzamt. There is now exactly one place the two are combined —
`estimatedTotalSavingCents` — and it is legitimate *only* because `estimatedIncomeTaxSavingCents` has
already been through the §32a tariff and is therefore euros of tax, like the credit. The raw sums stay
separate, and both the card and the PDF state the distinction where they print the total so a reader
cannot generalise from it.

**1a. A euro saving is computed from `additionalIncomeDeductionCents`, never from
`totalIncomeDeductionCents`.** The €1.230 Arbeitnehmer-Pauschbetrag is granted whether or not the user
collects a single receipt, so counting it as a saving credits the app with money the Finanzamt hands
over regardless. `additionalIncomeDeductionCents` subtracts it from the Werbungskosten category and
counts the rest in full; `totalIncomeDeductionCents` is only ever reported, never fed into the tariff.

**1b. §35a can never reduce the assessed tax below zero.** An unused Steuerermäßigung is neither
refunded nor carried forward. The engine evaluates the tariff on income minus the deduction, then
takes `usableTaxCredit = minOf(totalTaxCredit, assessedIncomeTaxAfterDeduction)` and puts the overhang
in `unusableTaxCreditCents`, which `estimatedTotalSavingCents` excludes. **Real bug:** without this
the app promised a refund to a user under the Grundfreibetrag. Note that `totalTaxCreditCents` itself
stays *unclamped* — that is the figure to enter in the Anlage, and the Finanzamt applies the ceiling
itself; a German note is appended per category instead.

**2. The Entfernungspauschale must stay in the Pauschbetrag comparison.** For a typical employee the
commute dominates Werbungskosten — 25 km × 220 days is €1.738, which beats the €1.230
Arbeitnehmer-Pauschbetrag on its own. It is computed from `TaxProfileEntity.commuteOneWayKm` and
`commuteDaysPerYear` against tiered `KmRate`s — the type is in `tax/TaxRule.kt`, the per-year tiers
are in `tax/TaxRuleTable.kt` (2025: 30 ct km 1–20, 38 ct from km 21; 2026: 38 ct from km 1) — and
feeds `itemisedWerbungskostenCents`. Omit it and the app tells nearly every user "don't
itemize", which is the wrong answer and makes the app pointless. The same applies to the home-office
Tagespauschale. Union dues are the deliberate exception from 2026, when they deduct *on top* of the
Pauschbetrag.

**2a. Expose the number a verdict was actually about.** `itemisedWerbungskostenCents` exists because
the PDF once printed the receipts-only sum next to the itemising verdict and produced "0,00 € exceeds
the 1.230 € Pauschbetrag".

**3. `MIN_CATEGORY_SCORE` must exceed a single MEDIUM signal.** It is 3, against weights
WEAK/MEDIUM/STRONG = 1/2/4, so only a STRONG signal (a trade name, or a term naming the deduction) can
carry a receipt alone. **Real bug:** at 2, any invoice mentioning any payment method — including
`"Zahlbar innerhalb 14 Tagen"`, which appears on nearly every German invoice — became a deductible
§35a Handwerkerleistung, and an IKEA receipt produced a €128 Steuerermäßigung claim.
`ClassifierCorpusTest` pins MEDIUM < MIN, 2 × MEDIUM ≥ MIN, STRONG ≥ MIN.

**4. §35a preconditions are gates, never scored signals.** Non-cash payment and a separately stated
Arbeitskosten line are statutory *preconditions* (§35a Abs. 5), not evidence. Registering them as
positive signal in any profile is how the bug in invariant 3 happened. Cash payment caps confidence at
`CASH_PAYMENT_CAP = 0.40` and says so in German.

**4a. §35a is computed on `labourCostCents` when the invoice states it, and only then is the figure
exact.** `RulesEngine.eligibleBaseCents()` falls back to the gross, and that fallback is what raises
`taxCreditsAssumeFullInvoiceIsLabour`. A stored labour value is clamped into `0..gross` — unclamped, a
transcription slip inflates the credit without limit. Use `coerceAtLeast`/`coerceAtMost`, **never
`coerceIn`**, which throws on an empty range: a negative stored gross (credit note, corrupt row) must
not take down the whole summary. And `hasUsableLabourShare` deliberately treats an out-of-range value
as "no stated share", so the clamp cannot double as a way of hiding the data bug it papered over.

**5. The corpus is stored pre-normalised.** All patterns are lowercase with umlauts folded (ä→ae,
ö→oe, ü→ue, ß→ss), matching `DeductionCategory.fromClaudeString`, which applies the identical four
replacements after trim/lowercase. A stray umlaut in a pattern silently disables it *with the whole
test suite still green* — `ClassifierCorpusTest` pins this. Add patterns in the folded form only.

**6. False positives are worse than misses.** A supermarket, fuel, restaurant or Amazon receipt
reported as deductible puts a bogus euro figure into the PDF the user hands to the Finanzamt.
`FalsePositiveGuardTest` exists for exactly this and is written **from the outside** — from concrete
German receipt text and the expected legal outcome, never from the classifier's internals, because a
test written from the implementation just restates the implementation. When you add a corpus signal
that could plausibly fire on an everyday receipt, add the everyday receipt to
`FalsePositiveGuardTest` in the same change.

**7. Keep the local engine total.** `LocalClassifier.classify()` must keep its non-nullable return and
no throw path, and `RulesEngine.summarize()` must stay a total function too — the Flow that renders
its result has no error branch to fall into.

**8. Compute the local verdict first and unconditionally, before reading any preference**, and keep
`AppPreferences.DEFAULT_AI_ENABLED = false`. Never turn an AI failure into an error state.

### Money, rates and numeric types

Every monetary amount is `Long` integer cents — never `Float`, never `Double`, never `BigDecimal` for
money. Binary floats cannot represent 0,01 € exactly, and a tax figure that is off by a cent is a
figure a Finanzamt reader cannot reconcile. The whole engine is exact only because it is integer
arithmetic. The only `Double`s in the app are confidence scores and Android `Canvas` geometry; neither
is money.

**Every rate is an integer, but not every rate is in the same unit — check which before you touch
one.** There are three units in the tree and they are one careless edit apart:

| Unit | Where | Divisor |
|---|---|---|
| Integer **basis points** (1 bp = 0,01 %) | the tariff side: `SolidaritySurcharge.rateBasisPoints` (550) and `milderungBasisPoints` (1190), `Bundesland`'s Kirchensteuer rate (800/900), the §33 Abs. 3 table in `TaxYearConstants`, `FilingDeadlines.VERSPAETUNGSZUSCHLAG_BASIS_POINTS` (25) | `/ 10_000` |
| Integer **whole percent** | the rule table only: `TaxRule.ratePercent`, documented as "deduction rate in percent" and set to `20` for both §35a rules | `/ 100` |
| Integer **cents per kilometre** | `KmRate.centsPerKm` (30 / 38) in the per-year commute tiers | — |

`TaxRule.ratePercent = 20` means twenty percent, not 0,20 %. `RulesEngine` divides it by `100`.
"Normalising" it to basis points without changing that divisor — or reading it as basis points —
makes the §35a Steuerermäßigung wrong by a factor of 100, in the PDF the user hands the Finanzamt.
Within its own unit the integer form is still the point: it makes 8 % vs 9 % Kirchensteuer a
comparison of two `Int`s rather than two rounding stories.

The only decimals anywhere are the statutory §32a Abs. 1 coefficients. They are `BigDecimal`
constructed from **string** literals (`BigDecimal("932.30")`, never `BigDecimal(932.30)` and never a
`Double`) because the `BigDecimal(double)` constructor captures the binary approximation while the
statute's printed digits are exactly what must be stored — the continuity sweeps that guard these
numbers compare them against each other. They are declared in `TaxYearConstants` and evaluated only
inside `IncomeTaxCalculator`'s zone evaluation, which hands back `Long` cents. Letting the decimal
type leak into `TaxReturnSummary` or the UI would reopen the door to decimal money everywhere.

**Basis-point arithmetic must use the overflow-safe quotient/remainder form**
(`a / 10_000 * r + a % 10_000 * r / 10_000`), never the naïve `a * r / 10_000`: the naïve product wraps
`Long` once the amount passes `Long.MAX_VALUE / r`, and the amount derives from a zvE the *user
types*. A wrapped Soli renders as a plausible — or negative — euro figure rather than an obviously
impossible one.

This is a convention re-implemented per file, not a shared helper: `IncomeTaxCalculator.basisPointsOf()`
is the reference implementation but is `private` and therefore uncallable from elsewhere. Four sites
multiply an amount by a rate today, and each needs its own justification:

| Site | Form | Why it is safe |
|---|---|---|
| `IncomeTaxCalculator.basisPointsOf()` (Soli, Kirchensteuer) | safe quotient/remainder | cannot wrap by construction |
| `ZumutbareBelastung` (§33 Abs. 3) | safe form inline against its own `BASIS_POINT_SCALE` | same algorithm, copied deliberately |
| `FilingDeadlines` (§152 AO) | naïve `base * 25 / 10_000` | base is pre-clamped to `ASSESSED_TAX_CLAMP_CENTS` (1e9) on the line above, and the clamp carries a comment saying why |
| `RulesEngine` §35a (`eligibleBase * rate / 100`) | naïve whole-percent product | **the weakest of the four.** `eligibleBaseCents()` clamps each receipt to `0..gross`, but `gross` is OCR- or user-supplied and the base is a *sum* over receipts, so the only real bound is headroom: wrapping needs `Long.MAX_VALUE / 20` ≈ 4,6 × 10¹⁵ € of receipts. Unreachable, but unguarded and uncommented — if you touch this line, clamp the summed base or route it through a safe form, and say which. |

If you add a fifth site, repeat the safe form or clamp first, and state the argument at the call
site rather than here.

Round in the taxpayer's favour and say so where you do. §32a floors twice (income to the euro below,
then tax to the euro below); the basis-point form truncates. The one place a rounding can move a
figure *up* is `savingFromDeductionCents`, because both assessments are floored — that is stated in
its KDoc rather than left to be rediscovered as a bug. Do not "fix" it.

Never introduce a rate as a display shortcut for real arithmetic. A euro saving is
`burden(zvE) − burden(zvE − Abzug)`, never `Abzug × Grenzsteuersatz`: the deduction can cross a zone
boundary, drop the taxpayer out of the Soli-Milderungszone, and drags Kirchensteuer down with it. A
single multiplication gets all three wrong, in the optimistic direction.

### Dependency injection and wiring

No DI framework — do not add Hilt, Dagger or Koin. A single-user, single-process app does not warrant
one; `ServiceLocator` is a hand-rolled container of lazy singletons and every ViewModel exposes a
`factory()`. Three ordering rules are load-bearing:

- `ServiceLocator.init()` runs from `SteuerApp.onCreate()` **after** `TinkKeyManager.init`. Building
  the encrypted database reads the Tink-wrapped SQLCipher passphrase, so the reverse order fails at
  first launch.
- The classification coordinator receives `isAiEnabled` / `hasApiKey` as **lambdas, not captured
  values**, so they are evaluated per capture. Two `ReceiptViewModel` instances exist (one per
  `NavBackStackEntry`), and a flag captured at construction goes stale the moment the user flips the
  Settings switch and navigates back.
- `receiptAnalyzer` stays lazy and is dereferenced only inside the coordinator's AI branch, so on a
  device that never enables AI the entire Retrofit/OkHttp stack is never built.

### User-facing text

All user-facing text is German and lives in `res/values/strings.xml` (177 entries, one locale
`values/`, no translations). No hardcoded German prose in `Text("…")` — a `grep -r 'Text("'` over
`main` returns exactly one hit today: the Steuerklasse dropdown item in `TaxProfileScreen.kt`, which
formats `"${romanNumeral(option)} ($option)"` into `"I (1)"` (the read-only field above it builds the
same string). That is a numeral, not prose. Do not treat it as precedent; either extract it or leave
it, but do not add a second.

Never interpolate an exception message into UI text. **Real bug:** ML Kit, OkHttp and the JDK produce
English `e.message`, which put half-English sentences in front of a German-only user. Error UI states
carry a `@StringRes`; the technical detail goes to `Log.e`. `LocalClassifier` reason strings are built
in Kotlin rather than `strings.xml` because the tax package must stay Android-free — that is the price
of the no-Android rule and is deliberate. They are still German.

State a figure's uncertainty next to the figure, in the same string. The app's numbers are decision
aids with known directional bias: §35a on gross is an upper bound; the §33 threshold computed on zvE
rather than Gesamtbetrag der Einkünfte is a lower bound, so the deductible amount is an upper one;
Kirchensteuer is an overstatement; the euro estimate is a tax *reduction*, not a refund. A caveat that
lives only in a KDoc is a caveat the user never sees.

**Never phrase output as an instruction or an entitlement.** Write „nach den hinterlegten Regeln
absetzbar — bitte prüfen" and „geschätzte Ersparnis", never „Sie können absetzen", „Ihnen stehen …
zu" or „Sie erhalten … zurück". The app models rules; it does not tell a taxpayer what they owe or
are owed. This is the StBerG boundary in the one place the user actually reads, and it applies to
`LocalClassifier`'s Kotlin-built reason strings and to the PDF exactly as it applies to
`strings.xml`.

### Claude API integration

- Keep the model id exactly `claude-opus-4-8`; do not append a date suffix. `BASE_URL` is
  `https://api.anthropic.com/`, header `anthropic-version: 2023-06-01`.
- Do not send `temperature`, `top_p`, `top_k` or `thinking.budget_tokens` — all return 400 on this
  model; extended thinking is omitted entirely.
- Structured outputs go over raw REST (`output_config.format.type = "json_schema"`), and unlike the
  Python/TS SDKs the raw API does **not** strip unsupported JSON-schema keywords: `minimum` /
  `maximum` / `multipleOf` in `VerdictSchema` make the request 400. State the 0–1 range in the
  `description` and re-check it in Kotlin with `coerceIn` after parsing.
- Keep the schema derived from `DeductionCategory.entries`. That is what guarantees the schema, the
  parser fallback and the local rule table agree on the category set.
- Timeouts are 60 s connect/read/write, and the UI shows one generic spinner for that whole window
  with no cancel affordance. If you change the timeout, change the affordance too.

### KDoc and comment density

Every class, function and non-obvious field carries KDoc, and comments explain **why**, not what. Read
`tax/RulesEngine.kt` and `tax/IncomeTaxCalculator.kt` to calibrate before adding code — this is a much
higher bar than typical Kotlin (`RulesEngine` spends 40 lines of rationale on two short private
functions). 3,381 of the 12,156 lines under `app/src/main` are comment — ~28 % of all lines, ~30 % of
non-blank lines — on purpose. Document the reason a load-bearing
oddity is load-bearing, *at* the oddity: nearly every rule in this document exists because someone
could plausibly "simplify" the code and reintroduce a shipped bug. The comments on the basis-point
form, on the migration quoting, on `hasUsableLabourShare` vs `eligibleBaseCents`, and on the
marginal-rate slope are the model. Record the primary source in `sourceNote` for every statutory
number, with the gesetze-im-internet.de URL or the BMF publication, and set `TaxRule.verified = true`
only after actually checking it.

### Annual re-verification — the standing task

Before each filing season, re-verify the whole `TaxRuleTable` **and** `TaxYearConstants` against
current EStG/BMF primary sources. This is the most likely recurring maintenance task in the project,
so here are all of its edit sites. Adding a year means touching **every** one of these in the same
change:

1. **`tax/TaxRuleTable.kt`** — a new `RULES_<year>` set (2025 has 9 rules, 2026 has 10), and the new
   year added to `TaxRuleTable.knownYears`.
2. **The per-year `KmRate` commute tiers**, which also live in `tax/TaxRuleTable.kt` against the
   `KmRate` type in `tax/TaxRule.kt`. **This is the one that gets forgotten** — the rules copy
   forward cleanly, the tiers do not, and a 2027 that silently reuses 2026's `38 ct from km 1` is
   exactly the wrong-by-hundreds-of-euros failure this section exists to prevent.
3. **`tax/TaxYearConstants.kt`** — the §32a tariff zones and coefficients, the Soli Freigrenzen and
   Milderungszone, the §33 Abs. 3 table, the GWG limit, and `knownYears`.
4. **The tests** — a continuity/monotonicity sweep for the new tariff year in
   `IncomeTaxCalculatorTest`, and a commute-tier case for the new year in `RulesEngineTest`. Both
   suites are organised per year; neither grows on its own.
5. **Every `sourceNote` you relied on** — update it with the URL and the date checked, and set
   `TaxRule.verified` only after actually reading the primary source.

`TaxYearConstants.knownYears` is kept identical to `TaxRuleTable.knownYears` and delegates its
fallback to `TaxRuleTable.effectiveYear()`, so adding a year in one place only is a silent mismatch:
the app applies one year's *rules* with another year's *tariff*, with no error, off by hundreds of
euros rather than by rounding. Both tables currently know only **2025 and 2026**; any other year falls
back to the closest tabulated one, explicitly rather than silently, via `isTabulated()` /
`taxYearIsExact` / `ruleYearIsExact`, with `LocalClassifier` capping confidence at
`UNTABULATED_YEAR_CAP = 0.70`. Keep every new fallback path wired to that warning, and re-check the
boundary constants (Grundfreibetrag, Spitzensatz threshold, Soli Freigrenzen, §33 table, GWG limit)
against the statute rather than against last year's file.

Keep the deliberate omissions omitted, and keep saying why: the Sonderausgaben bucket has **no cap at
all** (Vorsorgeaufwendungen dominate it in practice and are not receipt-shaped, so any cap the app
applied would be wrong more often than right); the Kirchensteuer rule in the table is informational and
explicitly **not** summed into that bucket — it appears only as an annex tax in the burden estimate,
and doing both would double-count; the Entfernungspauschale is intentionally **not** capped at €4.500
because the app does not record the mode of transport, so `commuteMayHitPublicTransportCap` warns
instead of clamping.

### Repository hygiene

Never commit `local.properties`, a keystore, or `apikeys.properties` — all four patterns are already
in `.gitignore`, and `build/` + `.gradle/` cover `app/build/` (399 MB) and the Gradle cache. `.kotlin/`
is the one gap; see [Next up](#next-up) item 2. Keep `CLAUDE.md` in the repository when it goes
public: it is the contributor guide, not a leftover.

### Contributing conventions

Written down here because there is no tooling to enforce any of it, and because `CONTRIBUTING.md`
will point at this section rather than duplicate it.

- **Language.** User-facing text is **German** (`strings.xml`, `LocalClassifier` reason strings, the
  PDF). Code, identifiers, KDoc and comments are **English**. Statutory terms keep their German form
  inside English prose — write "the Entfernungspauschale", not "the commuter allowance". Do not mix
  the two within a file, and do not translate an existing German UI string into English to "tidy up".
- **Formatting.** There is deliberately no ktlint, detekt or spotless, so the convention is whatever
  the existing sources already do: a ~100-column soft limit (27 of 12,156 lines exceed it, the
  longest at 130), 4-space indent throughout, trailing commas on multi-line argument and parameter
  lists, and **no wildcard imports** — there are currently zero in `main`. Match the file you are
  editing; a reformatting-only diff is not a contribution.
- **Commits.** One logical change per commit. Subject in the imperative under ~72 characters, with a
  `feat:` / `fix:` / `docs:` / `test:` / `chore:` / `tax:` prefix (`tax:` for anything touching
  `TaxRuleTable` or `TaxYearConstants`). The body carries the *why* and, for anything statutory, the
  § and the primary-source URL.
- **Pull requests.** State what you changed, which invariants you re-read, and the evidence: the test
  total from the XML and, for anything device-visible, the AVD or device and the date. A PR touching
  a statutory number without a primary-source citation is not reviewable and should not be merged. A
  PR that changes a `TaxRule`, the corpus or the tariff needs a test in the same PR.
- **New dependencies.** Rare, and each one needs a reason in the PR body plus a licence check before
  it is added: the project is intended to ship under a permissive/EUPL licence, and it already
  carries one proprietary exception (ML Kit) that has to be disclosed. Add it to
  `gradle/libs.versions.toml`, never inline, never with a dynamic version. Anything that adds a
  network host, telemetry or a crash reporter is rejected outright — see the security model.

---

## Security model

Layered, and load-bearing — do not weaken `security/`. Each of these is a rule, not a description.

- **Never write a plaintext receipt image to disk.** Images are encrypted with Tink **StreamingAead**
  under a key wrapped by the hardware-backed Android Keystore (`android-keystore://steuer_master_key`)
  and written as `.enc`, with the file name bound as associated data. The plaintext JPEG lives in
  memory only.
- **Never persist the SQLCipher passphrase in plaintext, and never hardcode one.** It is a randomly
  generated 32-byte value stored as Tink ciphertext by `DbPassphraseProvider`; `AppDatabase` installs
  it through `SupportOpenHelperFactory`.
- **Never put the Claude API key in source, in the APK, or in any build file.** There is no
  `buildConfigField` and no manifest placeholder carrying a key, and the release block says so. The
  key is entered once in Settings and stored only as Base64 Tink AEAD ciphertext bound to its purpose
  by AAD. Read it *at call time* in the OkHttp interceptor, never captured at client construction, so
  a key entered later takes effect without rebuilding. `ApiKeyStore`'s header comment is a warning to
  future readers — storing a key in a distributed APK is fundamentally insecure, and this design is
  tolerable only because it is a single-user sideloaded app that never leaves the owner's device.
  **Keep that comment**, and repeat it in `SECURITY.md` when the repo goes public, so nobody copies
  the pattern out of context.
- **Send only extracted receipt *text* to `api.anthropic.com`. Never image bytes.** `PromptBuilder`
  takes `ocrText` as its only payload input; there is no Base64 or image encoding anywhere in `api/`.
  This is the app's central privacy promise and it is repeated in the manifest posture, the README and
  the in-app `datenschutz_hinweis` string.
- **Keep `app_prefs` out of `secure_prefs`.** `secure_prefs`' documented contract is "ciphertext
  only"; a UI toggle is not a secret, and encrypting it would only obscure which file holds what.
- **Keep the AI opt-in in `DataWiper.wipeAll()`.** The wipe is reached from Settings →
  **„Alle Daten löschen"** (`R.string.alle_daten_loeschen`) behind a confirm dialog, and ends in
  `finishAffinity()`. Leaving the AI flag behind means a "fully wiped" app silently resumes sending
  receipt text to Anthropic on the next capture, and the post-wipe „AI aus" state would be a lie.
  `DataWiper` must keep removing the receipts directory, the SQLCipher database family including
  `-wal`/`-shm`/`-journal`, and all three prefs files (`secure_prefs`, the Tink keyset prefs
  `steuer_keysets`, and `app_prefs`) together with their underlying XML, so no ciphertext residue
  remains and what is left is undecryptable.
  **Known residual:** `wipeAll()` does *not* delete the Android Keystore entry
  `android-keystore://steuer_master_key` — there is no `deleteEntry` call and no Keystore reference in
  `DataWiper.kt`. Nothing decryptable survives (the Tink keysets that the master key wraps are gone),
  so this is not a data-exposure hole, but "everything is deleted" is not literally true and
  `SECURITY.md` must say so.
- **Do not add a network dependency, telemetry, analytics or crash reporting.** The only outbound host
  in the entire app is `api.anthropic.com`, only on the opt-in path. `allowBackup="false"`, the
  `CAMERA` + `INTERNET` permission pair, and the non-exported `FileProvider` limited to `exports/` are
  part of the same posture.

---

## Persistence / migrations

Room at **version 4**, `exportSchema = false`, no `fallbackToDestructiveMigration` anywhere in the
builder chain. Three migrations, all registered:

- **`MIGRATION_1_2`** — adds the nullable commute columns to `tax_profile`.
- **`MIGRATION_2_3`** — adds `receipts.verdictSource TEXT NOT NULL DEFAULT 'AI'`. The backfill default
  is `'AI'` and not `'LOCAL'` because every pre-v3 row really was produced by Claude; stamping them
  LOCAL would make the provenance label lie about real history, which is the exact failure the column
  exists to prevent. **The single quotes are load-bearing** — Room compares the entity's
  `@ColumnInfo(defaultValue = "'AI'")` against `PRAGMA table_info`, which returns the quotes; dropping
  them emits invalid SQL *and* desyncs the two sides, and the app dies on first open with "Migration
  didn't properly handle receipts".
- **`MIGRATION_3_4`** — the tariff inputs on `tax_profile` (`annualTaxableIncomeCents`, `bundesland`,
  `churchTaxLiable`, `numberOfChildren`, `homeOfficeDaysPerYear`, `unionDuesCents`) plus
  `receipts.labourCostCents`. Only the two NOT NULL columns take a default — `churchTaxLiable` and
  `numberOfChildren`, both `INTEGER NOT NULL DEFAULT 0` — because no church tax and no children give
  the *smallest* estimated benefit, so a migrated row cannot inherit an inflated one. Integer defaults
  carry **no quotes**, the mirror image of the v3 lesson: adding them here breaks it the same way.
  **Verified on an emulator** (`Medium_Phone_API_36.0`, 2026-08-12) by installing the v3 APK, saving a
  profile, then installing v4 over it: the row survived and the new fields wrote and read back
  correctly.

Rules that follow from this:

- **Assume no compile-time safety net.** Because `exportSchema = false`, Room performs no
  missing-migration check. Adding a column to an entity without a migration **will not fail the
  build** — it crashes at runtime on the start destination, uncaught, because the receipt `Flow` is
  collected with no `catch` operator (`ReceiptViewModel` has try/catch only in the capture path). This
  is the single most dangerous gap in the project.
- **For any entity change do all four things in the same edit:** bump `@Database(version = …)`, write
  the `Migration`, register it in `addMigrations(...)`, and mirror the SQL default *character for
  character* against the entity's `@ColumnInfo(defaultValue = …)`.
- **Quote text defaults; do not quote integer defaults.**
- **Choose the conservative backfill for anything that affects a euro figure, and the honest one for
  provenance.**
- **Never add `fallbackToDestructiveMigration()`.** The encrypted DB holds the user's only copy of a
  year of receipt metadata; a destructive fallback deletes tax evidence silently.
- **Verify a migration on an emulator before claiming it works:** install the previous APK, write real
  data, install the new one over it, confirm the row survived and the new fields round-trip. Record
  the AVD and the date.

Money in the schema is `Long` cents throughout (`grossAmountCents`, `vatAmountCents`,
`labourCostCents`, …); only the encrypted image's *path* is stored, never the image.

---

## Test suite

**352 JVM unit tests, 0 failures, 0 errors, 0 skipped** — counted from the XML on 2026-08-16 after
`--rerun-tasks`. 12 test classes, matching the 12 `.kt` files under `app/src/test/`. Test-to-main
ratio is ~0.50 by lines (6,043 / 12,156), concentrated where it matters: 11 of the 12 files cover
`tax/` and `ocr/`, the pure-Kotlin domain layer. There are no UI, DB or API tests.

Separately, **5 instrumented tests** in `app/src/androidTest/` (`OcrPipelineInstrumentedTest`), last
run green on `Medium_Phone_API_36.0` on 2026-08-16 via `:app:connectedDebugAndroidTest`. They are the
only tests that see real ML Kit output, and they are **not** run by CI — no emulator there — so run
them by hand before claiming anything about the OCR path.

| File | Tests | Pins |
|---|---:|---|
| `tax/LocalClassifierTest` | 74 | every corpus example classifies as intended |
| `tax/RulesEngineDeductionValueTest` | 39 | the v4 arithmetic: home-office cap, the 2025-vs-2026 union-dues branch, §35a labour basis, §33 wiring, `additionalIncomeDeductionCents`, the euro estimate, GWG counting |
| `ocr/ReceiptTextParserTest` | 41 | amount/date/vendor heuristics and the §35a labour extraction — including that ambiguity yields null, and the two known defects below |
| `tax/IncomeTaxCalculatorTest` | 37 | the §32a tariff against published figures, zone continuity and monotonicity sweeps, splitting, Soli Nullzone/Milderungszone, marginal rates at boundaries |
| `tax/DocumentChecklistTest` | 34 | checklist structure, the VaSt set, each Pflichtveranlagung trigger incl. the 410 € off-by-one |
| `tax/FilingDeadlinesTest` | 30 | the three deadlines against real calendar dates, weekend shifting, §152 bounds, the four-day Bekanntgabe rule |
| `tax/LocalClassifierVerdictRegressionTest` | 27 | the 13 defects found by adversarial review, one titled section each (§35a vetoes covering both Absätze, receipt boilerplate as non-evidence, BFH VI R 61/10, the audit trail, …) |
| `tax/ZumutbareBelastungTest` | 21 | the stepwise §33 Abs. 3 computation and bracket ordering |
| `tax/RulesEngineTest` | 19 | commute tiers per year, the two-totals separation, §35a caps, year fallback |
| `tax/ClassifierCorpusTest` | 16 | corpus structural invariants: normalisation, no precondition scored as evidence, the `MIN_CATEGORY_SCORE` weight relations |
| `tax/FalsePositiveGuardTest` | 8 | receipts that must never be deductible |
| `analysis/ReceiptClassificationCoordinatorTest` | 6 | the local-vs-AI decision table |

Testing discipline that must survive changes:

- **Guard tariff coefficients with continuity and monotonicity sweeps, never by eyeballing.** §32a
  chooses its printed coefficients so the piecewise function meets at every zone boundary, so a single
  mistyped digit breaks continuity or monotonicity and the sweep catches it. That is the only
  practical defence against a typo in a number nobody recomputes by hand. Add the sweeps for any new
  tariff year.
- **Compute the marginal rate as the analytic zone slope and test it at zone boundaries** (see the
  real bug under `IncomeTaxCalculator`).
- **Keep `FalsePositiveGuardTest` behavioural**, written from receipt text and legal outcome.
- **When a test pins known-wrong behaviour, say so at the test.** `ReceiptTextParserTest` pins two
  real defects and each carries an inline `// Documents ACTUAL behaviour:` comment; those tests must
  not be read as approval. **Editing such an assertion is the fix, not a test weakening** — see the
  parser bullet under [Known gaps](#known-gaps--read-before-claiming-anything-works).
- **Keep each file pinning something specific** rather than growing one grab-bag class.
- **No real personal data in fixtures, ever.** Complete IBANs in fixtures are the publicly documented
  Deutsche Bundesbank test IBAN `DE02120300000000202051`. A handful of fixtures in
  `LocalClassifierTest` and `LocalClassifierVerdictRegressionTest` instead carry *truncated* IBAN
  prefixes (`DE21 5001 0517`, `DE33 7002 0270`, `DE44 1002 0030`, `DE12 3456 7890`) — a BLZ and no
  account number, so they identify a bank and nobody's account. Both forms are fine. Never add a
  complete real IBAN, a tax ID, an address or an email to a fixture.

---

## Known gaps — read before claiming anything works

- **ML Kit returns amounts detached from their labels, and it costs the §35a labour basis.**
  Found 2026-08-16 by the new instrumented suite, on a *clean rendered bitmap* — no photograph
  involved. ML Kit groups text spatially, so a two-column receipt (labels left, amounts right) comes
  back as **all the labels, then all the amounts**. `ReceiptTextParser` looks for an amount on or just
  after a label's line, so it finds neither: `labourCostCents` and `vatCents` both come back null on
  an invoice that states them plainly.

  The consequence is real money. `RulesEngine.eligibleBaseCents()` falls back to the gross, so §35a is
  computed on the whole invoice — €690 instead of the stated €480 of Arbeitskosten, a **44 %
  overstatement** — with `taxCreditsAssumeFullInvoiceIsLabour` raised. The safety design holds (the
  parser stays silent rather than guessing, and the assumption is flagged, not hidden), but the
  "labourCostCents makes the figure exact" path in invariant 4a may almost never fire on real input.
  Pinned by `mlKitSeparatesAmountsFromLabels_soLabourCostIsLost`; **fixing the parser means editing
  that assertion**, which is the fix and not a weakening. The obvious approach is to reunite a label
  with a spatially separated amount — ML Kit exposes per-block bounding boxes, which `OcrService`
  currently discards by returning only `visionText.text`.

- **OCR has still never seen a real photograph.** Rendered bitmaps now go through the real engine
  (see below), but a camera capture adds perspective skew, motion blur, uneven lighting, shadow,
  paper curl, thermal-print fade and JPEG artefacts on top of the grouping problem above. The corpus
  handles folded umlauts but not character-level noise (`0`/`O`, `1`/`l`). The camera *preview*
  demonstrably works; no photograph has been through OCR → parser → classifier. An attempt to inject
  a rendered invoice through the emulator's `-virtualscene-poster` failed: the poster placement is
  baked into the shipped asset and the override did not appear in the camera view. This still needs a
  physical device or a webcam passthrough (`-camera-back webcam0`). **Do not describe the OCR path as
  verified against real captures.**
- **`ReceiptTextParser` has two known heuristic defects**, both pinned by tests describing actual
  rather than desired behaviour: an ISO-looking token anywhere in the text (an order number like
  `Auftragsnr. 2025-07-09`) outranks the printed invoice date, which feeds the wrong-`taxYear` gap
  below; and `isoOrNull` range-checks instead of calendar-checks, so `31.02.2025` is accepted as
  written and stored as `2025-02-31`.
  Fixing either **requires editing the pinning assertions in `ReceiptTextParserTest`** — the tests
  `day 31 in February is accepted as written` and `an ISO-looking number anywhere wins over the
  printed invoice date` assert the defective behaviour on purpose, each under a
  `// Documents ACTUAL behaviour:` comment. Changing them *is* the fix, not a test weakening; update
  the comment in the same change so the next reader sees a pin, not a regression. The intended
  behaviour is not recorded anywhere yet — decide it and write it here before you start. The obvious
  candidates: reject calendar-invalid dates rather than storing `2025-02-31`, and prefer a date that
  follows a date label (`Datum`, `Rechnungsdatum`, `Belegdatum`) over a bare ISO token found anywhere
  in the text — the second pinning test already contains exactly that pair.
- **The euro estimate assumes the entered zvE does not already contain these deductions**, and that
  `MaritalStatus.MARRIED` means Zusammenveranlagung. Both are stated in the UI. It is a reduction of
  the annual tax, **not** a refund amount: withheld Lohnsteuer, Kinderfreibeträge and capital income
  are not modelled.
- **Kirchensteuer is not fed back as a Sonderausgabe** and the Kappung bei hohen Einkommen is not
  modelled, so the church-tax figure slightly overstates that component.
- **AI path only:** the stored `date` comes from Claude but `taxYear` from the parser, so a December
  receipt scanned in January with an OCR-mangled date line can land in the wrong tax year and vanish
  from the return.
- `R.string.schritt_claude` is dead — defined in `strings.xml` and referenced nowhere. The AI path
  shows one generic spinner for up to 60 s with no cancel affordance.
- **Unverified rules (`verified = false`): only the generic Sonderausgaben entry remains**, once per
  year table. §33's zumutbare Belastung and the 2026 Gewerkschaftsbeiträge additivity are both modelled
  and tested, and the §33 rule is marked verified against the statute.
- **`README.md` (German) is the user-facing entry point; this file is the contributor and agent one.**
  Where the two disagree, check the source and fix whichever is wrong. The four documented drifts were
  fixed on 2026-08-16 (Next up item 6). The README, `PRIVACY.md` and the in-app `datenschutz_hinweis`
  string now all describe the same behaviour — **change all three together**, or the next reader will
  not know which one to believe.
- **Nothing has ever run on physical hardware.** Every device observation on record is from
  `Medium_Phone_API_36.0` (API 36) on 2026-08-12.

---

## Version history

Append-only. One row per version bump; do not edit past rows.

| Version | Date | Branch | Summary | Tests |
|---|---|---|---|---|
| 1.0 (1) | 2026-08-12 | — | v4 work: euro estimate via §32a/Soli/Kirchensteuer, §149 AO deadlines, document checklist + Pflichtveranlagung check, Room schema 4 (verified on `Medium_Phone_API_36.0`) | 352 / 0 fail / 0 skip |

`app/build.gradle.kts` currently declares `versionCode 1` / `versionName "1.0"`, and Room schema
versions 1–3 exist in the tree as registered migrations. Version control starts at the initial commit
of 2026-08-16; nothing before that was tracked, so earlier bumps and any prior distribution can be
neither confirmed nor ruled out. Treat this table as starting here rather than as a complete record.
The 2026-08-16 work (re-verification, this document, first commit) changed no application code and
therefore adds no row. Tagging starts at the next bump: tag `v<versionName>` and name the tag as the
rollback point in its row.

---

## Branch log

Empty — `main` is the only branch; none have been cut yet. While work happens directly on `main`, the
[on-any-code-change trigger](#maintenance-protocol) is what binds: update `Last updated` and any
Status row your edit invalidated, in the same edit.

One `### Branch: <name>` entry goes here per open branch (`kind/short-slug`), stating its purpose,
the scope of the change, and what must be re-verified before it merges. Delete the entry when the
branch merges or is abandoned, and fold anything durable from it into the main body of this file.
