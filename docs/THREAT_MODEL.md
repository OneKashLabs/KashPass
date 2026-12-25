# KashPass threat model

Method: OWASP's four threat-modeling questions, with STRIDE (spoofing, tampering, repudiation,
information disclosure, denial of service, elevation of privilege) applied to each element of the
data-flow diagram. The last section maps the result to the
[OWASP MASVS](https://mas.owasp.org/MASVS/) v2.1.0 controls.

Where a unit test checks a mitigation, the table names it. Why the KDBX and crypto
code is KashPass's own, and the tests against KeePass 2, are in
[SECURITY_DESIGN.md](SECURITY_DESIGN.md). Report a vulnerability as [SECURITY.md](../SECURITY.md)
describes.

Status: Mitigated, Partly mitigated, or Accepted.

## 1. What are we working on?

KashPass opens a KDBX 4 vault through Android's file picker, shows and edits entries, saves back
to the same file, and locks. It keeps a list of up to three vaults, with one unlocked at a time. It
has no internet permission.

### Assets

1. The master password, the key file and the key derived from them, held in memory while the vault
   is unlocked.
2. The decrypted vault: passwords, protected fields, notes and attachments, in memory only.
3. The vault file in your storage app: that it stays intact and opens.
4. Encrypted vault bytes: the file, backups on the phone, and copies you save. Each is a target for
   offline password guessing.
5. Metadata, for each listed vault: the names and locations of the vault file and key file, when it
   was last opened, its key-derivation settings, the time of its newest change, backup times.

### Attackers

| | Attacker | In scope |
|---|---|---|
| A1 | Someone holding the unlocked phone briefly, or seeing the screen | Yes |
| A2 | Someone with write access to the vault file: a compromised cloud account, a shared folder | Yes |
| A3 | An ordinary app on the same phone, with no root, accessibility service or special permission | Yes |
| A4 | A malicious or faulty dependency, or a compromised build or release | Yes |
| A5 | Accidents: edits on two devices, interrupted saves, storage apps that misbehave | Yes |
| A6 | An app with accessibility access that does not declare itself an accessibility tool, on Android 14 and later | Partly |
| A7 | Someone who can edit a vault you share and knows its password | Partly |
| | Root, malware with device-admin access, memory forensics | No |
| | An app with accessibility access on Android 12 and 13, or one that falsely declares itself an accessibility tool | No |
| | A compromised computer running KeePass 2; the storage service's own security | No |
| | A weak master password | No |

### Data flow

```mermaid
flowchart LR
  user([You])
  subgraph phone[Phone: KashPass app sandbox]
    ui[Screens]
    open[Open: header checks, key derivation, decode]
    save[Save: encode, compare, write, read back]
    mem[(Unlocked vault in memory)]
    bk[(Encrypted backups)]
    prefs[(Settings, file locations, last-seen KDF settings)]
    bio[(Biometric unlock key, Keystore-sealed)]
  end
  subgraph os[Android]
    picker[File picker and storage app]
    clip[(Clipboard)]
    ime[Keyboard]
    screen[Screenshots, recents, overlays]
    intents[Other apps' intents]
  end
  file[(Vault file)]
  kp2([KeePass 2 on a computer])
  build([Dependencies, build, release])

  user --> ui
  ui <--> ime
  ui --> clip
  ui -.-> screen
  intents --> ui
  picker <--> open
  save --> picker
  picker <--> file <--> kp2
  open --> mem --> ui
  open --> bk
  save --> bk
  open --> prefs
  ui --> bio
  build -.-> phone
```

### Trust boundaries

- B1: the app sandbox and the storage app that holds the file.
- B2: the app and the clipboard and keyboard.
- B3: the app and the screen.
- B4: the app and other apps' intents.
- B5: build inputs and the APK you install.
- B6: file bytes before the HMAC checks (untrusted) and after (authenticated by your password, so
  written by you or by A7).

## 2 and 3. What can go wrong? What are we going to do about it?

### Vault file and storage app (B1, B6)

| | Threat | Mitigation | Tests | Status |
|---|---|---|---|---|
| S | A2 replaces the file with one that has weaker key-derivation settings, to speed up guessing | KashPass remembers the settings last seen for each listed vault and refuses weaker ones. Switching vaults keeps them; choosing the file again in the file picker, or removing the vault, resets them | `KdfPolicyTest`, `BaselineCompatibilityTest`, `VaultOpenerTest`, `VaultFileAccessTest` | Mitigated |
| S | A2 replaces the file with a vault made with a password they know | The header HMAC fails under your password, and KashPass reports a wrong password | `VaultOpenerTest` | Mitigated |
| T | A2 edits bytes in the file | Header SHA-256, header HMAC and every block HMAC are checked before decryption, and the XML header hash when present; no option skips them | `DecoderChecksRuleTest`, `KdbxDecoderTest` | Mitigated |
| T | A2 rolls the file back to an older version | KashPass remembers the newest change seen per listed vault; an older file opens with a banner. Choosing the file again in the file picker, or removing the vault, resets it, and neither needs an unlock | `NewestChangeTest`, `RollbackTest` | Mitigated |
| S, D | A7 writes misleading entries, or attachments made to exhaust memory or hide content | Text attachments open only up to 1 MB, strictly decoded, in memory; other attachments don't open. Only `http` and `https` links open, after a tap | `EntryAttachmentsTest`, `AttachmentTextProperties`, `WebLinkTest` | Partly mitigated: KashPass can't tell a misleading entry from a real one |
| T | A5: the file changes on the computer while it is open on the phone | Before writing, KashPass re-reads the file and stops if its SHA-256 changed | `SafeSaverTest` | Partly mitigated: Android's file access has no compare-and-write, so a computer change the storage app hasn't synced yet is overwritten. It stays in the storage app's version history, if it keeps one |
| T | A5: a write fails part way, or the storage app ignores truncation | The whole file is encoded in memory first; write mode `"rwt"`, a full read-back decode, a pending-save marker, and the last good copy offered read-only | `SafeSaverTest`, `LastGoodCopyTest` | Mitigated |
| D | A crafted header declares fields larger than the file, to exhaust memory | Each length is compared with the bytes left before allocating; header budgets come from the heap | `KdbxHeaderReaderTest`, `HeaderMemoryTest` | Mitigated |
| D | A huge file, a compressed bomb, deep XML nesting or entity expansion | Size limits from the heap, checked while reading and inflating; a nesting limit; a DOCTYPE is never interpreted, so no entity can be defined; only the five predefined entities and character references are resolved; a vault with a DOCTYPE opens read-only | `VaultSizeLimitTest`, `GzipReaderTest`, `XmlReaderTest` | Mitigated |
| D | Argon2 memory larger than the app's heap | Refused before derivation | `VaultOpenerTest` | Mitigated |
| D | A2 raises the key-derivation work so unlocking takes minutes | KashPass warns before deriving and derives only after "Unlock anyway"; Back stops a running derivation | `SlowKdfTest`, `KdfPolicyTest`, `LockViewModelTest` | Mitigated |
| D | The storage app never answers | A 30-second deadline on each call | `DeadlineStorageTest` | Mitigated |
| E | A parser bug lets crafted bytes run code | All parsing is Kotlin; native code (Android's crypto provider) only computes SHA-256 and SHA-512 over file and key bytes and AES over the KDF state; the decoder is fuzzed | `DecoderFuzzTest`, `FuzzReplayTest` | Mitigated |

### Open and save code

| | Threat | Mitigation | Tests | Status |
|---|---|---|---|---|
| T | A save writes key-derivation settings an open would refuse | The encoder checks the settings it wrote before deriving; the saver checks the encoded header again | `HeaderWriterFoldTest`, `KdbxEncoderTest`, `SafeSaverTest` | Mitigated |
| T | A writer bug makes a file only KashPass can read | KeePass 2's own library opens every test save; a second reader with no shared container code (it shares only the Argon2 code) reads KashPass's saves in the default run | `KeePass2SaveTest`, `GeneratedVaultRoundTripTest` | Mitigated |
| I | A save reuses the master seed, IV, KDF salt or inner stream key | All four are drawn fresh from `SecureRandom` on each save | `SaveFreshnessTest` | Mitigated |
| T | A save drops data KashPass doesn't edit | Unknown XML is kept and unedited parts are copied byte for byte | `OwnedSaveRoundTripTest`, `BinaryPoolTest` | Mitigated |
| T | A key-derivation bug gives a wrong key | Published vectors, and KashPass opens the KeePass 2 test vaults | `KdfEngineTest`, `Blake2bTest`, `FixtureContentTest` | Mitigated |
| I | The key file's bytes are kept | The key file is read on each unlock, zero-filled after use, and never stored | `KeyFileTest`, `KeyUnlockTest` | Mitigated |
| D | A save runs out of memory after writing | Memory limits are checked before any backup, marker or write | `SafeSaverTest`, `FixedHeapLimitTest` | Mitigated |

### Unlocked vault in memory

| | Threat | Mitigation | Tests | Status |
|---|---|---|---|---|
| I | A1 picks up the unlocked phone | Locks on screen off, one minute after leaving the app or its window losing the focus (two while a file picker KashPass opened is showing), and on Lock. A lock also clears a password typed on the lock screen. A save in progress covers the screen at once and delays dropping the vault by at most 30 seconds | `LockControllerTest`, `LockFlowTest` | Mitigated |
| I | Something keeps the vault or key after a lock | Locking releases them and stops a running key derivation | `LockControllerTest`, `SaveCoordinatorTest`, `LockViewModelTest` | Mitigated |
| I | Key material stays in memory after a lock | The container zero-fills the buffers it owns; Kotlin strings and the platform's internal AES key copies can't be cleared | `KdbxDecoderZeroingTest`, `KdbxEncoderZeroingTest` | Accepted: memory forensics is out of scope |
| I | Android saves screen state, with vault content, to disk | No saved instance state | `ArchitectureRulesTest`, `LockFlowTest` | Mitigated |
| D | A generated password is pasted into a site, then a lock drops the unsaved entry | After Copy the editor says to save before leaving KashPass | `PasswordSectionTest` | Partly mitigated: you must save |
| I | A crash leaves the vault open or a password on the clipboard | An uncaught exception locks the vault and clears a copied password first | `LockOnCrashTest` | Mitigated |

### Screen, keyboard and clipboard (B2, B3)

| | Threat | Mitigation | Tests | Status |
|---|---|---|---|---|
| I | Screenshots, screen recording, the recents preview | `FLAG_SECURE` on the window before its first frame, and on every sheet and dialog | `MainActivityTest`, `ArchitectureRulesTest` | Mitigated |
| I | A6 reads KashPass's screens, or what you type, through Android's accessibility service | KashPass marks its windows and their accessibility events sensitive. Android 14 and later hide these from services not declared as accessibility tools | `ProtectWindowTest`, `ArchitectureRulesTest`, `MainActivityTest`, `LockFlowTest` | Partly mitigated: any accessibility service can read and change the text field you are typing in, including the vault password; one that filters key events can read a hardware keyboard. Not marked: the first event of a menu or tooltip, the text selection toolbar and the cursor handles, which hold no vault content. Not tested: looking up a view by its number |
| T | A6 presses KashPass's buttons | The same mark hides the buttons, and Android 17 drops taps sent at screen positions | `ProtectWindowTest` | Partly mitigated: on Android 14 and 15 a service can tap at screen positions. Not tested: taps on Android 16, and D-pad and key presses |
| I | A1 sees the names of your vaults and key files on the lock screen | The names show before unlock, so you can choose one, and vaults whose names look the same also show when each was last opened. Locations and contents don't show | | Accepted: if a name tells too much, rename the file, then choose it again in KashPass |
| I | A1 reads passwords over your shoulder | Passwords and protected fields stay masked until you reveal them | `BrowseViewModelTest` | Mitigated |
| T | A3 draws an overlay to trick taps | Other apps' overlays are hidden while KashPass shows | `MainActivityTest` | Mitigated |
| S | A3 shows a fake KashPass lock screen | No defence an app can add | | Accepted |
| I | The keyboard learns what you type | Password fields use a password keyboard; protected fields ask the keyboard not to learn | `NoLearningInputTest`, `EntryEditorTest` | Partly mitigated: title, user name, URL and notes keep normal typing help |
| I | An autofill service reads or offers to save fields | Autofill is off for every field and window | `EntryEditorTest`, `LockScreenTest`, `MainActivityTest` | Mitigated |
| I | Another app or a keyboard's clipboard history reads a copied password | The clip is marked sensitive and cleared 30 seconds later (if Android has stopped KashPass by then, as soon as it runs again), and on lock | `SensitiveClipboardTest` | Partly mitigated: a keyboard that ignores the sensitive mark can keep a copy |
| I | Camera frames or a chosen image of a one-time code's QR code are kept or seen by another app | The camera is asked for only at Scan QR code; frames are decoded in memory and never written; the preview draws inside KashPass's secure window; an image comes through the Photo Picker and is read in memory | `QrCodeReaderTest`, `EditorViewModelTest`, `ManifestPermissionsTest` | Mitigated |
| T | A malformed QR code or image (huge dimensions, hostile payload) crashes KashPass or writes a field the user did not see | Images are downsampled to at most 2048 pixels a side before decoding; a decode error is "no QR code"; a QR code fills the key field, and an empty title and user name on a new entry, all shown before Save | `QrCodeReaderTest`, `QrCodeReaderProperties`, `OtpInputTest`, `OtpProperties`, `EditorViewModelTest` | Mitigated |

### Other apps (B4)

| | Threat | Mitigation | Tests | Status |
|---|---|---|---|---|
| S, E | A3 sends intents to KashPass | The only exported component is one activity; it reads only a `content:` URI, which goes through the full open checks; unless the sender grants lasting write access, the file opens read-only and KashPass stores nothing about it | `MainActivityTest`, `LockFlowTest` | Mitigated |
| E | A3 hijacks a pending intent | The one pending intent, the clipboard-clear alarm, is explicit and immutable | `SensitiveClipboardTest` | Mitigated |
| E | An entry URL runs something on the phone | Only `http` and `https` URLs open, in the browser; URLs with user info don't open | `WebLinkTest` | Mitigated |
| S | A3 hands KashPass a file named like your vault | The lock screen says another app sent the file. It becomes your vault only when you tap Open this file. Invisible characters and extra spaces are left out of names, and the list says when vaults with the same name were last opened | `FileNameTest`, `VaultSheetViewModelTest`, `LockFlowTest` | Partly mitigated: letters of two scripts can look alike |
| S | A3 adds a fake storage provider to the file picker | It receives only encrypted bytes | | Accepted |

### Data stored on the phone

| | Threat | Mitigation | Tests | Status |
|---|---|---|---|---|
| I | Decrypted data reaches disk or logs | None is written; the app has no logging library | `SecretLeakageTest`, `ArchitectureRulesTest` | Mitigated |
| I | Android backup or device transfer copies KashPass's files | Backup is off and extraction rules exclude everything (manifest, no test); backups are in no-backup storage | `FileBackupStoreTest` | Mitigated |
| T, D | A1 removes a vault from the list on the lock screen, which deletes its backups | KashPass asks first, in different words when the last save may not have finished. The vault file is never deleted, and the current vault can't be removed | `VaultSheetViewModelTest`, `VaultFileAccessTest` | Accepted: someone holding the unlocked phone can also clear the app's data |
| D | A1 turns off a vault's biometric unlock without unlocking it, by failing the fingerprint until Android locks it out or by removing the vault | KashPass deletes the stored key. After a lockout the lock screen says why; a removal asks first. No other vault's prompt opens by itself for the 30 seconds of the lockout | `BiometricUnlockTest`, `LockViewModelTest` | Accepted: the password still opens the vault |
| T | A backup is damaged in storage | Its SHA-256, in its name, is checked before use | `BackupOpeningTest` | Mitigated |
| I | Old backups are encrypted with a password you changed because it leaked | You set Copies to keep (default 3); setting it to 1 keeps only the newest. The newest copy is deleted only when you remove the vault, and nothing is trimmed while a save is unverified | | Accepted: reading them needs root or a forensic copy of the phone |
| I | The biometric unlock file is copied off the phone | It holds the password's SHA-256 as AES-256-GCM ciphertext under a non-exportable Keystore key, in no-backup storage. It is the only secret KashPass stores. The key settings are in `KeystoreUnlockKeyStore` | `StoredKeyCompatibilityTest` | Mitigated |
| S | Someone with the phone and its PIN unlocks the vault | The key needs a Class 3 biometric for each use, with no PIN fallback | | Mitigated |
| S | Someone who knows the PIN adds their fingerprint | A new enrollment invalidates the key, and KashPass deletes it | `BiometricUnlockTest` | Mitigated |
| E | A rooted phone asks the Keystore to decrypt | The key works only after a Class 3 biometric, checked in secure hardware | | Accepted: root is out of scope |
| I | Someone breaks the Keystore and extracts the sealed hash | The hash is unsalted SHA-256 of the password, the password part of KeePass 2's composite key. With the vault file it unlocks the vault without the password, and it allows guessing the password at SHA-256 speed, skipping the KDF | | Accepted: needs a Keystore or secure-hardware break; turn biometric unlock off to avoid it |

### Build and release (B5)

| | Threat | Mitigation | Tests | Status |
|---|---|---|---|---|
| T | A dependency download is swapped | Gradle checks every artifact's SHA-256 and the wrapper's checksum | | Mitigated |
| T | A dependency update changes how vaults are read or written | No KDBX or crypto library is in the build, and the test run fails on an import or library outside a reviewed list | `DependencyRuleTest` | Mitigated |
| E | A library or a manifest edit adds a permission, such as internet access | The test run fails on any permission outside the allowed four in the merged manifest, and on `java.net` in the app's code | `ManifestPermissionsTest`, `ArchitectureRulesTest` | Mitigated |
| T | The released APK differs from the source | Release APKs are reproducible; anyone can rebuild and compare | | Mitigated |
| S, T | The signing key leaks and someone signs an update that installs over KashPass | A dedicated release key, used only for KashPass | | Accepted |
| T | A runtime library has a known vulnerability | Few runtime libraries, pinned and reviewed | | Partly mitigated: no automated vulnerability scan |

## 4. Did we do a good enough job?

- The default test run covers every test named above except the KeePass 2 comparisons, which run
  before each release that changes the vault code.
- The Keystore key settings for biometric unlock have no automated test, because Robolectric has
  no Keystore.
- The code has had no outside security review.
- The rows marked Partly mitigated or Accepted are the known limits.
- This model is reviewed when a change crosses a trust boundary.

## OWASP MASVS v2.1.0

| Control | KashPass |
|---|---|
| STORAGE-1: The app securely stores sensitive data. | No decrypted data is stored. See Data stored on the phone. |
| STORAGE-2: The app prevents leakage of sensitive data. | See Screen, keyboard and clipboard, and Data stored on the phone. |
| CRYPTO-1: The app employs current strong cryptography and uses it according to industry best practices. | KDBX 4 ciphers and KDFs with checked settings, and fresh seeds on each save. See [SECURITY_DESIGN.md](SECURITY_DESIGN.md) for the primitives and their vectors. |
| CRYPTO-2: The app performs key management according to industry best practices. | See Unlocked vault in memory and Data stored on the phone. |
| AUTH-1: The app uses secure authentication and authorization protocols and follows the relevant best practices. | Not applicable: no accounts or servers. |
| AUTH-2: The app performs local authentication securely according to the platform best practices. | Biometric unlock decrypts with a Keystore key that needs the biometric for each use, so the decryption itself depends on the biometric. |
| AUTH-3: The app secures sensitive operations with additional authentication. | Not implemented: reveal, copy, edit and delete ask for nothing beyond the unlocked vault. Removing a vault from the list, which deletes its backups, needs only the unlocked phone and a confirmation. |
| NETWORK-1: The app secures all network traffic according to the current best practices. | Not applicable: no internet permission (`ManifestPermissionsTest`). |
| NETWORK-2: The app performs identity pinning for all remote endpoints under the developer's control. | Not applicable: no remote endpoints. |
| PLATFORM-1: The app uses IPC mechanisms securely. | See Other apps. |
| PLATFORM-2: The app uses WebViews securely. | Not applicable: no WebView. |
| PLATFORM-3: The app uses the user interface securely. | See Screen, keyboard and clipboard. |
| CODE-1: The app requires an up-to-date platform version. | Requires Android 12 (API 31) or later. |
| CODE-2: The app has a mechanism for enforcing app updates. | Not implemented: with no network access the app can't check for updates. Updates come from the store you installed from. |
| CODE-3: The app only uses software components without known vulnerabilities. | Partly: no automated vulnerability scan. See Build and release. |
| CODE-4: The app validates and sanitizes all untrusted inputs. | The vault file, key file and intents are untrusted. See Vault file and storage app, and Other apps. |
| RESILIENCE-1 to 4: platform integrity, anti-tampering, anti-static and anti-dynamic analysis. | Not implemented: KashPass doesn't detect root, tampering or debuggers. A check that runs on the phone it checks can be bypassed there, and a rooted phone is out of scope. |
| PRIVACY-1: The app minimizes access to sensitive data and resources. | Two install-time permissions, the camera asked for only at Scan QR code, plus the receiver permission AndroidX defines for the app (`ManifestPermissionsTest`); reads and writes only the files you pick. |
| PRIVACY-2: The app prevents identification of the user. | No accounts, identifiers, analytics or network access. |
| PRIVACY-3: The app is transparent about data collection and usage. | [PRIVACY.md](../PRIVACY.md) lists everything stored on the phone. |
| PRIVACY-4: The app offers user control over their data. | You set Copies to keep, delete single backups except the newest, remove a vault with all its backups, turn biometric unlock off, or clear the app's data. |
