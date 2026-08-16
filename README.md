# SteuerApp — persönlicher Einkommensteuer-Belegsammler & Erklärungs-Vorbereiter

Eine **Einzelplatz-Android-App** (ein Nutzer, sideloaded APK), die Belege fotografiert,
sie **auf dem Gerät** per OCR ausliest, **offline anhand hinterlegter Steuerregeln** einstuft
(die Claude-API ist optional und standardmäßig **aus**) und pro Beleg eine
Abzugsfähigkeits-Einschätzung (mit zitiertem §) **vorschlägt**, und daraus auf Knopfdruck
(*„Steuererklärung erstellen“*) ein kategorisiertes PDF inkl. Mein-ELSTER-Zuordnung erzeugt.
Alle Daten bleiben auf dem Gerät; es gibt kein Backend und kein Nutzerkonto.

Darüber hinaus beantwortet die App die Frage, die eine Summe von Abzügen offen lässt — **was die
gesammelten Belege in Euro wert sind**:

- **Ersparnis-Schätzung.** Der §32a-Tarif wird zweimal angewandt, mit und ohne die Abzüge, zuzüglich
  Solidaritätszuschlag und Kirchensteuer; ausgegeben wird die Differenz. Einkommensabzüge und
  Steuerermäßigungen (§35a) werden dabei **getrennt** geführt — sie sind verschiedene Größen und
  dürfen nicht addiert werden.
- **Fristen** nach §149 Abs. 2/3 AO, die vierjährige Antragsveranlagung, §152 AO Verspätungszuschlag
  und §355 AO inkl. der **vier**tägigen Bekanntgabevermutung.
- **Unterlagen-Checkliste** in der Art einer Steuerberater-Liste, mit Kennzeichnung, welche Belege dem
  Finanzamt über die vorausgefüllte Steuererklärung bereits vorliegen, plus **Pflichtveranlagungs-Prüfung**.

> **Was diese App ist — und was nicht**
>
> Dies ist ein **Vorbereiter (Preparer)**, KEINE Übermittlungssoftware.
> Die App erstellt ein PDF und eine Feld-/Anlagen-Zuordnung. **Die Abgabe der Erklärung
> erfolgt ausschließlich durch Sie selbst über Ihr eigenes Mein ELSTER.**
> Es gibt **kein ERiC**, **kein Backend**, keine automatische Übermittlung an das Finanzamt.
> Die Ausgabe ist eine Entscheidungshilfe, keine Steuerberatung.

---

## Datenschutz- & Sicherheitsmodell

- **OCR *und* steuerliche Einstufung laufen standardmäßig vollständig auf dem Gerät, ohne
  Netzwerkzugriff.** Die Einstufung übernimmt ein lokaler Regel-Klassifikator (ML Kit Text
  Recognition v2 für die Texterkennung). Belegbilder verlassen das Gerät **nie**.
- **Die KI-Prüfung ist optional und standardmäßig ausgeschaltet.** Nur wenn sie unter
  *Einstellungen → KI-Unterstützung* eingeschaltet **und** ein API-Schlüssel hinterlegt ist, wird
  **ausschließlich der extrahierte Beleg-TEXT** an `api.anthropic.com` gesendet — niemals Bild-Bytes.
  Ohne diesen Schalter findet kein einziger Netzwerkzugriff statt; die `INTERNET`-Berechtigung wird
  dann nie genutzt.
- `android:allowBackup="false"` — die App wird nicht in Cloud-Backups eingeschlossen. Es gibt keine
  Telemetrie, keine Analytics und kein Crash-Reporting; `api.anthropic.com` ist der einzige Host,
  den die App überhaupt kennt.
- **Belegbilder** werden mit **Google Tink** (AEAD, Schlüssel im **Android Keystore**) verschlüsselt
  auf der Platte abgelegt.
- **Metadaten-DB** (Room) ist mit **SQLCipher** verschlüsselt; die DB-Passphrase wird per Tink/Keystore
  geschützt.
- Der **Claude API-Schlüssel** ist **nicht** im Quellcode/APK enthalten. Er wird einmalig im
  Einstellungs-Screen eingegeben und verschlüsselt (Tink/Keystore) at rest gespeichert.
  `local.properties`, `apikeys.properties`, Keystores u. Ä. sind in `.gitignore` und werden nie committet.

> Hinweis: Einen API-Schlüssel in ein verteiltes APK einzubetten ist grundsätzlich unsicher.
> Das ist hier **nur** akzeptabel, weil dies eine private, einzelnutzer-, sideloaded App ist —
> und selbst dann wird der Schlüssel nicht eingebettet, sondern zur Laufzeit eingegeben.

---

## Tech-Stack

| Bereich            | Verwendet |
|--------------------|-----------|
| Sprache / UI       | Kotlin, Jetpack Compose (Material 3) |
| Kamera             | CameraX |
| OCR (on-device)    | ML Kit Text Recognition v2 |
| **Einstufung (Standard)** | **Lokaler Regel-Klassifikator — offline, ohne Netzwerk** |
| Datenbank          | Room + **SQLCipher** (verschlüsselt) |
| Datei-/Key-Krypto  | Android Keystore + **Google Tink** |
| KI-Strukturierung *(optional, standardmäßig aus)* | Claude REST-API (`claude-opus-4-8`) via OkHttp/Retrofit + kotlinx.serialization |
| PDF-Erzeugung      | `android.graphics.pdf.PdfDocument` (integriert) |
| minSdk / targetSdk | 26 / 35 |

Kein offizielles Kotlin-SDK für Claude — die App ruft `POST https://api.anthropic.com/v1/messages`
direkt auf (Header `x-api-key`, `anthropic-version: 2023-06-01`) und nutzt **Structured Outputs**
(`output_config.format.type = "json_schema"`) für die Abzugsfähigkeits-Entscheidung.

---

## Voraussetzungen

- **Android Studio Ladybug** (2024.2) oder neuer
- **JDK 17 bis 21.** Das Projekt kompiliert nach Java-17-Bytecode, deklariert aber keine
  `jvmToolchain` — es baut daher mit jedem JDK ab 17. Getestet wurde bisher nur JDK 21.
  **JDK 25 funktioniert nicht** (Kotlin 2.0.21 / Gradle 8.9 können die Versionskennung nicht lesen und
  brechen mit `IllegalArgumentException: 25.0.2` ab, bevor überhaupt kompiliert wird). Das betrifft
  insbesondere die in Android Studio mitgelieferte JBR neuerer Versionen.
- Android SDK mit Plattform **API 35** und Build-Tools
- **Optional:** ein **Claude API-Schlüssel** von <https://console.anthropic.com>. Wird **nur**
  gebraucht, wenn die KI-Prüfung eingeschaltet werden soll — die App ist ohne ihn voll funktionsfähig
  und stuft Belege lokal ein.

---

## Build

1. **`local.properties` anlegen** — wird von AGP zwingend gebraucht, ist gitignored und daher nach
   einem frischen `git clone` nicht vorhanden:
   ```bash
   echo "sdk.dir=/pfad/zu/Android/Sdk" > local.properties
   ```
2. Repository in **Android Studio** öffnen (`File → Open`) und Gradle synchronisieren lassen
   (*Sync Now*). Alle Abhängigkeiten sind in `gradle/libs.versions.toml` gepinnt.
3. Oder auf der Kommandozeile:
   ```bash
   export JAVA_HOME=/pfad/zu/jdk-21     # JDK 17–21, NICHT 25
   ./gradlew :app:assembleDebug --rerun-tasks
   ```

> **`--rerun-tasks` ist kein Detail.** Ohne diesen Schalter meldet Gradle `BUILD SUCCESSFUL`,
> markiert alle Tasks als `UP-TO-DATE` und führt **nichts** aus — auch keine Tests. Eine grüne
> Konsole ist ohne `--rerun-tasks` kein Beleg.

## Tests

```bash
./gradlew :app:testDebugUnitTest --rerun-tasks
```

Die Testanzahl **aus den XML-Dateien** zählen, nicht aus der Konsolenausgabe:

```bash
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/*.xml |
  awk -F'"' '{t+=$2;s+=$4;f+=$6;e+=$8} END {print "tests="t,"skipped="s,"failures="f,"errors="e}'
# erwartet: tests=352 skipped=0 failures=0 errors=0
```

## Ausführen / Sideloaden

**Variante A — direkt aus Android Studio:**
1. Am Gerät **USB-Debugging** aktivieren (Entwickleroptionen).
2. Gerät anschließen, in der Toolbar auswählen, **Run ▶**.

**Variante B — APK bauen und installieren:**
```bash
./gradlew :app:assembleDebug --rerun-tasks
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Es gibt derzeit **kein veröffentlichtes Release-APK** und keine Signaturkonfiguration: der Weg zur
App ist, sie selbst zu bauen und das Debug-APK zu sideloaden.

## Erster Start (Einrichtungsreihenfolge)

1. **Steuerprofil ausfüllen.** Alle Felder wirken sich auf das Ergebnis aus, drei davon erheblich:
   - Steuerklasse I–VI, Steuerpflichtigen-Typ, Familienstand
   - **zu versteuerndes Einkommen (zvE)** — *ohne diese Angabe bleibt die gesamte Ersparnis-Schätzung
     leer*
   - **Entfernung zur Arbeit und Arbeitstage pro Jahr** — *ohne diese Angaben ist die
     Entfernungspauschale 0, und die dominiert bei Angestellten die Werbungskosten*
   - Homeoffice-Tage, Gewerkschaftsbeiträge, Bundesland, Kirchensteuerpflicht, Kinderzahl
2. **Beleg fotografieren** → OCR auf dem Gerät → **lokale Einstufung anhand der hinterlegten
   Steuerregeln** (Kategorie, abzugsfähig ja/nein, zitierter §, Begründung). Dieser Schritt läuft
   immer und ohne Netzwerk.
3. *Optional:* **Einstellungen → KI-Unterstützung einschalten und Claude API-Schlüssel eintragen**
   (Schlüssel von <https://console.anthropic.com>, wird verschlüsselt gespeichert). Erst dann wird
   der erkannte Beleg-Text zusätzlich an Claude geschickt. Ist die KI aus oder schlägt der Aufruf
   fehl, gilt die lokale Einstufung — die App zeigt bei jedem Beleg an, woher das Urteil stammt.
4. **„Steuererklärung erstellen“** → kategorisiertes PDF + Zuordnung, welche Anlage/welches Feld
   jede Summe betrifft, samt Ersparnis-Schätzung, Fristen und Unterlagen-Checkliste. PDF liegt unter
   `filesDir/exports/steuererklaerung_{Jahr}.pdf` und kann geteilt/geöffnet werden.

Über **Einstellungen → „Alle Daten löschen“** werden DB, verschlüsselte Bilder, Keysets und der
API-Schlüssel unwiderruflich entfernt.

---

## Steuerregeln (wichtig, jährlich prüfen!)

Die Regeln sind in einer **versionierten, jahresbezogenen Tabelle** (`tax/TaxRuleTable.kt`) kodiert —
nicht als verstreute Konstanten. Jeder Eintrag zitiert seinen §, damit der Claude-Prompt und die
lokale Zusammenfassung übereinstimmen.

Verifizierte Anker **2025 und 2026** (Primärquellen EStG/BMF, geprüft am 12.08.2026):
- Arbeitnehmer-Pauschbetrag **1.230 €** — §9a EStG
- Handwerkerleistungen **20 %**, max. **1.200 €** — §35a Abs. 3 EStG
- Haushaltsnahe Dienstleistungen **20 %**, max. **4.000 €** — §35a Abs. 2 EStG
- Entfernungspauschale — §9 Abs. 1 Satz 3 Nr. 4 EStG: 2025 **30 ct** (km 1–20) / **38 ct** ab km 21,
  ab 2026 **38 ct ab dem ersten Kilometer**. Der Höchstbetrag von 4.500 € ohne eigenen Wagen wird
  **nicht automatisch angewandt**, sondern nur als Hinweis eingeblendet, sobald er erreicht sein
  könnte: die App erfasst das Verkehrsmittel nicht und kann daher nicht entscheiden, ob der Deckel
  überhaupt greift. Die Prüfung liegt bei der nutzenden Person.
- Homeoffice-Tagespauschale **6 €/Tag**, max. **1.260 €/Jahr** — §4 Abs. 5 Satz 1 Nr. 6c i. V. m.
  §9 Abs. 5 EStG
- Gewerkschaftsbeiträge ab 2026 **zusätzlich** zum Pauschbetrag abziehbar

Zusätzlich in `tax/TaxYearConstants.kt` (Tarifseite, ebenfalls primärquellengeprüft):
- Einkommensteuertarif **§32a Abs. 1 EStG** für 2025 und 2026 mit allen Zonen und Koeffizienten
  (Grundfreibetrag 12.096 € bzw. 12.348 €; Spitzensatz 42 % ab 68.481 € bzw. 69.879 €;
  Reichensteuer 45 % ab 277.826 €)
- Solidaritätszuschlag **5,5 %**, Freigrenze 19.950 €/39.900 € (2025) bzw. 20.350 €/40.700 € (2026),
  Milderungszone höchstens **11,9 %** des Unterschiedsbetrags — §§3, 4 SolzG 1995
- Kirchensteuer **8 %** (Bayern, Baden-Württemberg) bzw. **9 %** — Landesrecht
- Zumutbare Belastung **§33 Abs. 3 EStG**, gestaffelt nach BFH VI R 75/14 vom 19.01.2017
- Grenze für geringwertige Wirtschaftsgüter **800 € netto** — §6 Abs. 2 EStG

Kategorien: Werbungskosten, Sonderausgaben, außergewöhnliche Belastungen,
haushaltsnahe Dienstleistungen/Handwerkerleistungen.

> **Jährliche Aufgabe:** Vor jeder Steuersaison **`TaxRuleTable` UND `TaxYearConstants`** gegen
> aktuelle EStG/BMF-Primärquellen erneut verifizieren und in **beiden** einen neuen Jahres-Eintrag
> ergänzen. Wird nur eine der beiden erweitert, rechnet die App die Regeln des einen Jahres mit dem
> Tarif eines anderen — ohne Fehlermeldung.

---

## Status

Stand 16.08.2026. Die App **kompiliert** ohne Compiler-Warnungen, erzeugt ein Debug-APK und besteht
**352 JVM-Unit-Tests** (0 Fehler, 0 übersprungen) — nachgezählt aus den XML-Ergebnisdateien, nicht
aus der Konsolenausgabe.

Am 12.08.2026 erstmals auf einem Emulator (API 36) geprüft: Start, Room-Migration **v3 → v4** über
eine bestehende verschlüsselte Datenbank ohne Datenverlust, Speichern und Laden der neuen
Profilfelder, Ersparnis-Schätzung (60.000 € zvE 2025 → 14.415 € Einkommensteuer, 523 € Ersparnis),
Fristenberechnung, Kamera-Vorschau und dreiseitiger PDF-Export.

> **Noch nicht geprüft — bitte beim Lesen mitdenken:**
>
> - **Die Texterkennung an einem echten Foto.** Alle OCR-Testdaten sind getippter Text; echte
>   ML-Kit-Ausgabe ist unordentlicher (durcheinandergeratene Zeilen, verschmolzene Preisspalten,
>   `0`/`O`- und `1`/`l`-Verwechslungen). Dafür braucht es ein physisches Gerät oder eine
>   Webcam-Durchleitung in den Emulator. **Das ist die größte offene Lücke des Projekts.**
> - **Ein physisches Gerät.** Bisher lief die App ausschließlich im Emulator.
> - **Der KI-Pfad gegen die echte API.** Code, Schema und Fehlerbehandlung existieren und sind auf
>   Koordinator-Ebene getestet, ein Ende-zu-Ende-Aufruf ist aber nicht dokumentiert.
>
> Eine ausführliche und bewusst unbeschönigte Liste steht unter *Known gaps* in
> [CLAUDE.md](CLAUDE.md).

---

## Lizenz

Der Quellcode dieses Projekts steht unter der **Apache-Lizenz 2.0** — siehe [LICENSE](LICENSE).

**Eine Abhängigkeit ist ausdrücklich nicht quelloffen:** die Texterkennung nutzt
`com.google.mlkit:text-recognition`, ein proprietäres Google-Binary unter den
[ML-Kit-Nutzungsbedingungen](https://developers.google.com/ml-kit/terms). Die Apache-Lizenz gilt für
den Code in diesem Repository, nicht für dieses Binary. Ein vollständig freier Build wäre nur mit
einer anderen OCR-Engine möglich. Alle Abhängigkeiten und ihre Lizenzen sind in [NOTICE](NOTICE)
aufgeführt.

---

## Haftungsausschluss

Diese App ist ein **Vorbereitungswerkzeug**, kein Übermittlungsweg: kein ERiC, kein Backend, keine
Übertragung an das Finanzamt, kein Nutzerkonto. Die Erklärung wird von der nutzenden Person selbst
über ihr eigenes Mein ELSTER eingereicht.

Sie leistet **keine Hilfeleistung in Steuersachen** im Sinne des StBerG und ist **keine
Steuerberatung**. Alle Beträge sind Schätzungen mit bekannter Fehlerrichtung und müssen vor der
Abgabe geprüft werden. Für die abgegebene Erklärung ist allein die einreichende Person
verantwortlich. Es wird keine Haftung für die berechneten Zahlen übernommen.
