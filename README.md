# ScorePointer

ScorePointer is a monolithic Spring Boot desktop application that uses JavaFX to:

- Load and preview a PDF music score in the main screen.
- Load an audio or video multimedia file.
- Show a small media player at the bottom center.
- Play, pause, and stop the multimedia.
- Highlight a single selected measure at a time.
- Select/create a highlighted measure by clicking the PDF page.
- Keep only one highlight visible at a time.
- Use a compact click-based highlight box sized for one measure area.
- Enable `Record` only after both PDF and multimedia are loaded.
- Start recording after a `3, 2, 1` countdown, automatically restart/play the multimedia, and highlight the first measure.
- Stop recording and export the result as an MP4 file.

## Important implementation note about measures

Automatic detection of music measures in arbitrary score PDFs is a computer-vision / OCR problem and is not reliable enough to assume in a general desktop app. This implementation gives a practical ready-to-use workflow:

1. Click directly on a measure area on the PDF to create/select a measure marker.
2. The selected measure is highlighted immediately.
3. Click another measure to replace the previous highlight.
4. Only one highlight is visible at a time.

If playback starts and no measure has been clicked yet, ScorePointer creates a first default marker near the top-left of page 1 so the specification behavior still starts with a highlighted first measure.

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

The recorder captures the ScorePointer window content, including:

- PDF preview
- current highlight
- media mini-player
- UI overlays

Audio is taken from the loaded multimedia file and encoded into the MP4 recording. For best sync, the app restarts the multimedia from `00:00` right after the countdown and starts recording at the same moment.

## Project structure

```text
src/main/java/com/scorepointer
  ScorePointerApplication.java      Spring Boot entry point
  ScorePointerFxApplication.java    JavaFX/Spring bridge
  ScorePointerUi.java               Desktop UI and interaction logic
  PdfService.java                   PDF rendering with PDFBox
  RecordingService.java             MP4 recording/export with JavaCV/FFmpeg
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

## MeasureDetector version

This build adds `MeasureDetector`, a dynamic click-based detector for measure bounds.

When you click on the score, ScorePointer now tries to:

1. find the closest staff around the clicked Y position,
2. scan that staff for vertical barlines,
3. select the nearest barline on the left and the nearest barline on the right,
4. draw the highlight only between those two barlines.

If detection fails for a specific click or PDF, the app falls back to the previous fixed-size rectangle so the selection still works.
