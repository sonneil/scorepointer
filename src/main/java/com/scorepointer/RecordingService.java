package com.scorepointer;

import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.WritableImage;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.FFmpegFrameRecorder;
import org.bytedeco.javacv.FFmpegLogCallback;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.Java2DFrameConverter;
import org.springframework.stereotype.Service;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.Buffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class RecordingService {
    private static final int FPS = 30;
    private static final int VIDEO_BITRATE = 5_000_000;
    private static final int AUDIO_BITRATE = 192_000;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "scorepointer-recorder");
        thread.setDaemon(true);
        return thread;
    });

    private final ExecutorService postProcessingExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "scorepointer-video-exporter");
        thread.setDaemon(true);
        return thread;
    });

    private final AtomicBoolean recording = new AtomicBoolean(false);
    private Future<?> worker;
    private File temporaryVideoOnlyOutput;
    private File temporaryOutput;
    private File sourceMediaFile;
    private volatile long holdLastFrameUntilNanos = 0L;

    public boolean isRecording() {
        return recording.get();
    }

    /**
     * Temporarily reuses the last stable captured frame instead of snapshotting the
     * JavaFX scene. This avoids one-frame flickers while the UI is repainting a
     * newly selected measure during an active recording.
     */
    public void holdLastFrameForMillis(long millis) {
        if (millis <= 0 || !recording.get()) {
            return;
        }
        holdLastFrameUntilNanos = Math.max(holdLastFrameUntilNanos, System.nanoTime() + millis * 1_000_000L);
    }

    public synchronized void start(Node captureNode, File mediaFile) throws IOException {
        Objects.requireNonNull(captureNode, "captureNode is required");
        if (recording.get()) {
            return;
        }

        FFmpegLogCallback.set();
        sourceMediaFile = mediaFile;
        temporaryVideoOnlyOutput = Files.createTempFile("scorepointer-video-only-", ".mp4").toFile();
        temporaryOutput = Files.createTempFile("scorepointer-recording-", ".mp4").toFile();
        holdLastFrameUntilNanos = 0L;

        recording.set(true);
        int width = makeEven(Math.max(2, (int) Math.ceil(captureNode.getBoundsInLocal().getWidth())));
        int height = makeEven(Math.max(2, (int) Math.ceil(captureNode.getBoundsInLocal().getHeight())));
        worker = executor.submit(() -> recordVideoOnlyLoop(captureNode, temporaryVideoOnlyOutput, width, height));
    }

    public CompletableFuture<File> stopToTemporaryFileAsync(Consumer<RecordingProgress> progressConsumer) {
        recording.set(false);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return stopToTemporaryFile(progressConsumer);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        }, postProcessingExecutor);
    }

    public synchronized File stopToTemporaryFile() throws Exception {
        return stopToTemporaryFile(null);
    }

    private synchronized File stopToTemporaryFile(Consumer<RecordingProgress> progressConsumer) throws Exception {
        recording.set(false);
        report(progressConsumer, RecordingProgress.indeterminate("Finalizing captured frames..."));
        if (worker != null) {
            worker.get();
        }
        if (temporaryVideoOnlyOutput == null || !temporaryVideoOnlyOutput.exists() || temporaryVideoOnlyOutput.length() == 0) {
            throw new IllegalStateException("No recording file was produced.");
        }
        report(progressConsumer, RecordingProgress.of("Generating MP4 video...", 0.0));
        muxVideoWithMediaAudio(temporaryVideoOnlyOutput, sourceMediaFile, temporaryOutput, progressConsumer);
        if (temporaryOutput == null || !temporaryOutput.exists() || temporaryOutput.length() == 0) {
            throw new IllegalStateException("No final recording file was produced.");
        }
        report(progressConsumer, RecordingProgress.of("Video generation complete.", 1.0));
        return temporaryOutput;
    }

    public synchronized File copyRecordingTo(File source, File destination) throws IOException {
        Files.copy(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return destination;
    }

    /**
     * Records only the JavaFX scene during the live session.
     *
     * Local media files are muxed as audio after Stop Recording is pressed. Remote URLs
     * such as YouTube are recorded as screen video only because JavaFX/WebView does not
     * expose decoded remote audio as an FFmpeg-readable file.
     */
    private void recordVideoOnlyLoop(Node captureNode, File output, int width, int height) {
        Java2DFrameConverter converter = new Java2DFrameConverter();
        long frameNumber = 0;
        long frameIntervalNanos = 1_000_000_000L / FPS;
        long startedAt = System.nanoTime();

        try (FFmpegFrameRecorder recorder = new FFmpegFrameRecorder(output, width, height, 0)) {
            recorder.setFormat("mp4");
            recorder.setFrameRate(FPS);
            recorder.setVideoCodec(avcodec.AV_CODEC_ID_H264);
            recorder.setVideoBitrate(VIDEO_BITRATE);
            recorder.setPixelFormat(avutil.AV_PIX_FMT_YUV420P);
            recorder.setVideoOption("preset", "ultrafast");
            recorder.setVideoOption("tune", "zerolatency");
            recorder.start();

            BufferedImage lastStableImage = null;
            while (recording.get()) {
                BufferedImage image;
                long nowNanos = System.nanoTime();
                if (lastStableImage != null && nowNanos < holdLastFrameUntilNanos) {
                    image = lastStableImage;
                } else {
                    image = snapshot(captureNode, width, height);
                    lastStableImage = image;
                }
                Frame frame = converter.convert(image);
                recorder.setTimestamp(frameNumber * 1_000_000L / FPS);
                recorder.record(frame);
                frameNumber++;

                long nextFrameAt = startedAt + frameNumber * frameIntervalNanos;
                long sleepNanos = nextFrameAt - System.nanoTime();
                if (sleepNanos > 0) {
                    Thread.sleep(Math.max(1, sleepNanos / 1_000_000L));
                }
            }
            recorder.stop();
        } catch (Exception ex) {
            throw new RuntimeException("Recording failed", ex);
        } finally {
            recording.set(false);
        }
    }

    private void muxVideoWithMediaAudio(File videoOnlyFile, File mediaFile, File outputFile, Consumer<RecordingProgress> progressConsumer) throws Exception {
        if (mediaFile == null || !mediaFile.exists()) {
            report(progressConsumer, RecordingProgress.indeterminate("Saving video without external audio..."));
            Files.copy(videoOnlyFile.toPath(), outputFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            report(progressConsumer, RecordingProgress.of("Video generation complete.", 1.0));
            return;
        }

        try (FFmpegFrameGrabber videoGrabber = new FFmpegFrameGrabber(videoOnlyFile);
             FFmpegFrameGrabber audioGrabber = new FFmpegFrameGrabber(mediaFile)) {

            videoGrabber.start();
            audioGrabber.start();

            int width = makeEven(Math.max(2, videoGrabber.getImageWidth()));
            int height = makeEven(Math.max(2, videoGrabber.getImageHeight()));
            int audioChannels = Math.max(0, audioGrabber.getAudioChannels());
            int sampleRate = audioGrabber.getSampleRate() > 0 ? audioGrabber.getSampleRate() : 44_100;
            long videoDurationMicros = Math.max(0, videoGrabber.getLengthInTime());

            try (FFmpegFrameRecorder recorder = new FFmpegFrameRecorder(outputFile, width, height, audioChannels)) {
                recorder.setFormat("mp4");
                recorder.setFrameRate(FPS);
                recorder.setVideoCodec(avcodec.AV_CODEC_ID_H264);
                recorder.setVideoBitrate(VIDEO_BITRATE);
                recorder.setPixelFormat(avutil.AV_PIX_FMT_YUV420P);
                recorder.setVideoOption("preset", "ultrafast");
                recorder.setVideoOption("tune", "zerolatency");
                if (audioChannels > 0) {
                    recorder.setAudioCodec(avcodec.AV_CODEC_ID_AAC);
                    recorder.setSampleRate(sampleRate);
                    recorder.setAudioChannels(audioChannels);
                    recorder.setAudioBitrate(AUDIO_BITRATE);
                }
                recorder.start();

                Frame nextVideoFrame = videoGrabber.grabImage();
                Frame nextAudioFrame = audioChannels > 0 ? audioGrabber.grabSamples() : null;
                long videoStartTimestamp = normalizedStartTimestamp(nextVideoFrame);
                long audioStartTimestamp = normalizedStartTimestamp(nextAudioFrame);
                long lastTimestamp = -1;

                long lastProgressReportNanos = 0L;
                while (nextVideoFrame != null || nextAudioFrame != null) {
                    long videoTimestamp = nextVideoFrame == null
                            ? Long.MAX_VALUE
                            : Math.max(0, nextVideoFrame.timestamp - videoStartTimestamp);
                    long audioTimestamp = nextAudioFrame == null
                            ? Long.MAX_VALUE
                            : Math.max(0, nextAudioFrame.timestamp - audioStartTimestamp);

                    if (nextVideoFrame != null && videoTimestamp <= audioTimestamp) {
                        lastTimestamp = recordAtTimestamp(recorder, nextVideoFrame, videoTimestamp, lastTimestamp);
                        nextVideoFrame = videoGrabber.grabImage();
                    } else {
                        if (audioTimestamp <= videoDurationMicros && nextAudioFrame.samples != null) {
                            long safeTimestamp = Math.max(audioTimestamp, lastTimestamp + 1);
                            recorder.setTimestamp(safeTimestamp);
                            recorder.recordSamples(
                                    nextAudioFrame.sampleRate > 0 ? nextAudioFrame.sampleRate : sampleRate,
                                    nextAudioFrame.audioChannels > 0 ? nextAudioFrame.audioChannels : audioChannels,
                                    nextAudioFrame.samples
                            );
                            lastTimestamp = safeTimestamp;
                        }
                        nextAudioFrame = audioGrabber.grabSamples();
                    }

                    long now = System.nanoTime();
                    if (videoDurationMicros > 0 && now - lastProgressReportNanos > 150_000_000L) {
                        double progress = Math.min(0.99, Math.max(0.0, lastTimestamp / (double) videoDurationMicros));
                        report(progressConsumer, RecordingProgress.of("Generating MP4 video...", progress));
                        lastProgressReportNanos = now;
                    }
                }
                recorder.stop();
            } finally {
                audioGrabber.stop();
                videoGrabber.stop();
            }
        } catch (Exception ex) {
            // The UI video is still useful even if a specific media file has unusual/corrupt audio.
            // Fall back to exporting the screen recording instead of losing the whole recording.
            report(progressConsumer, RecordingProgress.indeterminate("Audio muxing failed; saving video-only fallback..."));
            Files.copy(videoOnlyFile.toPath(), outputFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            report(progressConsumer, RecordingProgress.of("Video generation complete.", 1.0));
        }
    }

    private void report(Consumer<RecordingProgress> progressConsumer, RecordingProgress progress) {
        if (progressConsumer != null) {
            progressConsumer.accept(progress);
        }
    }

    private long recordAtTimestamp(FFmpegFrameRecorder recorder, Frame frame, long timestamp, long lastTimestamp) throws FFmpegFrameRecorder.Exception {
        long safeTimestamp = Math.max(timestamp, lastTimestamp + 1);
        recorder.setTimestamp(safeTimestamp);
        recorder.record(frame);
        return safeTimestamp;
    }

    private long normalizedStartTimestamp(Frame frame) {
        if (frame == null || frame.timestamp < 0) {
            return 0;
        }
        return frame.timestamp;
    }

    private BufferedImage snapshot(Node node, int width, int height) throws Exception {
        CompletableFuture<WritableImage> future = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                SnapshotParameters parameters = new SnapshotParameters();
                parameters.setFill(javafx.scene.paint.Color.WHITE);
                future.complete(node.snapshot(parameters, new WritableImage(width, height)));
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });

        BufferedImage source = SwingFXUtils.fromFXImage(future.get(), null);

        // JavaFX snapshots may be ARGB / premultiplied-alpha images. Passing those
        // directly to FFmpeg can produce red/blue tinted MP4 files on Windows.
        // Normalize every captured frame to a plain opaque 3-byte BGR image before
        // JavaCV converts it into an FFmpeg frame.
        BufferedImage normalized = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D graphics = normalized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setColor(java.awt.Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return normalized;
    }

    private int makeEven(int value) {
        int safe = Math.max(2, value);
        return safe % 2 == 0 ? safe : safe + 1;
    }
}
