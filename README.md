# ScorePointer

ScorePointer is a monolithic Spring Boot desktop application that uses JavaFX to:

- Load and preview a PDF music score in the main screen.
- Show only one PDF page at a time.
- Navigate PDF pages with the Left/Right arrow keys or the bottom page slider.
- Load an audio or video multimedia file.
- Show a small media player at the bottom center.
- Play, pause, and stop the multimedia.
- Highlight a single selected measure at a time.
- Select/create a highlighted measure by clicking the PDF page.
- Keep only one highlight visible at a time.
- Use a soft elliptical gradient highlight sized for one approximate measure area.
- Enable `Record` only after both PDF and multimedia are loaded.
- Start recording after a `3, 2, 1` countdown, automatically restart/play the multimedia, and highlight the first measure.
- Stop recording, choose the output file name and location immediately, and export only the PDF/media content area as an MP4 file with a progress bar and estimated time left.

## Important implementation note about measures

Automatic detection of music measures in arbitrary score PDFs is a computer-vision / OCR problem and is not reliable enough to assume in a general desktop app. This implementation gives a practical ready-to-use workflow:

1. Click directly on a measure area on the PDF to create/select a measure marker.
2. The selected measure is highlighted immediately.
3. Click another measure to replace the previous highlight.
4. Only one highlight is visible at a time.

If playback starts and no measure has been clicked yet, ScorePointer creates a first default marker near the top-left of page 1 so the specification behavior still starts with a highlighted first measure.

## PDF page navigation

ScorePointer displays a single PDF page at a time. Use the Right arrow key to go to the next page, the Left arrow key to go to the previous page, or drag the page slider at the bottom of the PDF viewer.

## Requirements

- JDK 21+
- Maven 3.9+
- Windows, macOS, or Linux desktop with JavaFX media codec support

The project depends on:

- Spring Boot
- JavaFX / OpenJFX
- Apache PDFBox
- JavaCV / FFmpeg

## Run from source

```bash
mvn javafx:run
```

or:

```bash
mvn spring-boot:run
```

## Build an executable jar

```bash
mvn -DskipTests package
java -jar target/scorepointer-1.0.0.jar
```

## Windows quick run

```bat
run.bat
```

## Linux / macOS quick run

```bash
chmod +x run.sh
./run.sh
```

## Supported media formats

JavaFX Media handles common formats such as MP3, WAV, AAC/M4A, MP4/M4V/MOV depending on the codecs installed and supported by your operating system. JavaCV/FFmpeg is used for the recording/export pipeline.

## Recording behavior

The recorder captures only the lesson content area, including:

- PDF preview
- current highlight
- media mini-player

It intentionally does not capture the application controls such as the top toolbar, Record/Stop button, page indicator/slider, Load PDF, or Load multimedia buttons.

Audio is taken from the loaded multimedia file and encoded into the MP4 recording. For best sync, the app restarts the multimedia from `00:00` right after the countdown and starts recording at the same moment.

When you press **Stop Recording**, ScorePointer immediately stops the capture session and starts final MP4 generation on a background thread. While that background process is already running, the app opens a Save As dialog so you can choose both the output folder and the MP4 file name. After you choose the destination file, a modal progress overlay appears with real-time generation progress and an estimated time remaining. The default generated file name is timestamped, for example `scorepointer-recording-20260623-181500.mp4`.

## Project structure

```text
src/main/java/com/scorepointer
  ScorePointerApplication.java      Spring Boot entry point
  ScorePointerFxApplication.java    JavaFX/Spring bridge
  ScorePointerUi.java               Desktop UI and interaction logic
  PdfService.java                   PDF rendering with PDFBox
  RecordingService.java             MP4 recording/export with JavaCV/FFmpeg
  RecordingProgress.java            Background export progress model
  MeasureMarker.java                Measure marker model
  PdfPageView.java                  Internal PDF page view holder
src/main/resources
  application.properties
  styles.css
```

## Notes for production hardening

For a commercial-grade version, the next steps would be:

- Persist measure markers per score.
- Add drag/resize for measure boxes for score-specific fine tuning.
- Add timeline synchronization between measures and timestamps.
- Replace click-to-mark with optical measure recognition if needed.
- Package native installers with `jpackage`.

## Measure selection

This build uses the previous fixed-size click highlight behavior.

When you click on the score, ScorePointer creates one fixed-size highlight rectangle around the click position. It does not use `MeasureDetector`, barline detection, or dynamic measure bounds.

## Remote media / YouTube URL support

The **Load multimedia / URL** button now lets you choose either a local file or an Internet URL.

Supported modes:

- Local audio/video file: played with JavaFX `MediaPlayer` and muxed into the exported recording as before.
- Direct Internet media URL: played with JavaFX `MediaPlayer` when the URL points directly to a supported audio/video stream/file.
- YouTube URL: prepared with bundled `yt-dlp` as a temporary progressive MP4, then played with JavaFX `MediaPlayer`.

YouTube audio note: this version no longer relies on the JavaFX `WebView` iframe as the main YouTube player, because that can show black video or muted playback on some systems. ScorePointer now downloads a temporary playable MP4 with audio using `yt-dlp` and plays that local temporary file. This also lets the recorder mux YouTube audio into the exported recording.

Fallback note: if `yt-dlp` cannot prepare the temporary MP4, ScorePointer still attempts the previous direct stream / WebView fallback, but audio may be unavailable in that fallback mode.

## Bundled yt-dlp

The Maven build now bundles `yt-dlp` automatically using `exec-maven-plugin`.

When you run:

```bash
mvn clean package -DskipTests
```

Maven executes `com.scorepointer.YtDlpBundler` during `process-classes`, downloads the OS-specific yt-dlp executable from the official GitHub release assets, and places it under:

```text
target/classes/native/yt-dlp.exe   # Windows
target/classes/native/yt-dlp       # macOS/Linux
```

Because that directory is inside `target/classes`, Spring Boot includes it in the final jar. At runtime, ScorePointer extracts the bundled executable to the system temp folder and uses it to prepare temporary playable YouTube MP4 files with audio.

If you intentionally want to skip this download during build, use:

```bash
mvn clean package -DskipTests -Dscorepointer.ytdlp.skip=true
```

When skipped, ScorePointer falls back to an existing `yt-dlp` executable available on the system PATH.


## Highlight style

Click a measure area on the PDF to place a soft elliptical gradient highlight. The center is brighter and the edges fade out, so it points to the approximate measure without covering too much notation. Only one highlight is visible at a time.
