# Privacy Policy

*Effective December 25, 2026*

## Overview

This Privacy Policy describes how onekash labs ("we," "us," or "our") handles information in
connection with the KashPass mobile application ("the App"). KashPass opens the KeePass vault
files you choose, on your device. Nothing is sent to us.

This policy applies to every version of KashPass, however you install it.

## Data Collection

We do not collect any personal data. KashPass has no internet access: it does not request
Android's network permission and contains no networking code. It sends no telemetry, analytics,
crash reports or usage statistics to onekash labs or anyone else. It contains no analytics,
advertising or tracking code or SDKs.

There are no user accounts or servers, and we can't see your data.

## Your Vault

Your vault stays where you keep it, for example in a cloud storage app or on your phone. KashPass
opens it through the Android file picker and saves your changes back to the same file. The storage
app that holds the file syncs it under its own terms. KashPass doesn't use the network to reach it.

Your vault is decrypted only in memory, while it is unlocked. Locking, turning the screen off, or
leaving the app for longer than the lock timeout drops the decrypted vault and its key.

## Data Stored on Device

KashPass stores only the following, in its private storage on your device:

- For each of up to three vaults: the locations and names of the vault file and key file you chose,
  whether the vault file is read-only, when you last opened it, whether you unlock it with a key
  file, which notices you have seen or dismissed, and the security settings and the time of the
  newest change last seen in it, so KashPass can notice a weakened or older file. The lock
  screen shows the names of the vaults and of the current vault's key file and, for vaults with the
  same name, when each was last opened.
- Encrypted copies of each vault, kept when you open it and before and after each save, so a bad
  save can be undone or a damaged file read. They are the vault file's own encrypted bytes; you
  choose how many to keep.
- If you turn on fingerprint or face unlock: your master password in hashed form, encrypted with a
  key held by Android's Keystore that only your biometric can unlock, separately for each vault. It
  is deleted when you turn biometric unlock off or remove the vault, when Android locks the
  fingerprint out after failed tries, and when it no longer opens a vault that has no key file. Adding a new fingerprint or
  face makes Android disable every such key at once, and KashPass deletes each one the next time the
  lock screen shows its vault.
- App settings, such as how many backup copies to keep and the password generator options, a
  record that a save is in progress, and the time at which to clear the clipboard.

Decrypted entries, passwords, key-file contents and your master password are never written to
disk or to logs.

## Clipboard

When you copy a value, KashPass marks it as sensitive, so Android hides it from clipboard previews,
and clears it 30 seconds later. If you leave KashPass before then, Android can run the clear late,
and the clear removes whatever is on the clipboard, including text you copied in another app.

## Permissions

KashPass declares three permissions:

- Biometric, for optional fingerprint or face unlock.
- Hide overlay windows, to stop other apps drawing over KashPass's screens.
- Camera, asked for only when you tap Scan QR code to set up a one-time code. Camera frames are
  read in memory to find the QR code and are never saved or sent. An image you choose instead is
  read through Android's Photo Picker, which needs no permission, and is not kept.

None is used to collect, transmit or share personal data.

## Security

- KashPass's screens cannot be captured in screenshots, screen recordings or the recent-apps
  preview.
- On Android 14 and later, KashPass hides its screens from accessibility services not declared as
  accessibility tools. Any accessibility service can read and change the text field you are typing
  in, including the vault password.
- Nothing KashPass stores is included in Android backup or device-to-device transfer.
- The source code is public:
  [github.com/OneKashLabs/KashPass](https://github.com/OneKashLabs/KashPass).

## Retention & Deletion

Everything is stored on your device. To remove KashPass's data:

- Turn off biometric unlock in Settings.
- Remove a vault: swipe it in the list on the lock screen or in Settings. This deletes its backups, its
  biometric unlock key and everything else KashPass stored about it, never the vault file. The list
  shows once you have two vaults, and the current one can't be removed.
- Version 1.2 and earlier kept one vault at a time. The backups of a vault you replaced there are
  still on the phone, and that vault isn't in the list. To delete them, open the vault file again,
  switch to another vault, then remove it. If the file is gone, clear the app's data.
- Clear the app's data in Android's system settings.
- Uninstall the App.

Uninstalling KashPass does not delete your vault files. We hold no data.

## Children's Privacy

KashPass is not directed at children under the age of 13. We do not collect personal data from
any user, including children.

## Changes to This Policy

We may update this policy to reflect changes in the App or applicable regulations. Material
changes will be noted in the App's release notes.

## Contact

Questions about this policy:

- Email: [privacy@onekash.org](mailto:privacy@onekash.org)
- GitHub: [KashPass issues](https://github.com/OneKashLabs/KashPass/issues)
