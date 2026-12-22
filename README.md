<div align="center">

<img src="fastlane/metadata/android/en-US/images/icon.png" width="120" alt="KashPass">

# KashPass™

**Your KeePass vault on your phone. No internet access, and every save is checked.**

[<img src="https://img.shields.io/github/v/release/OneKashLabs/KashPass?logo=github&label=GitHub&style=for-the-badge" height="36">](https://github.com/OneKashLabs/KashPass/releases)
[<img src="https://img.shields.io/badge/License-AGPL%203.0-blue.svg?style=for-the-badge" height="36">](LICENSE)
[<img src="https://img.shields.io/badge/Sponsor-%E2%9D%A4-pink?style=for-the-badge&logo=github" height="36">](https://github.com/sponsors/one-kash)

APK signing certificate (SHA-256):<br>
`D4:B7:D3:9C:9F:AD:18:9B:C4:17:C6:44:11:00:5E:BD:5F:78:1A:F2:3D:74:62:C1:C0:99:1C:5E:DD:04:4F:E0`

---

<table>
<tr>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-vault.png" width="180"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02-no-internet.png" width="180"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-search.png" width="180"></td>
</tr>
<tr>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-copy.png" width="180"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05-fingerprint.png" width="180"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/06-edit.png" width="180"></td>
</tr>
<tr>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/07-no-overwrite.png" width="180"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/08-backups.png" width="180"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/09-open-source.png" width="180"></td>
</tr>
</table>

---

</div>

## Use with KeePass 2

You keep your vault in a storage app, such as Google Drive, and manage it in KeePass 2 on your
computer. KashPass opens that file on your phone: find a login, copy a password, edit an entry,
save.

KashPass is an independent app, not affiliated with KeePass.

## No internet access

Without Android's internet permission, the app can't open a network connection. No accounts,
analytics, ads or crash reporting. Your storage app syncs the file, and a link you open from an
entry goes to your browser.

Two permissions are granted at install: biometric unlock and hiding other apps' overlays. The
camera permission is asked for only when you tap Scan QR code to set up a one-time code; frames are
read in memory and never saved. `aapt2 dump permissions` also lists `org.onekash.kashpass.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`,
which AndroidX defines so that only KashPass can send to its own receivers.

## Checked saves

- Before writing, KashPass reads the file again. If the file changed since you opened it, nothing is
  written, and you choose: save your edits as a copy (merge it in KeePass 2 with File,
  Synchronize), reload, or keep editing.
- After writing, it reads the saved file back and decrypts it, with the same checks as when you
  unlock. If a check fails, KashPass reports a failed save and keeps your edits.
- KashPass keeps an encrypted backup of the file on the phone at each open and save. If the file
  can't be opened, the lock screen offers the newest good backup, read-only, and you can save it as
  a new file.
- KashPass shows a banner when an older version of the file opens, such as one restored from
  version history.

Android can't check a file and write it in one step, so a change from your computer that hasn't
synced to the phone yet is overwritten. It stays in the storage app's version history, if it keeps
one, and File, Synchronize in KeePass 2 merges it back. Let the storage app finish syncing before
you edit on the other device.

## Saves open in KeePass 2

Edits follow KeePass 2's rules: the old version goes to the entry's history, and a deleted entry
goes to the recycle bin when the vault has one. Everything you don't edit is kept, attachments and
custom data included.

Before each release that changes the vault code, the tests save a file after each kind of edit and
open it with KeePass 2's own library, which must read the same content, apart from two
[known differences](docs/SECURITY_DESIGN.md#tests-against-keepass-2). KeePass 2.48 and later open
these files. Releases before 2.48 drop KDBX 4.1 data such as group tags, and releases before 2.47
refuse Argon2id and XML 2.0 key files. Before each release, KeePass 2 on a Windows PC opens
KashPass's saves, adds an entry and saves them, and KashPass must open the results.

## Its own KDBX and crypto code

KashPass reads and writes KDBX with its own code and no third-party library; only AES, SHA-1 (for
one-time codes), SHA-256, SHA-512, compression and random numbers come from Android. QR codes are
decoded by ZXing, which has no dependencies.
[How KashPass is built and tested](docs/SECURITY_DESIGN.md) explains why and lists each primitive with its test vectors.

## What it does

- Opens KDBX 4.0 and 4.1 vaults with a password, a key file, or both: AES-256 or ChaCha20, with
  AES-KDF, Argon2d or Argon2id.
- Reads the file through Android's file picker, or from a file manager's Open with.
- Lists entries A to Z, filters by group, and searches titles, user names, group names, URLs,
  notes, tags and custom fields, never passwords or protected fields.
- Reveals and copies any field. A copy is marked sensitive and cleared after 30 seconds; if Android
  has stopped KashPass by then, as soon as it runs again. If KashPass is in the background then,
  the clear removes whatever the clipboard holds, including text from another app.
- Adds, edits and deletes entries.
- Generates passwords: 8 to 64 characters, or 3 to 10 words from EFF's long word list. It shows how
  strong the result is and remembers the options, never the password.
- Shows one-time codes (TOTP) from KeePass 2's TimeOtp fields or an `otpauth://` link in the
  `otp` field, with the next code under it. Codes stay hidden until you tap the eye; copy works
  while they are hidden.
- Sets up a one-time code from the site's QR code (camera or image) or a typed key, in the fields
  KeePass 2 reads. With the key and the password in one vault, one unlock gives both factors; to
  keep them apart, store the keys in a second vault or an authenticator app.
- Unlocks with a fingerprint or face once you turn it on (Class 3 biometrics only).
- Locks when the screen turns off, one minute after you leave, or on Lock.

## Protections

- Refuses unsafe unlock (key-derivation) settings, and a file whose settings are weaker than when it
  last opened, a sign someone replaced it.
- Never writes decrypted entries, passwords or key files to disk or logs.
- Blocks screenshots, screen recording and other apps' overlays. Autofill is off, and the keyboard
  is asked not to learn password fields.

## What it doesn't do

No autofill, sync servers, vault creation, KDBX 3, opening attachments, or counter-based (HOTP) and
Steam codes, to keep the code that handles your vault small. Create vaults in [KeePass 2](https://keepass.info/).

## Security

- [How KashPass is built and tested](docs/SECURITY_DESIGN.md)
- [Threat model](docs/THREAT_MODEL.md), with a mapping to OWASP MASVS
- [Reporting a vulnerability](SECURITY.md)
- [Privacy policy](PRIVACY.md)

## Requirements

- Android 12 or later.
- A KDBX 4 vault. KeePass 2.57 and later always save KDBX 4. Earlier versions, from 2.35, save
  KDBX 4 once the vault uses Argon2 (File, Database Settings, Security); a KDBX 3.1 file converts
  the same way.
- Tested with KeePass 2.62.

## Verify your download

Each release on [GitHub Releases](https://github.com/OneKashLabs/KashPass/releases) lists the
APK's SHA-256. [AppVerifier](https://github.com/soupslurpr/AppVerifier) or
`apksigner verify --print-certs` shows the signing certificate, which must match the one above.
Google Play installs carry Google Play's certificate instead.
Release APKs are reproducible: building the release commit gives the same APK, apart from its
signature.

---

<details>
<summary><strong>For developers</strong></summary>

### Build

```bash
git clone https://github.com/OneKashLabs/KashPass.git
cd KashPass
./gradlew assembleDebug
./gradlew :vault-core:test testDebugUnitTest
```

Requires JDK 21 and an Android SDK with platform 37 (`sdk.dir` in `local.properties`).
`./gradlew assembleRelease` builds an unsigned release APK; releases are signed afterwards with
`apksigner`.

### How it is built

- `vault-core`: pure Kotlin. KDBX 4 reading and writing, key derivation and the open and save
  checks, tested on the JVM.
- `app`: Jetpack Compose UI with Material 3, and the file access through Android's file picker.
- Dependencies are pinned and checksum-verified (`gradle/verification-metadata.xml`).

See [CONTRIBUTING.md](CONTRIBUTING.md). Report security issues privately, as described in
[SECURITY.md](SECURITY.md).

</details>

---

<div align="center">

**[Website](https://kashpass.onekash.org)** · **[Issues](https://github.com/OneKashLabs/KashPass/issues)** · **[Releases](https://github.com/OneKashLabs/KashPass/releases)** · **[Changelog](CHANGELOG.md)** · **[Privacy](PRIVACY.md)** · **[Security](SECURITY.md)**

Copyright (C) 2026 onekash labs. Licensed under the [GNU Affero General Public License v3.0](LICENSE)
or (at your option) any later version. Third-party notices: [NOTICE](NOTICE).
The KashPass name and icon are trademarks of onekash labs and are not covered by the AGPL.
Commercial license: [LICENSING.md](LICENSING.md).

</div>
