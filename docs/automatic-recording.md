# Automatic recording on the Alientek C2 Pro

Automatic recording is off by default. Choose **Settings → Recording activity** on Mac or **Menu → Monitoring settings → Recording activity** on Android. On Android tap **Save settings**. To archive only detected activity, enable the setting before connecting or reset the session and resume after enabling it.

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

- **Record CSV** while waiting cancels the automatic candidate and disarms detection. The first new sample starts the manual file. Idle time does not stop a manual file. When an automatic file is active, use **Stop automatic** before starting a manual file.
- **Stop automatic** closes the committed file and disarms detection. The deferred tail is omitted. To rearm, turn automatic recording back on in Settings. Normal idle timeout rearms automatically.
- **Pause** holds the recording. Resume removes deliberate pause time and breaks the integration interval. **Reset** ends the current automatic recording, clears the session and leaves monitoring paused. Resume is required even when automatic recording is enabled. On Mac finish an open manual CSV before resetting.
- **Disconnect** ends the automatic run. The preference stays enabled for the next connection. Unexpected same-device reconnect keeps the gate in memory and breaks the interval. Only live measurement responses advance timing. Scans, RSSI, USB imports and playback cannot trigger it.
- If saving fails, free space and use the retry control before quitting. Pending data is volatile. Retry finishes retained rows and stops automatic capture. Readings arriving during an unresolved storage failure are not added to that recording.

## Measurements and storage

Session totals and the live graph continue through standby. The automatic readout reports the committed recording. It can pause after the after-activity buffer. If power returns before timeout, deferred samples are included once in their original order. On timeout the file ends at the last committed reading.

C2 Link retains its single-channel voltage and current decoder. There is no new reverse-flow decoding or device counter command. The existing host integrators sum signed trapezoids for current and power. For elapsed seconds d, the contributions are (A0 + A1) × d / 7.2 mAh and (W0 + W1) × d / 7200 Wh. The first retained reading rebases both integrals and time to zero. Interruptions and gaps longer than 1.5 seconds contribute neither quantity and restart evidence. There is no estimated gap energy. CSV capacity is in Ah. Original USB totals are independent.

The recorder uses the existing serialized Objective-C/C callback on Mac and the Java foreground service handler on Android. SwiftUI and Compose observe those owners. The pending queue is capped at 40,000 readings. Committed rows stream to one ATK-C CSV per recording. On timeout or stop the writer syncs the file. A service or process restart can split recordings. Committed files remain in history. Unconfirmed activity and deferred idle readings are memory-only. New automatic sessions use temporary storage for full-session export. Export it before resetting or quitting. Changing the setting mid-session preserves the current session's storage choice until reset.

## Hardware checks for the preview

1. Scan, cancel and rescan. Choose the intended meter and verify RSSI. Confirm unrelated devices fail model verification.
2. Start at idle. Apply a load for 10 seconds, remove it briefly, then resume. Verify one file. Wait beyond the timeout and repeat. Verify two files.
3. Pause, resume, interrupt Bluetooth, reconnect, reset and verify that the new session stays paused. Check exported timestamps and compare Wh and mAh with the viewer.
4. Repeat with the Pixel screen locked and after Mac sleep. Check recovery after storage exhaustion and after an OS service restart. Compare with a known load overnight.
5. Import each USB slot and verify that the originals and manual recording workflow remain intact.
