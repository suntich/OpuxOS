# Standalone OpalCast window diagnostics

A Mac window drag scales the existing picture locally. The receiver sends one
settled canvas size after the drag ends, not each AppKit layout pass. The host
resizes the same VirtualDisplay and swaps its encoder surface when necessary;
a codec, frame-rate or bit-rate change alone does not resize Android. A size
or density change can still make Android recreate an Activity that does not
handle that configuration change. This is distinct from terminating the app
process or tearing down its OpalCast session.

**Follow receiving window** is the automatic DPI option. It keeps Android dp
roughly the same visual size as points in AppKit, CSS pixels in Web/Windows, or
logical dp in Android. Taking the ratio of actual encoded pixels to the visible
canvas means that sharper rendering, OS scaling and encoder resolution caps do
not themselves change the UI zoom. No physical monitor PPI or EDID is needed.
The browser uses ordinary CSS viewport metrics if its canvas is not ready and
a 1× capture scale if DPR is unavailable. If no logical size is known, an
automatic receiver can send zero to let the host choose. Older standalone hosts
may fall back to their existing density for requests outside their original
120–560 DPI range.

An explicit receiver DPI or compatibility preset opts out of automatic receiver
scaling; host per-app overrides retain priority. These settings affect virtual
displays only, not the physical phone's size in screen mirroring.

To diagnose a resize or reload, record the action in the Mac log and gather an
OpalDesk host report from the same reproduction. Do not infer a force-stop from
a new VIDEO_CONFIG or a changed layout. Compare these markers:

- Mac: `Standalone geometry`, `Standalone authenticated`, and
  `Standalone first sample` show the requested pixels/DPI and local connection
  timing. A received audio configuration does not establish video readiness.
- Host: `OPALDESK_STANDALONE_TASK_READY` identifies task and display at launch.
  `OPALDESK_STANDALONE_GEOMETRY` shows requested versus applied pixels/DPI on
  the same display; the debounced `standalone_resize` task sample shows Android's
  configuration if the platform reports it. A matching task ID does not prove
  that its Activity or process was never recreated.
- `OPALDESK_REMOTE_VIDEO_FIRST_FRAME` and `OPALDESK_ENCODER_FIRST_FRAME_TIMEOUT`
  identify the encoder phase; `OPALDESK_STANDALONE_HANDOFF_TIMEOUT` means the
  old host display did not finish cleanup in the bounded handoff interval.

On an authorized phone, reproduce one slow drag with pauses, one aspect preset
change, and one explicit reload. Confirm tap coordinates after each settled
resize. Compare Auto with an explicit DPI and fixed compatibility resolution
without changing other apps' or the phone's settings. For a suspected process
restart, look for Android process/task lifecycle evidence rather than relying
on Mac frames or the task configuration sample alone.
