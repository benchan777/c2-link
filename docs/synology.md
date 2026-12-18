# Recording sync for C2 Link 2.18

## First connection

1. Back up both libraries. Create a dedicated, empty File Station folder such as `/home/C2 Link`. Use a DSM account with File Station and read, write and delete access to that folder. Both clients must see the same directory. DSM resolves `/home` separately for each account.
2. In Mac Settings or the Android drawer open **Recording sync**. Enter the DSM IPv4 address, HTTPS port (usually 5001), existing folder and DSM account. Use the same folder on each device. Allow local network access when connecting to a LAN address.
3. Leave SHA-256 blank for system HTTPS trust. If your NAS uses a private certificate, inspect the certificate first. Compare the complete leaf fingerprint with an independent trusted copy before entering it. Do not approve a mismatch. Use a trusted LAN or VPN. No Internet-facing port forwarding is necessary.
4. Enter the password and, if required, a fresh six-digit authenticator code. Choose **Test and save account**. This checks a temporary upload, read-back and removal. It does not copy the recording library.
5. Use **Sync now** from one device, then the other. Check a short recording on each. A first sync can send all eligible recordings, including previously imported files. Enable **Automatic sync** separately on each device if desired. Sign in again if DSM rejects the stored credentials. To change endpoints or replace a pin, turn off sync and set up the new destination.

## Checking progress

Open connection details for the last sync time and up to five recent results from this app session. A completed sync can leave files unverified when they changed during the check. Wait for active sessions to finish, then choose **Sync now** to verify eligible recordings. Files over 16 MiB stay on the device.

## Behavior

- Automatic checks run roughly every 45 seconds while active and every two minutes when eligible in the background. Keep the Mac app running. Android needs a visible app or running meter service for recurring checks. Neither platform depends on a NAS connection to record. An interrupted operation retries on a later sync.
- Active and recovery-protected recordings stay local. End a session before looking for it on another client. The transfer limit is 16 MiB per encoded object including its header. Large CSVs can still be exported locally. Use seven-column C2 Link CSVs with numeric samples. Keep original files available until the sync succeeds.
- Renaming, including clearing a custom name, travels independently of samples. Concurrent edits use the latest logical timestamp and then a hash tie-break. Favorites, notes, Bluetooth pairings, alert settings and credentials stay on each device.
- **Removal propagates to the other synced libraries.** Android removes its library CSV. Mac removes the entry from Recordings and preserves the local CSV on disk. Neither touches either C2 Pro slot. Turning off sync removes the saved account from use and retains local history and reconciliation state. A deletion already sent to the NAS can reach other clients later.
- **Clean up NAS metadata** first synchronizes recordings, then verifies and consolidates deletion records and removes superseded title versions. A deleted ID remains deleted after cleanup. Do not manually edit the managed files or share this folder with Cuktech. A missing remote file alone is not a deletion.
- Anyone who can write the folder can change recordings and propagate deletions. Restrict access and maintain separate backups. HTTPS protects transfers. Recordings on the NAS are readable by anyone with folder access. Hashes detect corruption and do not authenticate a writer.
- Credentials and any trusted-device token use Mac Keychain or AES-GCM with Android Keystore. The OTP is used for the current sign-in. A device without DSM trusted-device support may require a fresh code. Use the sign-in controls to refresh access.

## Interchange

### POWER-Z KM003C

Version 2.18 includes KM003C imports from 2.17 and later in the same optional sync as C2 Pro recordings. Update both clients. With automatic sync enabled these recordings are eligible on the next pass. A synced deletion removes the library entry on other devices. It leaves meter memory intact. Favorites and notes stay local.

Each KM003C object uses `c2link-v1-<uuid>-<sha256>.km` at the root. The archive contains ASCII `C2KM1`, LF, the 48-byte catalog entry including the meter filename and totals, then the original 16-byte signed samples. The UUID is the first 16 bytes of SHA-256 of the entire archive. Two imports with identical metadata and samples have the same ID regardless of device or import time. Clients verify the checksum, ID and sample count and reconstruct both graph views and exports locally. The displayed import time can differ between devices.

### C2 Pro

Each C2 Pro root object uses `c2link-v1-<uuid>-<sha256>.bin`. Its content is a UTF-8 header line `C2LINK1 capture <file-modification-time-ms>` or `C2LINK1 usb 0`, LF, then the original CSV. This preserves Wh, Ah, elapsed milliseconds and sample precision without reintegration. USB has no trusted wall clock, so the receiving device may show the import date. Separate meter display totals are local metadata.

Captured files have persistent random IDs. For onboard imports, SHA-256 covers `C2USB1` and each line of integer nanovolts, nanoamps and elapsed milliseconds separated by commas, with LF after each line. The first 16 digest bytes form the UUID. This ignores slot, file name and import time. Two different USB runs with exactly the same measured sequence and timing cannot be distinguished. Keep a separate CSV if that distinction matters. An ordinary live recording with the same readings has a different identity.

The `C2 Link Metadata` directory holds immutable titles, deletion markers and deletion indexes plus a replaceable revision hint. New objects are read back before acknowledgement. The clients perform full comparisons, so a lost hint is harmless. Published recording conflicts stop the operation and preserve both versions. Local download files are staged before becoming visible.

## Validation

The Swift test and Android SyncTest share the same expected synthetic USB ID and payload checksum. They exercise separate in-memory destinations and simulated interruption. Android also uses mocked DSM exchanges, a loopback TLS server and Robolectric. The engines and File Station transport were adapted from the supplied Cuktech Mac 0.26.38 and Android 0.33.6 handoff.

Before relying on sync, use a disposable DSM folder and an independent backup. Confirm both directions, an offline rename, deletion of a test item and interrupted transfers on physical devices. Test Mac **Reconnect** with the previous meter present, absent and alongside a second meter. Confirm Cancel leaves the connection idle and that an unexpected interruption still follows the configured retry policy.
