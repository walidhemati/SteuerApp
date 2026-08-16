# Contributing to SteuerApp

Contributions are welcome. This file covers what a fresh clone needs and the handful of rules that a
well-meaning first pull request would otherwise break.

**Read [CLAUDE.md](CLAUDE.md) before changing anything under `tax/`.** It is the full contributor and
agent guide — architecture, invariants, and why each load-bearing oddity is load-bearing. This file
does not duplicate it.

## Setting up

Two things a clone cannot guess:

```bash
# 1. local.properties is required by AGP and is gitignored
echo "sdk.dir=/path/to/your/Android/Sdk" > local.properties

# 2. JDK 17-21. NOT 25 - Kotlin 2.0.21 / Gradle 8.9 cannot parse a version 25
#    string and abort before compiling. This includes the JBR shipped with
#    recent Android Studio versions.
export JAVA_HOME=/path/to/jdk-21
```

Then:

```bash
./gradlew :app:assembleDebug --rerun-tasks
./gradlew :app:testDebugUnitTest --rerun-tasks
```

## Verifying — the console lies

Without `--rerun-tasks`, Gradle prints `BUILD SUCCESSFUL`, marks everything `UP-TO-DATE` and runs
**nothing** — including no tests. A green console is not evidence. Always pass `--rerun-tasks`, and
count tests from the XML rather than from the summary:

```bash
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/*.xml |
  awk -F'"' '{t+=$2;s+=$4;f+=$6;e+=$8} END {print "tests="t,"skipped="s,"failures="f,"errors="e}'
# expected: tests=352 skipped=0 failures=0 errors=0
```

Check that the number of XML files equals the number of `.kt` files under `app/src/test/`. A class
that silently failed to run produces no XML and no complaint.

Compiler warnings need the same treatment — this must print nothing:

```bash
./gradlew :app:compileDebugKotlin --rerun-tasks -q 2>&1 | grep '^w:'
```

## Rules a first PR is most likely to break

Each of these exists because of a real bug. Full reasoning in [CLAUDE.md](CLAUDE.md).

1. **Never sum income deductions and tax credits.** Werbungskosten / Sonderausgaben / §33 reduce
   *taxable income*; §35a reduces *tax owed*. They are different units. A single combined figure once
   shipped into the PDF handed to the Finanzamt and overstated the benefit.
2. **Not every rate is in the same unit.** Tariff-side rates are integer **basis points** (÷10,000);
   `TaxRule.ratePercent` is whole **percent** (÷100); `KmRate.centsPerKm` is cents per kilometre.
   Reading one as the other makes the §35a credit wrong by a factor of 100.
3. **Money is `Long` cents. Never `Float`, never `Double`.** The only decimals are the statutory §32a
   coefficients, as `BigDecimal` built from *string* literals.
4. **No `android.*` or `androidx.*` imports in `tax/`.** There is no instrumented test source set, so
   an Android import there does not make the logic awkward to test — it makes it untestable.
5. **The corpus is stored pre-normalised** — lowercase, umlauts folded (ä→ae, ö→oe, ü→ue, ß→ss). A
   stray umlaut silently disables a pattern *with the whole suite still green*.
6. **`MIN_CATEGORY_SCORE = 3` must stay above a single MEDIUM signal.** At 2, any invoice saying
   "Zahlbar innerhalb 14 Tagen" became a deductible §35a Handwerkerleistung.
7. **False positives are worse than misses.** If you add a corpus signal that could fire on an
   everyday receipt, add that everyday receipt to `FalsePositiveGuardTest` in the same change. Write
   those tests from receipt text and legal outcome, never from the classifier's internals.
8. **Room migrations have no compile-time safety net.** `exportSchema = false`, so adding a column
   without a migration will not fail the build — it crashes at runtime. Bump the version, write the
   migration, register it, and mirror the SQL default *character for character* against the entity's
   `@ColumnInfo`. Text defaults are quoted; integer defaults are not. Never add
   `fallbackToDestructiveMigration()`.
9. **The local classifier is the default and the floor.** It runs first and unconditionally, before
   any preference is read, and must never gain a failure path. `DEFAULT_AI_ENABLED` stays `false`.
10. **Never phrase output as advice or entitlement.** Write „nach den hinterlegten Regeln absetzbar —
    bitte prüfen", never „Sie können absetzen" or „Sie erhalten … zurück". This is the StBerG boundary
    in the one place a taxpayer actually reads.

## Statutory numbers

Any change to a tax rule, rate, threshold or deadline needs a **primary source** — the statute on
gesetze-im-internet.de or a BMF publication — cited in the `sourceNote`, with the date checked. Set
`TaxRule.verified = true` only after actually reading it. A PR that changes a statutory number without
a citation is not reviewable.

Adding a tax year means touching `TaxRuleTable` (rules **and** the `KmRate` commute tiers),
`TaxYearConstants` (tariff zones, Soli, §33 table, GWG limit), both `knownYears` sets, and the tests —
all in the same change. Updating only one side makes the app apply one year's rules with another
year's tariff, silently.

## Conventions

- **Language.** User-facing text is **German** and lives in `res/values/strings.xml`. Code,
  identifiers, KDoc and comments are **English**. Statutory terms keep their German form inside
  English prose — "the Entfernungspauschale", not "the commuter allowance".
- **Comments explain why, not what.** Read `tax/RulesEngine.kt` to calibrate; the bar is higher than
  typical Kotlin, deliberately. Document why a load-bearing oddity is load-bearing, *at* the oddity.
- **Formatting.** No ktlint/detekt/spotless, so match the surrounding code: ~100-column soft limit,
  4-space indent, trailing commas on multi-line lists, no wildcard imports. A reformatting-only diff
  is not a contribution.
- **Commits.** One logical change each. Imperative subject under ~72 characters with a `feat:` /
  `fix:` / `docs:` / `test:` / `chore:` / `tax:` prefix (`tax:` for anything touching `TaxRuleTable`
  or `TaxYearConstants`). The body carries the *why*.
- **Dependencies.** Rare. Add to `gradle/libs.versions.toml`, never inline, never with a dynamic
  version, and state the reason plus a licence check in the PR — see [NOTICE](NOTICE). Anything
  adding a network host, telemetry or crash reporting is rejected outright.

## Pull requests

State what you changed, which invariants you re-read, and your evidence: the test total from the XML,
and for anything device-visible, the device or AVD and the date. A PR that changes a `TaxRule`, the
corpus or the tariff needs a test in the same PR.

**Never attach a real receipt, IBAN, tax ID or address** to an issue, a PR or a test fixture.
Anonymise OCR text before pasting it. Existing fixtures use the publicly documented Deutsche
Bundesbank test IBAN.

## Reporting security issues

Do not open a public issue. See [SECURITY.md](SECURITY.md).

## Licence

By contributing you agree that your contributions are licensed under the
[Apache License 2.0](LICENSE), like the rest of the project.
