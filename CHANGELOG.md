## [1.3.0]

- Added: keep up to three vaults and switch between them
- Added: swipe a vault to remove it and its backups. The vault file stays
- Added: open and copy text attachments
- Added: on Android 14 and later, KashPass hides its screens from automation apps not declared as
  accessibility tools
- Changed: Copies to keep applies to each vault
- Fixed: in split screen, KashPass locks one minute after you switch to the other app
- Fixed: a typed vault password is cleared when KashPass locks
- Fixed: KashPass says when the fingerprint prompt didn't open or a copy wasn't saved
- Fixed: one-time codes show in the right order in right-to-left languages
- Fixed: KashPass reads more QR code images

## [1.2.0]

- Added: one-time codes (TOTP), set up from a QR code, an image or a typed key
- Added: the camera permission, asked for only when you scan a QR code
- Added: passwords made from words, more generator options, Copy and Undo
- Added: a menu in the title with your groups, One-time codes and Expired
- Added: tags, new groups and moving entries between groups
- Added: an entry's previous passwords
- Changed: search and Add are at the bottom, and the editor has larger Cancel and Save buttons
- Changed: a new entry needs a title and starts with an empty password
- Changed: your search, group and open entry stay after a save or reload
- Fixed: a failed reload keeps your edits

## [1.1.0]

- Added: the unlock screen shows the unlock progress as a percent
- Changed: the privacy policy says when the clipboard clear can run late

## [1.0.0]

First release.

- Opens KDBX 4.0 and 4.1 vaults
- Password, key file and fingerprint unlock
- Search, view and copy entries; copied values clear after 30 seconds
- Add, edit and delete entries
- Saves to the same file and checks the file before and after each save
- Encrypted backups on the phone
- No internet permission

<!-- Newest release on top. Each "## [version]" heading matches the public VERSION_NAME exactly;
the release workflow takes its section as the GitHub release notes. -->
