# Automatic recording on the Alientek C2 Pro

Automatic idle detection starts enabled on new installs. Existing choices are preserved. Choose **Settings → Recording activity** on either platform. Valid changes save automatically. **Short sessions** sets a 2-second confirmation and a 15-second idle timeout while preserving the threshold and buffers. Turn detection off to record continuously from the first sample, including zero watts. On Mac, keep local storage enabled for continuous recording. Android background recording controls whether capture continues after leaving the app.

| Setting | Default | Behavior |
| --- | --- | --- |
| Activity threshold | 0.10 W | The magnitude of V × A must exceed the threshold. Equality is idle. |
| Start confirmation | 3 s | A continuous run above the threshold qualifies. Set zero for immediate confirmation. |
| Idle timeout | 120 s | Starts with the first low reading. A high reading at expiry continues the recording. |
| Before activity | 5 s | Includes available readings up to five seconds before the first qualifying reading. |
| After activity | 5 s | Commits through five seconds after the last high reading, unless the timeout wins. |
| Discard idle-only recordings | On | Disable to keep expired waiting samples as a separate standby file. |

Custom durations accept seconds or m:ss. A decimal comma or point works for thresholds. The maximum threshold in the editor is a software bound, not a safe operating limit. Only use the meter within the manufacturer's ratings.

## Controls and ownership

- **Save and Reset** closes the committed file and clears the graph and totals after confirmation. Pending idle time and unconfirmed activity can be omitted. The connection stays open. The next sample starts a fresh session under the selected policy. Stop manual recording first.
- **Latest** releases an inspection. Inspection and graph range changes leave capture running.
- **Advanced recording controls** under Recording activity provide manual recording, pause and export. Starting manual capture ends the previous session. Manual recording begins with the next sample and runs through idle periods. After stopping, use **Resume session recording** to rearm. Pause removes deliberate pause time and breaks the integration interval.
- **Disconnect** ends the automatic run. The preference stays enabled for the next connection. Unexpected same-device reconnect keeps the gate in memory and breaks the interval. Only live measurement responses advance timing. Scans, RSSI, USB imports and playback cannot trigger it.
- If saving fails, free space and use the retry control before quitting. Pending data is volatile. Retry finishes retained rows and starts a fresh session. Readings arriving during an unresolved storage failure are not added to that recording.

## Measurements and storage

While waiting for activity, the monitor displays incoming measurements. When a start is confirmed, the live graph, elapsed time, charge and energy rebase to the first retained pre-roll sample. They continue through a short pause in charging. The automatic readout reports the committed recording. It can pause after the after-activity buffer. If power returns before timeout, deferred samples are included once in their original order. On timeout the file ends at the last committed reading. After a successful save, the current sample becomes the first reading of a new waiting session. The graph starts over with zero Wh and mAh. This automatic boundary never pauses monitoring. A failed save leaves the previous display in place.

For example, at one sample per second, feed 10 W from 0 through 10 seconds and 0.09 W through 131 seconds. At 130 seconds, the live total is 0.032154 Wh and the saved total is 0.029279 Wh. At 131 seconds, the saved file has 16 readings and the monitor has one reading at 0 Wh.

C2 Link retains its single-channel voltage and current decoder. There is no new reverse-flow decoding or device counter command. The existing host integrators sum signed trapezoids for current and power. For elapsed seconds d, the contributions are (A0 + A1) × d / 7.2 mAh and (W0 + W1) × d / 7200 Wh. The first retained reading rebases both integrals and time to zero. Interruptions and gaps longer than 1.5 seconds contribute neither quantity and restart evidence. There is no estimated gap energy. CSV capacity is in Ah. Original USB totals are independent.

The recorder uses the existing serialized Objective-C/C callback on Mac and the Java foreground service handler on Android. SwiftUI and Compose observe those owners. The pending queue is capped at 40,000 readings. Committed rows stream to one ATK-C CSV per recording. On timeout or stop the writer syncs the file.

## Interrupted automatic recordings

A private checkpoint identifies the meter and file and tracks its byte count, checksum, unrounded totals and time. History protects open and pending recordings. Opening Recordings requests a checkpoint. An explicit stop closes the file. The original CSV remains readable independently of the checkpoint.

- On Mac, connect to the same verified meter after an interruption. The app checks the saved identity and file before appending.
- On Android, continuation requires the OS to restart the foreground service on the same boot with the same verified meter. A normal relaunch starts a new capture. The OS can decline to restart the service.
- Downtime contributes no Wh or mAh. An unconfirmed start, the deferred idle tail and the countdown are memory-only. Recovery resumes from committed data. A checksum, length or identity mismatch leaves the old file alone. Manual CSV files retain their previous lifecycle and may split after a process restart.
- Automatic sessions use a temporary copy for full live-session export. Confirmation and timeout replace that copy with the new live session. Export before the boundary if you need standby readings. Completed automatic CSVs remain in Recordings.

## Hardware checks for the preview

1. Scan, cancel and rescan. Choose the intended meter and verify RSSI. Confirm unrelated devices fail model verification.
2. Start at idle. Apply a load for 10 seconds, remove it briefly, then resume. Verify one file. Wait beyond the timeout and repeat. Verify two files.
3. Pause, resume, interrupt Bluetooth, reconnect, reset and verify that the next sample starts a fresh session without Resume. Check exported timestamps and compare Wh and mAh with the viewer.
4. Repeat with the Pixel screen locked and after Mac sleep. Check recovery after storage exhaustion and after an OS service restart. Compare with a known load overnight.
5. Import each USB slot and verify that the originals and manual recording workflow remain intact.
