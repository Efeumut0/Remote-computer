# Preview recorder checks

The component API is `PreviewVideoRecorder(outputFile: File, onFinished: (File?, Throwable?) -> Unit)`.
The first `submitBitmap(bitmap, captureTimeNs = System.nanoTime())` initializes AVC asynchronously.
Every submitted bitmap becomes the recorder's exclusive property, even when dropped or stopped.
Capture only on the UI thread; upload/color conversion, encoding, muxing and finalization use the
recorder worker. `stop()` immediately rejects new frames and completes asynchronously. Wait for
the single main-thread completion callback before copying the successful file to SAF. A failed
callback has a null file and a nonnull error; the caller owns cleanup of any partial temp file.
`isRecording` is true while accepting input, including before the first snapshot.

Resolution follows the first submitted bitmap, padded to the codec alignment. It is not capped
or downscaled to make an unsupported codec resolution work. Later frames fit that canvas without
stretching. Input is capped at 10 fps; stale/excess frames are recycled. One frame may be pending
while another is processed. Timing follows actual monotonic capture times; EOS specifies the last
frame's duration through stop, with a minimum of one nominal frame period.

## Host checks

Run `./recorder-tests/run-tests.ps1` from the Android module. This exercises native size alignment,
aspect fitting, frame pacing, ownership, replacement, concurrent producer/consumer behavior, stop
wakeup/draining and timestamps using the real pure Kotlin helper, without Android stubs.

## Phone checks (parent coordinates installation and execution)

The custom instrumentation runner uses only Android framework APIs. No Gradle, dependency, main
manifest, Activity or layout change is needed. It lives entirely in `app/src/androidTest`.
The test manifest removes the unused default androidx runner and declares the framework runner.

When ready, build `:app:assembleDebug :app:assembleDebugAndroidTest`, install the app and test APK
in the normal coordinated flow, then run:

```powershell
adb -s MZLN8TBUFYJ79PQW shell am instrument -w -r com.uzaktanbildirim.mobile.test/com.uzaktanbildirim.mobile.PreviewRecorderInstrumentation
```

Run explicitly by component; the Gradle `testInstrumentationRunner` default remains unchanged.
Expect `preview_recorder_result=PASS` and `OK (odd size + 1440p, real device codec)` in the result.
A failure includes the full stack trace and `preview_recorder_result=FAIL`.

The runner feeds synthetic ARGB snapshots at 321x181 and 2560x1440 for roughly two and three
seconds respectively, including a final 450ms stall. It stops twice, checks post-stop recycling,
waits for finalization, then opens the actual MP4 with MediaExtractor and decodes a frame with
MediaMetadataRetriever. It checks dimensions were not reduced, aligned sizes, AVC-only track,
strictly increasing sample timestamps, duration, red/blue/green marker orientation and colors,
exactly one main-thread callback, and the empty-session error. It uses and deletes only unique
temporary cache files. Unsupported 1440p encoding fails explicitly with the codec error rather
than passing by downscaling. Starting instrumentation can interrupt the app: coordinate it before
running during a live session.

The recorder's production completion check validates the finalized MP4's track/sample metadata;
the device runner additionally performs a real frame decode. Host compilation cannot prove that
a physical device's codec can encode the requested resolution.

The EGL surface and empty final EOS sample follow the official Android contracts:
[MediaCodec](https://developer.android.com/reference/android/media/MediaCodec#createInputSurface())
and [MediaMuxer](https://developer.android.com/reference/android/media/MediaMuxer#writeSampleData(int,%20java.nio.ByteBuffer,%20android.media.MediaCodec.BufferInfo)).
