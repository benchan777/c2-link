# Recording sync for C2 Link

## First connection

1. Back up both libraries. Create a dedicated, empty File Station folder such as `/home/C2 Link`. Use a DSM account with File Station and read, write and delete access to that folder. Both clients must see the same directory. DSM resolves `/home` separately for each account.
2. In Mac Settings or the Android drawer open **Recording sync**. Enter the DSM IPv4 address, HTTPS port (usually 5001), existing folder and DSM account. Use the same folder on each device. Allow local network access when connecting to a LAN address.
3. Leave SHA-256 blank for system HTTPS trust. If your NAS uses a private certificate, inspect the certificate first. Compare the complete leaf fingerprint with an independent trusted copy before entering it. Do not approve a mismatch. Use a trusted LAN or VPN. No Internet-facing port forwarding is necessary.
4. Enter the password and, if required, a fresh six-digit authenticator code. Choose **Test and save account**. This checks a temporary upload, read-back and removal. It does not copy the recording library.
5. Use **Sync now** from one device, then the other. Check a short recording on each. A first sync can send all eligible recordings, including previously imported files. Enable **Automatic sync** separately on each device if desired. Sign in again if DSM rejects the stored credentials. To change endpoints or replace a pin, turn off sync and set up the new destination.

## Checking progress

Open connection details for the last sync time and up to five recent results from this app session. A completed sync can leave files unverified when they changed during the check. Wait for active sessions to finish, then choose **Sync now** to verify eligible recordings. Files over 16 MiB stay on the device.

## Automatic sync

Recording works offline. Each device saves completed files locally and checks the NAS independently. When automatic sync is enabled, a completed save, import, merge, title edit or deletion normally schedules a check about three seconds later. Repeated edits share a deadline measured from the latest change. A regular check or **Sync now** can run sooner. The pending count covers known local work. It cannot include changes waiting to be discovered on another device.

| App state | Target interval |
| --- | --- |
| Recordings list visible | 5 seconds |
| Other visible page | 30 seconds |
| Mac window hidden or minimized, app awake | 60 seconds |
| Android in background with background recording enabled and meter service running the radio | 60 seconds |
| Other Android background states or either app closed | No scheduled checks |

These are checks, not delivery guarantees. Android can use mobile data. A transfer in progress, sleep or network failure can delay results. Temporary failures back off from 5 seconds to 5 minutes. Returning to the app or restoring connectivity can bring a check forward. If DSM rejects the saved login, sign in again in **Recording sync** and re-enable automatic sync.

A connected client with no pending work checks a small revision marker. An unchanged marker skips the folder listing and leaves the last full-sync time unchanged. Use **Sync now** to force a full check, including when automatic sync is disabled or an older client changed files without updating the marker. Turning off the automatic switch keeps the account configured and queues changes for manual sync.

## Behavior
- Active and recovery-protected recordings stay local. End a session before looking for it on another client. The transfer limit is 16 MiB per encoded object including its header. Large CSVs can still be exported locally. Use seven-column C2 Link CSVs with numeric samples. Keep original files available until the sync succeeds.
- Renaming, including clearing a custom name, travels independently of samples. Concurrent edits use the latest logical timestamp and then a hash tie-break. Favorites, notes, Bluetooth pairings, alert settings and credentials stay on each device.
- **Removal propagates to the other synced libraries.** Android removes its library CSV. Mac removes the entry from Recordings and preserves the local CSV on disk. Neither touches either C2 Pro slot. Turning off sync removes the saved account from use and retains local history and reconciliation state. A deletion already sent to the NAS can reach other clients later.
- **Clean up NAS metadata** first synchronizes recordings, then verifies and consolidates deletion records and removes superseded title versions. A deleted ID remains deleted after cleanup. Do not manually edit the managed files or share this folder with Cuktech. A missing remote file alone is not a deletion.
- Anyone who can write the folder can change recordings and propagate deletions. Restrict access and maintain separate backups. HTTPS protects transfers. Recordings on the NAS are readable by anyone with folder access. Hashes detect corruption and do not authenticate a writer.
- Credentials and any trusted-device token use Mac Keychain or AES-GCM with Android Keystore. The OTP is used for the current sign-in. A device without DSM trusted-device support may require a fresh code. Use the sign-in controls to refresh access.

## Reimporting a deleted recording

Update all synced devices to 2.32 or later. To bring back a deleted recording, use **USB Import** on one device and choose the original KM003C file or C2 Pro slot again. Sync will share the restored copy. This also works if the deletion is still queued or has been consolidated by **Clean up NAS metadata**. A device that was offline still drops its stale copy. If an earlier version already removed your reimport, import it again after updating.

## Interchange

### POWER-Z KM003C

Version 2.18 includes KM003C imports from 2.17 and later in the same optional sync as C2 Pro recordings. Update both clients. With automatic sync enabled these recordings are eligible on the next pass. A synced deletion removes the library entry on other devices. It leaves meter memory intact. Favorites and notes stay local.

An original KM003C object uses `c2link-v1-<uuid>-<sha256>.km` at the root. The archive contains ASCII `C2KM1`, LF, the 48-byte catalog entry including the meter filename and totals, then the original 16-byte signed samples. The UUID is the first 16 bytes of SHA-256 of the entire archive. Two imports with identical metadata and samples have the same ID regardless of device or import time. Clients verify the checksum, ID and sample count and reconstruct both graph views and exports locally. The displayed import time can differ between devices.

### C2 Pro

An original C2 Pro root object uses `c2link-v1-<uuid>-<sha256>.bin`. Its content is a UTF-8 header line `C2LINK1 capture <file-modification-time-ms>` or `C2LINK1 usb 0`, LF, then the original CSV. This preserves Wh, Ah, elapsed milliseconds and sample precision without reintegration. USB has no trusted wall clock, so the receiving device may show the import date. Separate meter display totals are local metadata.

Captured files have persistent random IDs. For onboard imports, SHA-256 covers `C2USB1` and each line of integer nanovolts, nanoamps and elapsed milliseconds separated by commas, with LF after each line. The first 16 digest bytes form the UUID. This ignores slot, file name and import time. Two different USB runs with exactly the same measured sequence and timing cannot be distinguished. Keep a separate CSV if that distinction matters. An ordinary live recording with the same readings has a different identity.

### Restored USB recordings

Only a fresh meter import can advance past a deleted ID. On reconciliation, both clients start with the original capture UUID and skip consecutive IDs covered by local deletion intent, verified deletion markers or verified indexes. They use the first surviving ID, so separate restores of the same capture with the same deletion history converge. The original deletion history remains in place.

For generation 1 through 65535, concatenate the four-digit lowercase hexadecimal generation and the first 28 hex digits of SHA-256 of UTF-8 `C2Restore1 <lowercase-capture-uuid> <decimal-generation>` with no trailing newline. Format those 32 digits as a UUID. Restored files use the same payload with extension `.rkm` for KM003C or `.rusb` for C2 Pro. Older clients skip these recordings. Readers verify the ID against the payload and generation.

### Metadata

The `C2 Link Metadata` directory holds immutable titles, deletion markers and deletion indexes plus a replaceable revision hint. New objects are read back before acknowledgement. A fresh connection performs a full comparison and repairs a missing hint. Published recording conflicts stop the operation and preserve both versions. Local download files are staged before becoming visible.

## Validation

The Swift test and Android SyncTest share the same expected synthetic USB ID and payload checksum. They exercise separate in-memory destinations and simulated interruption. Android also uses mocked DSM exchanges, a loopback TLS server and Robolectric. The engines and File Station transport were adapted from the supplied Cuktech Mac 0.26.38 and Android 0.33.6 handoff.

Before relying on sync, use a disposable DSM folder and an independent backup. Confirm both directions, an offline rename, deletion of a test item and interrupted transfers on physical devices. Test Mac **Reconnect** with the previous meter present, absent and alongside a second meter. Confirm Cancel leaves the connection idle and that an unexpected interruption still follows the configured retry policy.

### Automatic sync checks on devices

Use two separate test libraries and one disposable File Station folder. Repeat with the sending and receiving devices reversed. Check the folder from a separate DSM session. Never delete the meter originals as part of this test.

1. Save the account with automatic checks off. Import a test capture and edit its name. Confirm no transfer until **Sync now**. Repeat with a cleared title and then a library deletion. Check that meter storage is unchanged.
2. Enable automatic sync. Record a short run, let it finish and verify the other app can open it. Repeat with a KM003C import. Check the sample count, gaps, units and counters, then import the same capture on the other device. Expect one matching recording.
3. Leave both libraries unchanged. Compare DSM requests with the list visible, another page open and the Mac minimized. Check the last full-sync time stays fixed during unchanged probes. On Android, repeat with and without background recording and an active meter service. Resume and confirm that queued remote work arrives.
4. Disconnect networking, make two edits and reconnect. Confirm the newer title survives. Revoke only the test device's trust in DSM, force a fresh connection and check for one sign-in alert when notifications are allowed. Confirm the alert opens settings and that the pending change transfers after sign-in.
5. Delay a marker response, turn off sync and configure a different empty test folder. Verify that the old response cannot change the new destination's status or apply deletions. During a large transfer, browse the library and inspect a graph. Verify that conflicting actions stay unavailable and live recording continues.
