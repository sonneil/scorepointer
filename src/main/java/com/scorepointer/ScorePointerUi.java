package com.scorepointer;

import javafx.animation.KeyFrame;
import javafx.beans.binding.Bindings;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Component
public class ScorePointerUi {
    private final PdfService pdfService;
    private final RecordingService recordingService;
    private final MeasureDetector measureDetector;

    private Stage stage;
    private BorderPane layout;
    private StackPane screen;
    private ScrollPane pdfScroll;
    private VBox pagesBox;
    private HBox topBar;
    private HBox bottomBar;
    private Button loadPdfButton;
    private Button loadMediaButton;
    private Button recordButton;
    private Label statusLabel;
    private Label countdownLabel;
    private StackPane mediaPanel;
    private MediaPlayer mediaPlayer;
    private MediaView mediaView;
    private Timeline countdownTimeline;
    private boolean recordingSessionActive = false;

    private static final double MEASURE_WIDTH_RATIO = 0.115;
    private static final double MEASURE_HEIGHT_RATIO = 0.040;
    private static final double MEASURE_MIN_WIDTH = 70;
    private static final double MEASURE_MAX_WIDTH = 170;
    private static final double MEASURE_MIN_HEIGHT = 26;
    private static final double MEASURE_MAX_HEIGHT = 58;

    private File currentPdfFile;
    private File currentMediaFile;
    private final List<PdfPageView> pageViews = new ArrayList<>();
    private final List<MeasureMarker> markers = new ArrayList<>();
    private int selectedMeasureIndex = -1;

    public ScorePointerUi(PdfService pdfService, RecordingService recordingService, MeasureDetector measureDetector) {
        this.pdfService = pdfService;
        this.recordingService = recordingService;
        this.measureDetector = measureDetector;
    }

    public void start(Stage primaryStage) {
        this.stage = primaryStage;
        buildUi();
        Scene scene = new Scene(screen, 1280, 800);
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
        stage.setTitle("ScorePointer");
        stage.setScene(scene);
        stage.setMaximized(true);
        stage.show();
        updateControls();
    }

    private void buildUi() {
        screen = new StackPane();
        layout = new BorderPane();
        screen.getChildren().add(layout);

        topBar = new HBox(10);
        topBar.getStyleClass().add("top-bar");
        topBar.setAlignment(Pos.CENTER_LEFT);
        recordButton = new Button("Record");
        recordButton.getStyleClass().add("record-button");
        recordButton.setOnAction(event -> onRecordOrStop());
        statusLabel = new Label("Load a PDF score and a multimedia file to start.");
        statusLabel.getStyleClass().add("status-label");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        topBar.getChildren().addAll(recordButton, spacer, statusLabel);
        layout.setTop(topBar);

        pagesBox = new VBox(22);
        pagesBox.setPadding(new Insets(22));
        pagesBox.setAlignment(Pos.TOP_CENTER);
        pdfScroll = new ScrollPane(pagesBox);
        pdfScroll.getStyleClass().add("pdf-scroll");
        pdfScroll.setFitToWidth(true);
        pdfScroll.setPannable(true);
        layout.setCenter(pdfScroll);

        loadPdfButton = new Button("Load PDF score");
        loadPdfButton.setOnAction(event -> loadPdf());
        loadMediaButton = new Button("Load multimedia");
        loadMediaButton.setOnAction(event -> loadMedia());
        bottomBar = new HBox(10, loadPdfButton, loadMediaButton);
        bottomBar.getStyleClass().add("bottom-bar");
        bottomBar.setAlignment(Pos.CENTER);
        layout.setBottom(bottomBar);

        countdownLabel = new Label();
        countdownLabel.getStyleClass().add("countdown");
        countdownLabel.setVisible(false);
        screen.getChildren().add(countdownLabel);
        StackPane.setAlignment(countdownLabel, Pos.CENTER);
    }

    private void loadPdf() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Load music score PDF");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF files", "*.pdf"));
        File file = chooser.showOpenDialog(stage);
        if (file == null) {
            return;
        }
        status("Rendering PDF...");
        new Thread(() -> {
            try {
                List<RenderedPdfPage> pages = pdfService.renderPdf(file, 145f);
                Platform.runLater(() -> showPdf(file, pages));
            } catch (Exception ex) {
                Platform.runLater(() -> showError("Could not load PDF", ex));
            }
        }, "pdf-renderer").start();
    }

    private void showPdf(File file, List<RenderedPdfPage> pages) {
        currentPdfFile = file;
        pagesBox.getChildren().clear();
        pageViews.clear();
        markers.clear();
        selectedMeasureIndex = -1;

        for (int i = 0; i < pages.size(); i++) {
            RenderedPdfPage renderedPage = pages.get(i);
            ImageView imageView = new ImageView(renderedPage.image());
            imageView.setPreserveRatio(true);
            imageView.setFitWidth(980);

            Rectangle highlight = new Rectangle();
            highlight.getStyleClass().add("measure-highlight");
            highlight.setManaged(false);
            highlight.setVisible(false);
            highlight.setMouseTransparent(true);

            Pane pagePane = new Pane(imageView, highlight);
            pagePane.getStyleClass().add("page-pane");
            int pageIndex = i;
            pagePane.setOnMouseClicked(event -> {
                double x = Math.max(0, Math.min(event.getX(), pagePane.getWidth() - 10));
                double y = Math.max(0, Math.min(event.getY(), pagePane.getHeight() - 10));
                selectMeasureFromClick(pageIndex, x, y, pagePane.getWidth(), pagePane.getHeight());
                event.consume();
            });
            imageView.fitWidthProperty().bind(Bindings.min(pdfScroll.widthProperty().subtract(70), 1100));
            pagePane.prefWidthProperty().bind(imageView.fitWidthProperty());
            pagePane.prefHeightProperty().bind(imageView.fitWidthProperty().multiply(renderedPage.image().getHeight() / renderedPage.image().getWidth()));
            pageViews.add(new PdfPageView(i, pagePane, imageView, highlight, renderedPage.bufferedImage()));
            pagesBox.getChildren().add(pagePane);
        }
        status("PDF loaded: " + file.getName() + ". Click a measure; ScorePointer will detect the nearest barlines.");
        updateControls();
    }

    private void loadMedia() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Load audio or video");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Audio / Video", "*.mp3", "*.wav", "*.aac", "*.m4a", "*.mp4", "*.m4v", "*.mov", "*.flv"),
                new FileChooser.ExtensionFilter("All files", "*.*")
        );
        File file = chooser.showOpenDialog(stage);
        if (file == null) {
            return;
        }
        try {
            if (mediaPlayer != null) {
                mediaPlayer.stop();
                mediaPlayer.dispose();
            }
            currentMediaFile = file;
            Media media = new Media(file.toURI().toString());
            mediaPlayer = new MediaPlayer(media);
            mediaPlayer.setOnPlaying(() -> {
                ensureFirstMeasureExists();
                highlightMeasure(0);
            });
            createMediaPanel(file);
            status("Multimedia loaded: " + file.getName());
            updateControls();
        } catch (Exception ex) {
            showError("Could not load multimedia", ex);
        }
    }

    private void createMediaPanel(File file) {
        if (mediaPanel != null) {
            screen.getChildren().remove(mediaPanel);
        }

        VBox container = new VBox(8);
        container.setAlignment(Pos.CENTER);
        container.getStyleClass().add("media-panel");
        container.setMaxWidth(460);
        container.setMaxHeight(310);

        Label title = new Label(file.getName());
        title.getStyleClass().add("media-title");

        mediaView = new MediaView(mediaPlayer);
        mediaView.setPreserveRatio(true);
        mediaView.setFitWidth(420);
        mediaView.setFitHeight(210);

        Label audioFallback = new Label("Audio / Video player");
        audioFallback.getStyleClass().add("status-label");
        StackPane preview = new StackPane(audioFallback, mediaView);
        preview.setMinSize(420, 120);
        preview.setPrefSize(420, 210);
        preview.setStyle("-fx-background-color: rgba(0,0,0,0.75); -fx-background-radius: 8;");

        Button play = new Button("Play");
        play.setOnAction(event -> mediaPlayer.play());
        Button pause = new Button("Pause");
        pause.setOnAction(event -> mediaPlayer.pause());
        Button stop = new Button("Stop");
        stop.setOnAction(event -> mediaPlayer.stop());
        HBox controls = new HBox(8, play, pause, stop);
        controls.setAlignment(Pos.CENTER);

        container.getChildren().addAll(title, preview, controls);
        mediaPanel = new StackPane(container);
        mediaPanel.setPickOnBounds(false);
        mediaPanel.setPrefSize(480, 330);
        mediaPanel.setMaxSize(480, 330);
        screen.getChildren().add(mediaPanel);
        StackPane.setAlignment(mediaPanel, Pos.BOTTOM_CENTER);
        StackPane.setMargin(mediaPanel, new Insets(0, 0, 82, 0));
    }

    private void selectMeasureFromClick(int pageIndex, double x, double y, double pageWidth, double pageHeight) {
        PdfPageView pageView = pageViews.get(pageIndex);
        MeasureBounds bounds = measureDetector
                .detect(pageView.sourceImage, x, y, pageWidth, pageHeight)
                .orElseGet(() -> fallbackMeasureBounds(x, y, pageWidth, pageHeight));

        MeasureMarker marker = new MeasureMarker(
                pageIndex,
                clamp(bounds.x(), 0, Math.max(0, pageWidth - bounds.width())),
                clamp(bounds.y(), 0, Math.max(0, pageHeight - bounds.height())),
                clamp(bounds.width(), 8, pageWidth),
                clamp(bounds.height(), 8, pageHeight)
        );
        markers.add(marker);
        markers.sort(Comparator.comparingInt(MeasureMarker::pageIndex)
                .thenComparingDouble(MeasureMarker::y)
                .thenComparingDouble(MeasureMarker::x));
        highlightMeasure(markers.indexOf(marker));
        status("Measure " + (selectedMeasureIndex + 1) + " selected. Total marked measures: " + markers.size());
    }

    private MeasureBounds fallbackMeasureBounds(double x, double y, double pageWidth, double pageHeight) {
        double measureWidth = clamp(pageWidth * MEASURE_WIDTH_RATIO, MEASURE_MIN_WIDTH, MEASURE_MAX_WIDTH);
        double measureHeight = clamp(pageHeight * MEASURE_HEIGHT_RATIO, MEASURE_MIN_HEIGHT, MEASURE_MAX_HEIGHT);
        return new MeasureBounds(
                clamp(x - measureWidth / 2, 0, Math.max(0, pageWidth - measureWidth)),
                clamp(y - measureHeight / 2, 0, Math.max(0, pageHeight - measureHeight)),
                measureWidth,
                measureHeight
        );
    }

    private void ensureFirstMeasureExists() {
        if (!markers.isEmpty() || pageViews.isEmpty()) {
            return;
        }
        PdfPageView page = pageViews.getFirst();
        double w = clamp(page.pane.getWidth() * MEASURE_WIDTH_RATIO, MEASURE_MIN_WIDTH, MEASURE_MAX_WIDTH);
        double h = clamp(page.pane.getHeight() * MEASURE_HEIGHT_RATIO, MEASURE_MIN_HEIGHT, MEASURE_MAX_HEIGHT);
        markers.add(new MeasureMarker(0, 35, 45, w, h));
    }

    private void highlightMeasure(int index) {
        if (index < 0 || index >= markers.size()) {
            return;
        }
        selectedMeasureIndex = index;
        for (PdfPageView view : pageViews) {
            view.highlight.setVisible(false);
        }
        MeasureMarker marker = markers.get(index);
        PdfPageView page = pageViews.get(marker.pageIndex());
        page.highlight.setX(marker.x());
        page.highlight.setY(marker.y());
        page.highlight.setWidth(marker.width());
        page.highlight.setHeight(marker.height());
        page.highlight.setVisible(true);
        page.pane.requestFocus();
    }

    private void onRecordOrStop() {
        if (recordingSessionActive) {
            stopRecording();
        } else {
            startRecordingWithCountdown();
        }
    }

    private void startRecordingWithCountdown() {
        if (currentPdfFile == null || currentMediaFile == null || mediaPlayer == null) {
            return;
        }
        recordButton.setDisable(true);
        countdownLabel.setVisible(true);
        countdownLabel.setText("3");
        if (countdownTimeline != null) {
            countdownTimeline.stop();
        }
        countdownTimeline = new Timeline(
                new KeyFrame(Duration.ZERO, event -> countdownLabel.setText("3")),
                new KeyFrame(Duration.seconds(1), event -> countdownLabel.setText("2")),
                new KeyFrame(Duration.seconds(2), event -> countdownLabel.setText("1")),
                new KeyFrame(Duration.seconds(3), event -> {
                    countdownLabel.setVisible(false);
                    beginRecordingNow();
                })
        );
        countdownTimeline.setCycleCount(1);
        countdownTimeline.playFromStart();
    }

    private void beginRecordingNow() {
        try {
            ensureFirstMeasureExists();
            highlightMeasure(0);
            mediaPlayer.stop();
            mediaPlayer.seek(Duration.ZERO);

            recordingSessionActive = true;
            recordButton.setText("Stop Recording");
            recordButton.getStyleClass().remove("record-button");
            if (!recordButton.getStyleClass().contains("stop-button")) {
                recordButton.getStyleClass().add("stop-button");
            }
            recordButton.setDisable(false);

            recordingService.start(screen, currentMediaFile);
            mediaPlayer.play();
            status("Recording... click the score to change the highlighted measure.");
        } catch (Exception ex) {
            recordingSessionActive = false;
            recordButton.setText("Record");
            recordButton.getStyleClass().remove("stop-button");
            if (!recordButton.getStyleClass().contains("record-button")) {
                recordButton.getStyleClass().add("record-button");
            }
            recordButton.setDisable(false);
            showError("Could not start recording", ex);
        }
    }

    private void stopRecording() {
        mediaPlayer.pause();
        recordingSessionActive = false;
        try {
            File temporaryRecording = recordingService.stopToTemporaryFile();
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Save recording as");
            chooser.setInitialFileName("scorepointer-recording.mp4");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("MP4 video", "*.mp4"));
            File destination = chooser.showSaveDialog(stage);
            if (destination != null) {
                recordingService.copyRecordingTo(temporaryRecording, destination);
                status("Recording saved: " + destination.getAbsolutePath());
            } else {
                status("Recording stopped. Save cancelled; temporary file was not exported.");
            }
        } catch (Exception ex) {
            showError("Could not save recording", ex);
        } finally {
            recordButton.setText("Record");
            recordButton.getStyleClass().remove("stop-button");
            if (!recordButton.getStyleClass().contains("record-button")) {
                recordButton.getStyleClass().add("record-button");
            }
            updateControls();
        }
    }

    private void updateControls() {
        if (recordingSessionActive) {
            recordButton.setDisable(false);
            return;
        }
        boolean readyToRecord = currentPdfFile != null && currentMediaFile != null && !recordingService.isRecording();
        recordButton.setDisable(!readyToRecord);
        if (currentPdfFile == null) {
            loadPdfButton.setText("Load PDF score");
        } else {
            loadPdfButton.setText("Load new PDF");
        }
    }

    private void status(String message) {
        statusLabel.setText(message);
    }

    private void showError(String title, Throwable throwable) {
        throwable.printStackTrace();
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("ScorePointer");
        alert.setHeaderText(title);
        alert.setContentText(throwable.getMessage());
        alert.initOwner(stage);
        alert.showAndWait();
        status(title + ": " + throwable.getMessage());
        updateControls();
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
