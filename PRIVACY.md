# Datenschutzerklärung — SteuerApp

*(English summary at the end.)*

Stand: 16.08.2026

SteuerApp verarbeitet Steuerbelege — also besonders sensible Daten. Diese Erklärung beschreibt, was
die App tut, und zwar so, dass es am Quellcode überprüfbar ist. Jede Aussage hier lässt sich im
Repository nachlesen.

## Kurzfassung

**Es gibt keinen Server.** Die App hat kein Backend, kein Nutzerkonto, keine Registrierung, keine
Telemetrie, keine Analytics und kein Crash-Reporting. Es werden keine Daten erhoben, an die
Entwicklung übermittelt oder mit Dritten geteilt.

Standardmäßig findet **überhaupt kein Netzwerkzugriff** statt.

## Welche Daten verarbeitet werden

Ausschließlich auf dem Gerät:

- **Belegfotos**, die Sie selbst aufnehmen
- **Der per Texterkennung ausgelesene Text** dieser Belege
- **Belegdaten**: Datum, Händler, Bruttobetrag, Umsatzsteuer, ggf. ausgewiesene Arbeitskosten,
  Kategorie und steuerliche Einstufung
- **Ihr Steuerprofil**: Steuerklasse, Familienstand, zu versteuerndes Einkommen, Bundesland,
  Kirchensteuerpflicht, Kinderzahl, Entfernung zur Arbeit, Arbeitstage, Homeoffice-Tage,
  Gewerkschaftsbeiträge
- **Der Claude-API-Schlüssel**, falls Sie einen eintragen

## Wo diese Daten liegen

Alles bleibt im privaten App-Verzeichnis auf Ihrem Gerät:

- **Belegbilder** werden mit **Google Tink** (StreamingAEAD) verschlüsselt als `.enc`-Dateien
  gespeichert. Der Schlüssel liegt im **hardwaregestützten Android Keystore**. Das unverschlüsselte
  JPEG existiert nur im Arbeitsspeicher.
- **Die Datenbank** (Room) ist mit **SQLCipher** verschlüsselt. Die Passphrase wird zufällig erzeugt
  und ebenfalls über Tink/Keystore geschützt — sie steht nirgends im Klartext und ist nicht im
  Programmcode enthalten.
- **Der API-Schlüssel** wird nur als Tink-Chiffrat abgelegt. Er ist nicht im Quellcode und nicht im
  APK enthalten.
- `android:allowBackup="false"` — die App wird **nicht** in Android-Cloud-Backups aufgenommen.

## Wann Daten das Gerät verlassen

**Standardmäßig nie.** Texterkennung und steuerliche Einstufung laufen vollständig offline: die OCR
über ML Kit auf dem Gerät, die Einstufung über einen lokalen Regel-Klassifikator. Die
`INTERNET`-Berechtigung wird in diesem Zustand nie genutzt.

Es gibt **eine** Ausnahme, und sie erfordert zwei bewusste Handlungen von Ihnen: Sie müssen unter
*Einstellungen* die **KI-Unterstützung einschalten** (Voreinstellung: **aus**) **und** einen eigenen
API-Schlüssel hinterlegen. Erst dann gilt:

- Übertragen wird **ausschließlich der ausgelesene Beleg-Text**, niemals das Bild. Es gibt im
  gesamten Netzwerkcode keine Bild- oder Base64-Kodierung.
- Empfänger ist **Anthropic PBC** (`api.anthropic.com`), ein Anbieter mit Sitz in den USA. Die
  Übermittlung erfolgt damit in ein Drittland im Sinne der DSGVO. Es gelten die Bedingungen von
  Anthropic: <https://www.anthropic.com/legal/privacy>
- Beleg-Text kann Namen, Adressen, Kontoverbindungen oder Gesundheitsbezüge enthalten (etwa bei einer
  Arztrechnung nach §33 EStG). **Bitte schalten Sie die KI-Prüfung nur ein, wenn Sie das für Ihre
  Belege für vertretbar halten.** Die App funktioniert ohne sie vollständig.
- Sie können die Funktion jederzeit wieder ausschalten; die Einstufung fällt dann auf den lokalen
  Klassifikator zurück.

## Löschung

*Einstellungen → **„Alle Daten löschen“*** entfernt unwiderruflich: die Datenbank samt `-wal`-,
`-shm`- und `-journal`-Dateien, alle verschlüsselten Belegbilder, sämtliche Einstellungen
einschließlich der KI-Freigabe, den API-Schlüssel und die Tink-Keysets. Danach ist kein verbliebenes
Chiffrat mehr entschlüsselbar.

**Einschränkung, der Vollständigkeit halber:** der Schlüsseleintrag `steuer_master_key` im Android
Keystore selbst wird dabei nicht gelöscht. Da die von ihm geschützten Keysets entfernt sind, lässt
sich damit nichts mehr entschlüsseln. Siehe [SECURITY.md](SECURITY.md).

Ein Deinstallieren der App entfernt das gesamte App-Verzeichnis ohnehin.

## Ihre Rechte

Die Verarbeitung findet ausschließlich lokal auf Ihrem Gerät statt und wird von Ihnen selbst
gesteuert. Es gibt keine Stelle, die Ihre Daten verarbeitet oder herausgeben könnte — es existiert
kein Server und keine Kopie. Auskunft, Berichtigung, Löschung und Übertragbarkeit üben Sie unmittelbar
in der App aus (Belege bearbeiten, PDF exportieren, „Alle Daten löschen“).

Schalten Sie die KI-Prüfung ein, tritt Anthropic als weiterer Empfänger hinzu; für dessen
Verarbeitung gilt dessen Datenschutzerklärung.

## Änderungen

Diese Erklärung wird gemeinsam mit dem Code gepflegt. Ihre Historie ist über die Git-Historie dieses
Repositories nachvollziehbar.

---

## English summary

There is no server. No account, no telemetry, no analytics, no crash reporting, no data collection.
By default the app makes **no network calls at all**: OCR and tax classification both run on-device.

One exception, requiring two deliberate user actions — switching AI support on (default: off) **and**
entering your own API key. Only then is the **extracted receipt text** (never image bytes) sent to
`api.anthropic.com` (Anthropic PBC, USA — a third-country transfer under GDPR).

Receipt images are encrypted with Google Tink under an Android Keystore-backed key; the database is
SQLCipher-encrypted; the API key is stored only as ciphertext; `allowBackup` is false. Settings →
"Alle Daten löschen" irreversibly destroys the database, images, all preferences and the keysets. See
[SECURITY.md](SECURITY.md) for the threat model and known limitations.
