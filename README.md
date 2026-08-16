# SteuerApp — persönlicher Einkommensteuer-Belegsammler & Erklärungs-Vorbereiter

Eine **Einzelplatz-Android-App** (ein Nutzer, sideloaded APK), die Belege fotografiert,
sie **auf dem Gerät** per OCR ausliest, **offline anhand hinterlegter Steuerregeln** einstuft
(die Claude-API ist optional und standardmäßig **aus**) und pro Beleg eine
Abzugsfähigkeits-Einschätzung (mit zitiertem §) **vorschlägt**, und daraus auf Knopfdruck
(*„Steuererklärung erstellen“*) ein kategorisiertes PDF inkl. Mein-ELSTER-Zuordnung erzeugt.
Alle Daten bleiben auf dem Gerät; es gibt kein Backend und kein Nutzerkonto.

> **Was diese App ist — und was nicht**
>
> Dies ist ein **Vorbereiter (Preparer)**, KEINE Übermittlungssoftware.
> Die App erstellt ein PDF und eine Feld-/Anlagen-Zuordnung. **Die Abgabe der Erklärung
> erfolgt ausschließlich durch Sie selbst über Ihr eigenes Mein ELSTER.**
> Es gibt **kein ERiC**, **kein Backend**, keine automatische Übermittlung an das Finanzamt.
> Die Ausgabe ist eine Entscheidungshilfe, keine Steuerberatung.

---

## Datenschutz- & Sicherheitsmodell

- **OCR läuft vollständig auf dem Gerät** (ML Kit Text Recognition v2, Latin/Deutsch).
  Belegbilder verlassen das Gerät **nie**.
- An `api.anthropic.com` wird **nur der minimale extrahierte Beleg-TEXT** gesendet — niemals
  Bild-Bytes.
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
| Datenbank          | Room + **SQLCipher** (verschlüsselt) |
| Datei-/Key-Krypto  | Android Keystore + **Google Tink** |
| KI-Strukturierung  | Claude REST-API (`claude-opus-4-8`) via OkHttp/Retrofit + kotlinx.serialization |
| PDF-Erzeugung      | `android.graphics.pdf.PdfDocument` (integriert) |
| minSdk / targetSdk | 26 / 35 |

Kein offizielles Kotlin-SDK für Claude — die App ruft `POST https://api.anthropic.com/v1/messages`
direkt auf (Header `x-api-key`, `anthropic-version: 2023-06-01`) und nutzt **Structured Outputs**
(`output_config.format.type = "json_schema"`) für die Abzugsfähigkeits-Entscheidung.

---

## Voraussetzungen

- **Android Studio Ladybug** (2024.2) oder neuer
- **JDK 17**
- Android SDK mit Plattform **API 35** und Build-Tools
- Ein **Claude API-Schlüssel** von <https://console.anthropic.com>

---

## Build

1. Repository/Ordner in **Android Studio** öffnen (`File → Open` → `steuer-app`).
2. Gradle synchronisieren lassen (*Sync Now*). Android Studio lädt alle Abhängigkeiten aus
   `gradle/libs.versions.toml`.
3. Falls der Gradle-Wrapper fehlen sollte (`gradle/wrapper/gradle-wrapper.jar` nicht vorhanden),
   im Projektverzeichnis einmalig ausführen:
   ```bash
   gradle wrapper --gradle-version 8.9
   ```
   *(Der Wrapper ist normalerweise bereits enthalten.)*

## Ausführen / Sideloaden

**Variante A — direkt aus Android Studio:**
1. Am Gerät **USB-Debugging** aktivieren (Entwickleroptionen).
2. Gerät anschließen, in der Toolbar auswählen, **Run ▶**.

**Variante B — APK bauen und installieren:**
```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Erster Start (Einrichtungsreihenfolge)

1. **Einstellungen → Claude API-Schlüssel eintragen** (Schlüssel von
   <https://console.anthropic.com>). Wird verschlüsselt gespeichert.
2. **Steuerprofil ausfüllen** (Steuerklasse I–VI, Steuerpflichtigen-Typ, Familienstand).
3. **Beleg fotografieren** → OCR auf dem Gerät → Claude strukturiert & bewertet den Beleg
   (Kategorie, abzugsfähig ja/nein, zitierter §, Begründung).
4. **„Steuererklärung erstellen“** → kategorisiertes PDF + Zuordnung, welche Anlage/welches Feld
   jede Summe betrifft. PDF liegt unter `filesDir/exports/steuererklaerung_{Jahr}.pdf` und kann
   geteilt/geöffnet werden.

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
  ab 2026 **38 ct ab dem ersten Kilometer**; Höchstbetrag 4.500 € ohne eigenen Wagen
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

Die App **kompiliert**, erzeugt ein signiertes Debug-APK und bestehende **352 JVM-Unit-Tests**
(0 Fehler, 0 übersprungen, 0 Compiler-Warnungen).

Am 12.08.2026 erstmals auf einem Emulator (API 36) geprüft: Start, Room-Migration **v3 → v4** über
eine bestehende verschlüsselte Datenbank ohne Datenverlust, Speichern und Laden der neuen
Profilfelder, Ersparnis-Schätzung (60.000 € zvE 2025 → 14.415 € Einkommensteuer, 523 € Ersparnis),
Fristenberechnung, Kamera-Vorschau und dreiseitiger PDF-Export.

> **Noch nicht geprüft:** die Texterkennung an einem echten Foto. Alle OCR-Testdaten sind getippter
> Text; echte ML-Kit-Ausgabe ist unordentlicher. Dafür braucht es ein physisches Gerät oder eine
> Webcam-Durchleitung in den Emulator.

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
