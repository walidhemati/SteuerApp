# Security Policy

SteuerApp handles receipt photographs, tax figures and an API key on a user's own device. This
document states what the project protects, what it deliberately does not, and how to report a
problem.

## Reporting a vulnerability

**Please do not open a public issue for a security problem.**

Use GitHub's private vulnerability reporting on this repository:
**Security → Report a vulnerability**. That opens a private channel visible only to the maintainer.

Please include what you did, what happened, what you expected, and the device/Android version. A
proof of concept helps. If the issue involves a receipt or personal data, describe it — do not attach
the real document.

This is a single-maintainer side project, not a funded security programme. There is no bounty and no
guaranteed response time. Reports are taken seriously and will be acknowledged as soon as
practicable.

## Threat model

The design assumes **one user, their own device, an APK they built or sideloaded themselves**. The
adversary it is built against is someone who obtains the device or its filesystem — a lost or stolen
phone, a backup, a forensic image — not a remote attacker, because there is no server to attack.

What follows from that:

- Receipt images are encrypted with **Tink StreamingAEAD** under a key wrapped by the
  hardware-backed **Android Keystore** and written as `.enc`. Plaintext JPEG exists only in memory.
- The Room metadata database is **SQLCipher**-encrypted. The passphrase is randomly generated and
  stored as Tink ciphertext, never in plaintext and never hardcoded.
- `android:allowBackup="false"` — the app is excluded from cloud backups.
- The app requests exactly two permissions, `CAMERA` and `INTERNET`, and declares one non-exported
  `FileProvider` scoped to the export directory.
- There is **no backend, no telemetry, no analytics and no crash reporting.** The only outbound host
  in the entire application is `api.anthropic.com`, and only on the opt-in AI path.

## Known limitations — read before copying anything from this repository

### The API key storage pattern does not survive store distribution

The Claude API key is entered once in Settings and stored as Tink AEAD ciphertext. It is never in
source, never in a build file, and never in the APK.

**This is acceptable only because this is a single-user, sideloaded app whose key never leaves its
owner's device.** It is not a pattern to copy into an app distributed through a store to many users:
a key that reaches a user's device is a key that user can extract, whatever it is wrapped in. An app
serving many users needs a backend that holds the credential and proxies the call.

This caveat is also recorded in the header comment of `ApiKeyStore`. It is stated here so it is
visible from outside the source file.

### "Alle Daten löschen" leaves the Keystore master key entry

`DataWiper.wipeAll()` removes the receipts directory, the SQLCipher database including its `-wal`,
`-shm` and `-journal` files, and all three preference files (`secure_prefs`, the Tink keyset store
`steuer_keysets`, and `app_prefs`) with their underlying XML.

It does **not** call `deleteEntry` on the Android Keystore alias `android-keystore://steuer_master_key`.

Nothing decryptable survives, because the Tink keysets that the master key wrapped are gone — so this
is not a data-exposure hole. But "everything is deleted" is not literally true, and the project would
rather say so than let a reader assume otherwise.

### Release builds are unsigned and unminified

`isMinifyEnabled = false` and there is **no `signingConfigs` block**. No release build has ever been
produced. Only debug-signed APKs have ever existed. There is no published release, no tag and no
F-Droid metadata; building it yourself is the only supported route.

If you find an APK of this app distributed anywhere, it did not come from this project.

### OCR has never run on a real photograph

Every parser fixture is typed text. Real ML Kit output is messier. This is a correctness gap rather
than a security one, but it means input-handling on the real OCR path is genuinely untested.

## Out of scope

- Attacks requiring physical access to an **unlocked** device with the app already open.
- A rooted or compromised device. The Android Keystore is the trust anchor; if it falls, so does this.
- The proprietary ML Kit OCR binary and other third-party dependencies — report those upstream, but
  do tell us so the dependency can be pinned or replaced.
- Tax-calculation errors. Those are correctness bugs and belong in a **public** issue, where they can
  be discussed against the statute. Use the "Steuerregel falsch oder veraltet" template.
