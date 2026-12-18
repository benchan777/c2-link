# C2 Link for Android 2.10

## Monitoring

Background recording is on by default. The switch controls whether monitoring continues when you leave the app. Turning it on does not start a connection or enable automatic recording. With it off, leaving the app saves and disconnects. The app keeps monitoring through configuration changes and temporary file pickers.

The drawer’s Stop recording ends the Bluetooth stream. Stop CSV in the monitor finishes a manual file while keeping the meter connected. Session export and reset are under the menu beside the sample rate. Reset continues to leave the session paused. Battery settings are under Device.

Automatic recording remains opt-in. Configure the power threshold, confirmation, idle timeout and buffers on the Recording activity page. Manual pauses are omitted from elapsed sample time. Bluetooth interruptions and gaps over 1.5 seconds contribute neither Wh nor mAh.

## Recordings

Tap a title to expand a card or tap the sparkline to inspect the saved graph directly. Narrow layouts retain Open graph inside the expanded card. Long-press a completed recording for selection. Rename edits the title inline, and saving a blank name restores the default. The source icon identifies how a file arrived. A green cloud check requires a matching synchronized revision for the current destination.

Bulk deletion has a six-second undo interval. Files stay on disk until that interval expires. Leaving the list during the interval cancels the pending action. Meter storage is unaffected. Merging retains the original files. The existing sync and CSV formats carry samples and counters. Local merge boundary sidecars are not transferred.

## Graph inspection

Tap a metric to toggle it. Hold to isolate or restore. Drag to inspect, pinch to zoom and slide two fingers to pan. Drag the lower timeline to select a time range. Raw and Smooth share the same sample values, accumulated totals and percentage. The menu contains axis settings, expanded view, peak navigation and image export. On compact screens the smoothing option is in Chart settings. Ref marks a sample for comparisons.
