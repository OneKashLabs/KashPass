# How KashPass is built and tested

Threats and their mitigations are in [THREAT_MODEL.md](THREAT_MODEL.md).

## Formats and key-derivation settings

KashPass opens KDBX 4.0 and 4.1 with AES-256 or ChaCha20 and with AES-KDF, Argon2d or Argon2id. It
refuses any other format, cipher or KDF before deriving a key.

On open and before each save, it also refuses:

- Argon2 with fewer than 1 iteration, parallelism outside 1 to 2^24-1, memory below 8 KiB, or a
  version other than 0x10 or 0x13
- AES-KDF with fewer than 1 round
- any value of 2^31 or more

Settings KeePass 2 calls weak open with a warning. KashPass remembers the settings last seen for
each listed vault and refuses a file whose settings now need less work, comparing AES-KDF and Argon2 in
units of KeePass 2's default work (`KdfPolicyTest`, `KdfEngineTest`, `BaselineCompatibilityTest`).

## Why the KDBX and crypto code is KashPass's own

AES, SHA-1, SHA-256, SHA-512, compression and random numbers come from Android's built-in providers.
The KDBX container, Argon2, BLAKE2b, ChaCha20, Salsa20, HMAC and the one-time code generator are
KashPass's own code because:

- The header is read once, from the bytes that are then decoded, so the settings KashPass checks,
  compares, stores and derives the key with are the same values (`OwnedOpenPathTest`). With a
  separate library, the app and the library each parse the header.
- No decode function takes an option to skip a hash or HMAC check (`DecoderChecksRuleTest`). Some
  KDBX libraries have one.
- Before deriving the key for a save, the encoder reads the settings back from the header it wrote,
  checks them, and derives the key with exactly those (`HeaderWriterFoldTest`).
- Every key, keystream and plaintext buffer the container owns is zero-filled after use
  (`KdbxDecoderZeroingTest`, `KdbxEncoderZeroingTest`). `javax.crypto.Mac` keeps its key where it
  can't be cleared, which is why HMAC is KashPass's own.
- Each header field length is compared with the bytes left in the file before anything is
  allocated, and size limits come from the device's heap. A field that claims 2 GB is refused as
  truncated (`KdbxHeaderReaderTest`, `HeaderMemoryTest`, `VaultSizeLimitTest`).
- A dependency update can't change how vaults are read or written (`DependencyRuleTest`).

Android accepts the desktop JDK's parameter type for raw ChaCha20 only from API 35, so ChaCha20 is
KashPass's own too.

No other project uses this code, and it has had no outside security review.

## Primitives

| Primitive | Code | Checked against |
|---|---|---|
| AES-256-CBC, outer cipher | Android | NIST SP 800-38A F.2.5 and F.2.6 (`AesCbcTest`, `PrimitiveVectorsTest`) |
| AES-KDF | KashPass, over Android's AES | The test toolkit's separate AES-KDF and the KeePass 2 test vaults (`KdfEngineTest`, `FixtureContentTest`) |
| ChaCha20, outer cipher and inner stream | KashPass | RFC 8439 sections 2.3.2, 2.4.2 and appendix A (`ChaCha20Test`) |
| Salsa20, inner stream | KashPass | eSTREAM and KeePass 2 self-test vectors (`Salsa20Test`) |
| HMAC-SHA-256 | KashPass, over Android's SHA-256 | RFC 4231 test cases 1 to 7 (`PrimitiveVectorsTest`); equal to the platform HMAC on random input (`HmacSha256Test`) |
| SHA-256, SHA-512 | Android | FIPS 180-4 example messages (`PrimitiveVectorsTest`) |
| One-time codes: HMAC-SHA-1, -256, -512 and TOTP | KashPass, over Android's SHA-1, SHA-256 and SHA-512 | RFC 2202 and RFC 4231 HMAC cases, RFC 6238 appendix B (`TotpTest`, `PrimitiveVectorsTest`); KeePass 2's `{TIMEOTP}` on a fixture with each key encoding and setting (`KeePass2TotpTest`) |
| BLAKE2b | KashPass | RFC 7693 appendix A and Python's hashlib (`Blake2bTest`) |
| Argon2d, Argon2id | KashPass | RFC 9106 vectors, 820 cases from the Argon2 reference implementation, and the KeePass 2 test vaults (`KdfEngineTest`, `FixtureContentTest`) |
| gzip | KashPass framing, Android's zlib | `GzipReaderTest`, `GzipWriterTest` |
| Random numbers | Android's `SecureRandom` | |
| Generated passwords | KashPass, drawing from `SecureRandom` | Equal chances for each character, every chosen set present, and the formula for the shown bits against a full count of small cases (`PasswordGeneratorTest`, `GeneratorOptionsTest`); the word list against EFF's file (`WordListTest`) |

The AES, SHA, HMAC, ChaCha20 and Salsa20 vectors run on the desktop JVM (`PrimitiveVectorsTest`)
and on Conscrypt, Android's default provider, under Robolectric (`ConscryptPrimitivesTest`).

## Tests against KeePass 2

KeePass 2's own library, built from source whose SHA-256 matches the one keepass.info publishes, is
the outside reader:

- It wrote the test vaults in `vault-core/src/test/resources/fixtures/`: each cipher, KDF, key-file
  format and compression setting, KDBX 4.1, an attachment split across blocks, and an empty
  password. `FixtureContentTest` pins their content.
- It opens every file KashPass saves in the tests, after each kind of edit, and must read the
  content KashPass reads (`KeePass2SaveTest`, `KeePass2XmlExportDiffTest`). Field values are
  compared as keyed hashes, so none appears in a report. Two differences are known. In a new entry
  in the templates group, KashPass fills in the default user name and KeePass 2 leaves it empty.
  KashPass sets the expiry time of a new entry or recycle bin to the time of the action, KeePass 2
  to the time it started; expiry is off in both.
- The tests make each edit with it too, as KeePass 2's edit dialogs do, and both files must export
  the same XML (`KeePass2DifferentialEditingTest`).
- Its File, Synchronize of a KashPass-edited copy with a desktop copy must give the same result as
  with its own edited copy (`KeePass2MergeTest`).
- Older releases in the test matrix open KashPass's saves too, except that releases before 2.47 refuse Argon2id and
  XML 2.0 key files, and releases before 2.48 open KDBX 4.1 files without their 4.1 data (group
  tags, the disabled quality check). KashPass opens what each release writes, or refuses it as
  KDBX 3.1 (`KeePass2VersionMatrixTest`).
- The tests above run KeePass 2 on Linux, where it derives keys with its managed code. On Windows
  it uses native code for Argon2 and AES-KDF, so before each release a script on a Windows PC has
  KeePass 2 open KashPass's save of each test vault, add an entry and save.
  `WindowsReturnCheckTest` then checks that KashPass opens each file with the new entry and the
  other entries unchanged.

These tests need the scripts that build and run KeePass 2, which aren't published, so a reader
can't rerun them. Before each release that changes the vault code, `-Pkashpass.keepass2` runs the
save, export, editing and merge tests, and `-Pkashpass.matrix` runs the older releases.
`-Pkashpass.windowsReturn` checks the files saved on Windows.

## Other tests

- The test toolkit has its own container code and reads KashPass's saves in the default test run
  (`GeneratedVaultRoundTripTest`, `KdbxToolkitTest`). It derives Argon2 keys with KashPass's
  `KdfEngine`.
- Jazzer fuzzes the decoder, the encoder, one-time code links and keys, and text attachments. Its
  starting inputs, and each input that once failed, are replayed as tests (`DecoderFuzzTest`,
  `FuzzReplayTest`).
- Property tests generate random vaults and random edit sequences, save the result and read it
  back (`RoundTripProperties`, `EditSequenceProperties`). Others generate one-time code keys and
  links, attachments, file names and QR codes (`OtpProperties`, `AttachmentTextProperties`,
  `TextBlocksProperties`, `FileNameProperties`, `QrCodeReaderProperties`).
- `ArchitectureRulesTest` fails on `android.util.Log`, `println`, `java.net` or
  `openOutputStream(` in the app's code, and on a package that uses one it isn't allowed to.
- `SecretLeakageTest` unlocks a vault, searches, reveals and copies a password, generates and
  copies one in the editor and locks, then checks logcat and every file in the app's data
  directory for the secrets.

## Build and release

- Release APKs are reproducible. [Verify your download](../README.md#verify-your-download) shows
  how to check one.
- GitHub Actions on this repository runs the tests, then builds and signs each release APK.
- Runtime libraries: AndroidX (core, lifecycle, activity, Compose, Material 3, CameraX),
  kotlinx.coroutines, and ZXing, which reads QR codes. Gradle checks every dependency against the
  SHA-256 in `gradle/verification-metadata.xml`. No tool scans them for known vulnerabilities.
