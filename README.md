<div align="center">

<img src="fastlane/metadata/android/en-US/images/icon.png" width="120" alt="KashPass">

# KashPass™

**Your KeePass vault on your phone. No internet access, and every save is checked.**

[<img src="https://img.shields.io/github/v/release/OneKashLabs/KashPass?logo=github&label=GitHub&style=for-the-badge" height="36" alt="Latest release">](https://github.com/OneKashLabs/KashPass/releases)
[<img src="https://img.shields.io/badge/License-AGPL%203.0-blue.svg?style=for-the-badge" height="36" alt="License: AGPL 3.0">](LICENSE)
[<img src="https://img.shields.io/badge/Sponsor-%E2%9D%A4-pink?style=for-the-badge&logo=github" height="36" alt="Sponsor">](https://github.com/sponsors/one-kash)

APK signing certificate (SHA-256):<br>
`D4:B7:D3:9C:9F:AD:18:9B:C4:17:C6:44:11:00:5E:BD:5F:78:1A:F2:3D:74:62:C1:C0:99:1C:5E:DD:04:4F:E0`

---

<table>
<tr>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-vault.png" width="180" alt="The entry list, A to Z"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02-no-internet.png" width="180" alt="The first screen, with Choose vault file"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-one-time-codes.png" width="180" alt="An entry with a one-time code"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-vaults.png" width="180" alt="The list of three vaults"></td>
</tr>
<tr>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05-generate.png" width="180" alt="The password generator"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/06-fingerprint.png" width="180" alt="Unlock with fingerprint"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/07-no-overwrite.png" width="180" alt="Not saved: the file changed since you opened it"></td>
<td><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/08-backups.png" width="180" alt="The list of vault backups"></td>
</tr>
<tr>
<td><img src="docs/screenshots/09-set-up-codes.png" width="180" alt="Setting up a one-time code: scan, choose an image or enter the key"></td>
<td><img src="docs/screenshots/10-search.png" width="180" alt="Search results with the matches highlighted"></td>
<td><img src="docs/screenshots/11-tags.png" width="180" alt="Adding a tag to an entry"></td>
<td><img src="docs/screenshots/12-move.png" width="180" alt="Moving an entry to another group"></td>
</tr>
<tr>
<td><img src="docs/screenshots/13-previous.png" width="180" alt="An entry with its previous passwords"></td>
<td><img src="docs/screenshots/14-characters.png" width="180" alt="Generating a password of random characters"></td>
<td><img src="docs/screenshots/15-codes.png" width="180" alt="The entries with a one-time code"></td>
<td><img src="docs/screenshots/16-dark.png" width="180" alt="The entry list in the dark theme"></td>
</tr>
<tr>
<td><img src="docs/screenshots/17-groups.png" width="180" alt="The menu of views and groups"></td>
<td><img src="docs/screenshots/18-attachments.png" width="180" alt="A text attachment with recovery codes"></td>
<td><img src="docs/screenshots/19-password.png" width="180" alt="Unlock with the vault password"></td>
<td><img src="docs/screenshots/20-about.png" width="180" alt="About KashPass"></td>
</tr>
</table>

---

</div>

## Use with KeePass 2

Keep your vault in a storage app, such as Google Drive, and manage it in KeePass 2 on your computer.
KashPass opens the same file on your phone, where you can search, copy and edit entries.

KashPass is not affiliated with KeePass.

## No internet access

KashPass doesn't have Android's internet permission, so it can't open a network connection. It has no
accounts, analytics, ads or crash reporting. Your storage app syncs the file, and links open in your
browser.

`aapt2 dump permissions` lists:

- Biometric unlock and hiding other apps' overlays, granted at install.
- Camera, asked for when you tap Scan QR code to set up a one-time code. Frames are read in memory
  and never saved.
- `org.onekash.kashpass.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which AndroidX defines so that
  only KashPass can send to its own receivers.

## Checked saves

- Before writing, KashPass reads the file again. If it changed since you opened it, nothing is
  written. You can save your edits as a copy, reload or keep editing. File, Synchronize in KeePass 2
  merges a copy.
- After writing, KashPass reads the file back and decrypts it, with the same checks as when you
  unlock. If a check fails, it reports a failed save and keeps your edits.
- Each open and save keeps an encrypted backup on the phone. If the file can't be opened, the lock
  screen offers the newest good backup, read-only, and you can save it as a new file.
- A banner shows when an older version of the file opens, such as one restored from version history.

Android can't check a file and write it in one step, so a save overwrites a change from your computer
that hasn't synced to the phone. Let the sync finish before you edit on the other device. If your
storage app keeps version history, the overwritten version is there, and File, Synchronize in
KeePass 2 merges it back.

## Saves open in KeePass 2

Edits follow KeePass 2's rules: the old version goes to the entry's history, and a deleted entry goes
to the recycle bin when the vault has one. Everything you don't edit is kept, including attachments
and custom data.

- Before each release that changes the vault code, tests save a file after each kind of edit and open
  it with KeePass 2's own library. It must read the same content, apart from two
  [known differences](docs/SECURITY_DESIGN.md#tests-against-keepass-2).
- Before each release, KeePass 2 on a Windows PC opens KashPass's saves, adds an entry and saves them.
  KashPass must open the results.
- KeePass 2.48 and later open these files. Older releases drop KDBX 4.1 data such as group tags, and
  releases before 2.47 refuse Argon2id and XML 2.0 key files.

## Its own KDBX and crypto code

KashPass reads and writes KDBX with its own code. Only AES, SHA-1 (for one-time codes), SHA-256,
SHA-512, compression and random numbers come from Android. ZXing, which has no dependencies, decodes
QR codes. [How KashPass is built and tested](docs/SECURITY_DESIGN.md) explains why and lists the
test vectors for each primitive.

## What it does

**Open and unlock**

- Opens KDBX 4.0 and 4.1 vaults with a password, a key file or both: AES-256 or ChaCha20, with
  AES-KDF, Argon2d or Argon2id.
- Opens the file from Android's file picker or a file manager's Open with.
- Keeps up to three vaults, one unlocked at a time. Tap Open another vault on the lock screen to add
  one. With two or more, switch by tapping the file name there, or Switch vault in Settings.
- Removes a vault from the list with a swipe, after asking. This deletes its backups on the phone,
  never the vault file. To remove the current vault, switch to another first.
- Unlocks with a fingerprint or face once you turn it on (Class 3 biometrics only).
- Locks when the screen turns off, one minute after you leave, or when you tap Lock.

**Find and copy**

- Lists entries A to Z: all, one group, those with a one-time code, or the expired ones.
- Searches titles, user names, group names, URLs, notes, tags and custom fields. Passwords and
  protected fields aren't searched.
- Reveals and copies any field.
- Lists an entry's previous passwords, each hidden until you tap its eye.
- Opens text attachments up to 1 MB, such as recovery codes, keys and certificates, and copies those
  up to 100,000 characters. Text means UTF-8, or UTF-16 with a byte order mark.
- Marks each copy as sensitive and clears it after 30 seconds. If Android has stopped KashPass by
  then, it is cleared when KashPass next runs. If KashPass is in the background, the clear removes
  whatever the clipboard holds, including text from another app.

**Edit**

- Adds, edits and deletes entries, moves them between groups and makes new top-level groups.
- Adds tags, picked from the vault or new, and removes them.
- Generates passwords of 8 to 64 characters, or 3 to 10 words from EFF's long word list, and shows
  their strength. Your options are kept for next time.

**One-time codes (TOTP)**

- Shows codes from KeePass 2's TimeOtp fields or an `otpauth://` link in the `otp` field, with
  the next code under it. Codes stay hidden until you tap the eye; you can copy one while it is
  hidden.
- Sets up a code from a QR code (camera or image) or a typed key, in the fields KeePass 2 reads.
- With the password and the code's key in one vault, one unlock gives both factors. To keep them
  apart, store the keys in a second vault or an authenticator app.

## Protections

- Refuses unsafe key-derivation settings.
- Refuses a file whose key-derivation settings are weaker than when it last opened. Someone may
  have replaced it.
- Never writes decrypted entries, passwords or key files to disk or logs.
- Blocks screenshots, screen recording and other apps' overlays.
- On Android 14 and later, hides its screens from accessibility services not declared as
  accessibility tools. Any accessibility service can read and change the text field you are typing
  in, including the vault password.
- Autofill is off in KashPass, and the keyboard is asked not to learn password fields.

## What it doesn't do

- Fill passwords in other apps (autofill).
- Sync with WebDAV or other servers. KashPass has no internet access.
- Create vaults. Use [KeePass 2](https://keepass.info/) for that.
- Open KDBX 3 vaults.
- Open attachments other than text, such as photos and PDFs. They are kept when you save.
- Show counter-based (HOTP) or Steam codes.

## Security

- [How KashPass is built and tested](docs/SECURITY_DESIGN.md)
- [Threat model](docs/THREAT_MODEL.md), with a mapping to OWASP MASVS
- [Reporting a vulnerability](SECURITY.md)
- [Privacy policy](PRIVACY.md)

## Requirements

- Android 12 or later.
- A KDBX 4 vault. KeePass 2.57 and later always save KDBX 4. In KeePass 2.35 to 2.56, choose Argon2
  under File, Database Settings, Security, then save; this also converts a KDBX 3.1 file.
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
- `app`: Jetpack Compose UI with Material 3, and file access through Android's file picker.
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
