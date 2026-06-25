package com.scorepointer;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.Node;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.scene.shape.Ellipse;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Component
public class ScorePointerUi {
    private final PdfService pdfService;
    private final RecordingService recordingService;

    private Stage stage;
    private BorderPane layout;
    private StackPane screen;
    private ScrollPane pdfScroll;
    private VBox pagesBox;
    private StackPane recordingCaptureLayer;
    private BorderPane pdfViewer;
    private HBox pageNavigationBar;
    private Slider pageSlider;
    private Label pageIndicatorLabel;
    private HBox topBar;
    private HBox bottomBar;
    private Button loadPdfButton;
    private Button loadMediaButton;
    private Button recordButton;
    private Label statusLabel;
    private Label countdownLabel;
    private StackPane exportProgressOverlay;
    private ProgressBar exportProgressBar;
    private Label exportProgressLabel;
    private Label exportEtaLabel;
    private long exportProgressStartedAtNanos;
    private StackPane mediaPanel;
    private MediaPlayer mediaPlayer;
    private MediaView mediaView;
    private WebView mediaWebView;
    private Timeline countdownTimeline;
    private boolean recordingSessionActive = false;

    private static final double MEASURE_WIDTH_RATIO = 0.130;
    private static final double MEASURE_HEIGHT_RATIO = 0.050;
    private static final double MEASURE_MIN_WIDTH = 70;
    private static final double MEASURE_MAX_WIDTH = 170;
    private static final double MEASURE_MIN_HEIGHT = 26;
    private static final double MEASURE_MAX_HEIGHT = 58;

    private File currentPdfFile;
    private File currentMediaFile;
    private String currentMediaDisplayName;
    private String currentRemoteMediaUrl;
    private boolean currentMediaIsYouTube = false;
    private final List<PdfPageView> pageViews = new ArrayList<>();
    private final List<MeasureMarker> markers = new ArrayList<>();
    private int selectedMeasureIndex = -1;
    private int currentPageIndex = 0;
    private boolean updatingPageSlider = false;

    public ScorePointerUi(PdfService pdfService, RecordingService recordingService) {
        this.pdfService = pdfService;
        this.recordingService = recordingService;
    }

    public void start(Stage primaryStage) {
        this.stage = primaryStage;
        buildUi();
        Scene scene = new Scene(screen, 1280, 800);
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::handlePageNavigationKey);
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
        statusLabel = new Label("Load a PDF score and a multimedia file or URL to start.");
        statusLabel.getStyleClass().add("status-label");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        topBar.getChildren().addAll(recordButton, spacer, statusLabel);
        layout.setTop(topBar);

        pagesBox = new VBox(22);
        pagesBox.setPadding(new Insets(22));
        pagesBox.setAlignment(Pos.CENTER);
        pdfScroll = new ScrollPane(pagesBox);
        pdfScroll.getStyleClass().add("pdf-scroll");
        pdfScroll.setFitToWidth(true);
        pdfScroll.setPannable(true);

        pageIndicatorLabel = new Label("No PDF loaded");
        pageIndicatorLabel.getStyleClass().add("page-indicator");
        pageSlider = new Slider(1, 1, 1);
        pageSlider.getStyleClass().add("page-slider");
        pageSlider.setDisable(true);
        pageSlider.setShowTickMarks(true);
        pageSlider.setShowTickLabels(false);
        pageSlider.setMajorTickUnit(1);
        pageSlider.setBlockIncrement(1);
        pageSlider.valueProperty().addListener((observable, oldValue, newValue) -> {
            if (updatingPageSlider || pageViews.isEmpty()) {
                return;
            }
            int targetPage = (int) Math.round(newValue.doubleValue()) - 1;
            showPage(targetPage);
        });
        HBox.setHgrow(pageSlider, Priority.ALWAYS);
        pageNavigationBar = new HBox(12, pageIndicatorLabel, pageSlider);
        pageNavigationBar.getStyleClass().add("page-navigation-bar");
        pageNavigationBar.setAlignment(Pos.CENTER);
        pageNavigationBar.setVisible(false);
        pageNavigationBar.setManaged(false);

        recordingCaptureLayer = new StackPane(pdfScroll);
        recordingCaptureLayer.getStyleClass().add("recording-capture-layer");

        pdfViewer = new BorderPane();
        pdfViewer.setCenter(recordingCaptureLayer);
        pdfViewer.setBottom(pageNavigationBar);
        layout.setCenter(pdfViewer);

        loadPdfButton = new Button("Load PDF score");
        loadPdfButton.setOnAction(event -> loadPdf());
        loadMediaButton = new Button("Load multimedia / URL");
        loadMediaButton.setOnAction(event -> chooseMediaSource());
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
                List<Image> pages = pdfService.renderPdf(file, 145f);
                Platform.runLater(() -> showPdf(file, pages));
            } catch (Exception ex) {
                Platform.runLater(() -> showError("Could not load PDF", ex));
            }
        }, "pdf-renderer").start();
    }

    private void showPdf(File file, List<Image> pages) {
        currentPdfFile = file;
        pagesBox.getChildren().clear();
        pageViews.clear();
        markers.clear();
        selectedMeasureIndex = -1;

        for (int i = 0; i < pages.size(); i++) {
            Image pageImage = pages.get(i);
            ImageView imageView = new ImageView(pageImage);
            imageView.setPreserveRatio(true);
            imageView.setFitWidth(980);

            Ellipse highlight = new Ellipse();
            highlight.getStyleClass().add("measure-highlight");
            highlight.setManaged(false);
            highlight.setVisible(false);
            highlight.setMouseTransparent(true);

            Pane pagePane = new Pane(imageView, highlight);
            pagePane.getStyleClass().add("page-pane");
            pagePane.setFocusTraversable(false);
            int pageIndex = i;
            pagePane.setOnMouseClicked(event -> {
                double x = Math.max(0, Math.min(event.getX(), pagePane.getWidth() - 10));
                double y = Math.max(0, Math.min(event.getY(), pagePane.getHeight() - 10));
                // During active recording, JavaFX can produce a transient repaint frame
                // exactly when the highlight moves. Hold the previous stable recording
                // frame briefly so that the exported video does not flicker on clicks.
                recordingService.holdLastFrameForMillis(90);
                selectMeasureFromClick(pageIndex, x, y, pagePane.getWidth(), pagePane.getHeight());
                event.consume();
            });
            imageView.fitWidthProperty().bind(Bindings.min(pdfScroll.widthProperty().subtract(70), 1100));
            pagePane.prefWidthProperty().bind(imageView.fitWidthProperty());
            pagePane.prefHeightProperty().bind(imageView.fitWidthProperty().multiply(pageImage.getHeight() / pageImage.getWidth()));
            pageViews.add(new PdfPageView(i, pagePane, imageView, highlight));
        }
        currentPageIndex = 0;
        configurePageSlider();
        showPage(0);
        status("PDF loaded: " + file.getName() + ". Click a measure to highlight it. Use Left/Right arrows or the slider to change pages.");
        updateControls();
    }


    private void configurePageSlider() {
        updatingPageSlider = true;
        try {
            int totalPages = Math.max(1, pageViews.size());
            pageSlider.setMin(1);
            pageSlider.setMax(totalPages);
            pageSlider.setValue(pageViews.isEmpty() ? 1 : currentPageIndex + 1);
            pageSlider.setDisable(pageViews.size() <= 1);
            pageNavigationBar.setVisible(!pageViews.isEmpty());
            pageNavigationBar.setManaged(!pageViews.isEmpty());
            updatePageIndicator();
        } finally {
            updatingPageSlider = false;
        }
    }

    private void showPage(int pageIndex) {
        if (pageViews.isEmpty()) {
            pagesBox.getChildren().clear();
            updatePageIndicator();
            return;
        }

        int targetIndex = Math.max(0, Math.min(pageIndex, pageViews.size() - 1));
        currentPageIndex = targetIndex;

        PdfPageView currentPage = pageViews.get(targetIndex);
        if (pagesBox.getChildren().isEmpty() || pagesBox.getChildren().get(0) != currentPage.pane) {
            pagesBox.getChildren().setAll(currentPage.pane);
        }
        pdfScroll.setVvalue(0);
        syncSliderToCurrentPage();
        updatePageIndicator();
        refreshCurrentPageHighlight();
    }

    private void syncSliderToCurrentPage() {
        if (pageSlider == null) {
            return;
        }
        updatingPageSlider = true;
        try {
            pageSlider.setValue(currentPageIndex + 1);
        } finally {
            updatingPageSlider = false;
        }
    }

    private void updatePageIndicator() {
        if (pageIndicatorLabel == null) {
            return;
        }
        if (pageViews.isEmpty()) {
            pageIndicatorLabel.setText("No PDF loaded");
        } else {
            pageIndicatorLabel.setText("Page " + (currentPageIndex + 1) + " / " + pageViews.size());
        }
    }

    private void goToNextPage() {
        if (currentPageIndex < pageViews.size() - 1) {
            showPage(currentPageIndex + 1);
        }
    }

    private void goToPreviousPage() {
        if (currentPageIndex > 0) {
            showPage(currentPageIndex - 1);
        }
    }

    private void handlePageNavigationKey(KeyEvent event) {
        if (pageViews.isEmpty()) {
            return;
        }
        Node focusOwner = stage.getScene() == null ? null : stage.getScene().getFocusOwner();
        if (focusOwner instanceof TextInputControl) {
            return;
        }
        if (event.getCode() == KeyCode.RIGHT) {
            goToNextPage();
            event.consume();
        } else if (event.getCode() == KeyCode.LEFT) {
            goToPreviousPage();
            event.consume();
        }
    }

    private void chooseMediaSource() {
        ButtonType localFile = new ButtonType("Local file");
        ButtonType url = new ButtonType("Internet URL / YouTube");
        ButtonType cancel = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert dialog = new Alert(Alert.AlertType.CONFIRMATION);
        dialog.setTitle("Load multimedia");
        dialog.setHeaderText("Choose multimedia source");
        dialog.setContentText("Load a local audio/video file or stream from an Internet URL.");
        dialog.getButtonTypes().setAll(localFile, url, cancel);
        dialog.initOwner(stage);
        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() == cancel) {
            return;
        }
        if (result.get() == localFile) {
            loadLocalMedia();
        } else {
            loadRemoteMediaUrl();
        }
    }

    private void loadLocalMedia() {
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
            disposeCurrentMedia();
            currentMediaFile = file;
            currentRemoteMediaUrl = null;
            currentMediaDisplayName = file.getName();
            currentMediaIsYouTube = false;
            Media media = new Media(file.toURI().toString());
            mediaPlayer = new MediaPlayer(media);
            mediaPlayer.setOnPlaying(this::selectFirstMeasureOnPlaybackStart);
            createJavaFxMediaPanel(file.getName());
            status("Multimedia loaded: " + file.getName());
            updateControls();
        } catch (Exception ex) {
            showError("Could not load multimedia", ex);
        }
    }

    private void loadRemoteMediaUrl() {
        TextInputDialog input = new TextInputDialog("https://www.youtube.com/watch?v=");
        input.setTitle("Load multimedia from URL");
        input.setHeaderText("Paste a YouTube URL or a direct audio/video URL");
        input.setContentText("URL:");
        input.initOwner(stage);
        Optional<String> result = input.showAndWait();
        if (result.isEmpty() || result.get().trim().isEmpty()) {
            return;
        }
        String url = result.get().trim();
        try {
            disposeCurrentMedia();
            currentMediaFile = null;
            currentRemoteMediaUrl = url;
            currentMediaDisplayName = url;
            Optional<String> youtubeId = extractYouTubeVideoId(url);
            if (youtubeId.isPresent()) {
                currentMediaIsYouTube = false;

                Optional<File> playableYouTubeFile = downloadYouTubePlayableFile(url);
                if (playableYouTubeFile.isPresent()) {
                    currentMediaFile = playableYouTubeFile.get();
                    Media media = new Media(currentMediaFile.toURI().toString());
                    mediaPlayer = new MediaPlayer(media);
                    mediaPlayer.setOnPlaying(this::selectFirstMeasureOnPlaybackStart);
                    mediaPlayer.setOnError(() -> showError("Could not play downloaded YouTube media", mediaPlayer.getError()));
                    createJavaFxMediaPanel(url);
                    status("YouTube media prepared with yt-dlp. Audio should play and will be included in exported recordings.");
                } else {
                    Optional<String> resolvedStreamUrl = resolveYouTubeStreamUrl(url);
                    if (resolvedStreamUrl.isPresent()) {
                        Media media = new Media(resolvedStreamUrl.get());
                        mediaPlayer = new MediaPlayer(media);
                        mediaPlayer.setOnPlaying(this::selectFirstMeasureOnPlaybackStart);
                        mediaPlayer.setOnError(() -> showError("Could not play resolved YouTube stream", mediaPlayer.getError()));
                        createJavaFxMediaPanel(url);
                        status("YouTube stream resolved with yt-dlp. If audio is missing, the progressive download fallback failed.");
                    } else {
                        currentMediaIsYouTube = true;
                        createYouTubeMediaPanel(url, youtubeId.get());
                        status("YouTube iframe fallback loaded. JavaFX WebView may show black or mute audio on some systems.");
                    }
                }
            } else {
                currentMediaIsYouTube = false;
                Media media = new Media(url);
                mediaPlayer = new MediaPlayer(media);
                mediaPlayer.setOnPlaying(this::selectFirstMeasureOnPlaybackStart);
                mediaPlayer.setOnError(() -> showError("Could not play URL", mediaPlayer.getError()));
                createJavaFxMediaPanel(url);
                status("Remote media URL loaded. Recording will capture video preview; audio muxing is only available for local files.");
            }
            updateControls();
        } catch (Exception ex) {
            showError("Could not load URL", ex);
        }
    }

    private void createJavaFxMediaPanel(String titleText) {
        removeMediaPanel();

        VBox container = baseMediaContainer();
        Label title = mediaTitle(titleText);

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
        attachMediaPanel(container);
    }

    private void createYouTubeMediaPanel(String originalUrl, String videoId) {
        removeMediaPanel();

        VBox container = baseMediaContainer();
        Label title = mediaTitle(originalUrl);

        mediaWebView = new WebView();
        mediaWebView.setContextMenuEnabled(false);
        mediaWebView.setPrefSize(420, 235);
        mediaWebView.setMinSize(420, 210);
        mediaWebView.setMaxSize(420, 235);
        WebEngine engine = mediaWebView.getEngine();
        engine.setJavaScriptEnabled(true);
        engine.loadContent(youtubeEmbedHtml(videoId));

        StackPane preview = new StackPane(mediaWebView);
        preview.setMinSize(420, 210);
        preview.setPrefSize(420, 235);
        preview.setStyle("-fx-background-color: rgba(0,0,0,0.75); -fx-background-radius: 8;");

        Button play = new Button("Play");
        play.setOnAction(event -> {
            selectFirstMeasureOnPlaybackStart();
            executeYouTubeCommand("playVideo");
        });
        Button pause = new Button("Pause");
        pause.setOnAction(event -> executeYouTubeCommand("pauseVideo"));
        Button stop = new Button("Stop");
        stop.setOnAction(event -> executeYouTubeCommand("stopVideo"));
        HBox controls = new HBox(8, play, pause, stop);
        controls.setAlignment(Pos.CENTER);

        container.getChildren().addAll(title, preview, controls);
        attachMediaPanel(container);
    }

    private VBox baseMediaContainer() {
        VBox container = new VBox(8);
        container.setAlignment(Pos.CENTER);
        container.getStyleClass().add("media-panel");
        container.setMaxWidth(460);
        container.setMaxHeight(340);
        return container;
    }

    private Label mediaTitle(String titleText) {
        Label title = new Label(titleText);
        title.getStyleClass().add("media-title");
        title.setMaxWidth(420);
        title.setEllipsisString("...");
        return title;
    }

    private void attachMediaPanel(VBox container) {
        mediaPanel = new StackPane(container);
        mediaPanel.setPickOnBounds(false);
        mediaPanel.setPrefSize(480, 360);
        mediaPanel.setMaxSize(480, 360);
        recordingCaptureLayer.getChildren().add(mediaPanel);
        StackPane.setAlignment(mediaPanel, Pos.CENTER_RIGHT);
        StackPane.setMargin(mediaPanel, new Insets(0, 50, 26, 0));
    }

    private void removeMediaPanel() {
        if (mediaPanel != null) {
            if (recordingCaptureLayer != null) {
                recordingCaptureLayer.getChildren().remove(mediaPanel);
            }
            mediaPanel = null;
        }
    }

    private void disposeCurrentMedia() {
        if (mediaPlayer != null) {
            mediaPlayer.stop();
            mediaPlayer.dispose();
            mediaPlayer = null;
        }
        mediaView = null;
        mediaWebView = null;
        removeMediaPanel();
    }

    private void selectMeasureFromClick(int pageIndex, double x, double y, double pageWidth, double pageHeight) {
        MeasureMarker marker = fixedMeasureMarker(pageIndex, x, y, pageWidth, pageHeight);
        markers.add(marker);
        highlightMeasure(markers.size() - 1);
        status("Measure " + (selectedMeasureIndex + 1) + " selected. Total marked measures: " + markers.size());
    }

    private MeasureMarker fixedMeasureMarker(int pageIndex, double x, double y, double pageWidth, double pageHeight) {
        double measureWidth = clamp(pageWidth * MEASURE_WIDTH_RATIO, MEASURE_MIN_WIDTH, MEASURE_MAX_WIDTH);
        double measureHeight = clamp(pageHeight * MEASURE_HEIGHT_RATIO, MEASURE_MIN_HEIGHT, MEASURE_MAX_HEIGHT);
        return new MeasureMarker(
                pageIndex,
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

    private void selectFirstMeasureOnPlaybackStart() {
        ensureFirstMeasureExists();
        highlightMeasure(0);
    }

    private void highlightMeasure(int index) {
        if (index < 0 || index >= markers.size()) {
            return;
        }
        selectedMeasureIndex = index;
        MeasureMarker marker = markers.get(index);
        if (marker.pageIndex() != currentPageIndex) {
            showPage(marker.pageIndex());
        } else {
            refreshCurrentPageHighlight();
        }
    }

    private void refreshCurrentPageHighlight() {
        if (selectedMeasureIndex < 0 || selectedMeasureIndex >= markers.size() || pageViews.isEmpty()) {
            for (PdfPageView view : pageViews) {
                view.highlight.setVisible(false);
            }
            return;
        }

        MeasureMarker marker = markers.get(selectedMeasureIndex);
        for (PdfPageView view : pageViews) {
            if (view.pageIndex != marker.pageIndex() || view.pageIndex != currentPageIndex) {
                view.highlight.setVisible(false);
            }
        }

        if (marker.pageIndex() != currentPageIndex) {
            return;
        }

        PdfPageView page = pageViews.get(marker.pageIndex());
        // Avoid hiding and re-showing the current highlight on every click. The old
        // implementation briefly made the highlight invisible before moving it, which
        // could be captured by the recorder as a one-frame flicker.
        page.highlight.setCenterX(marker.x() + marker.width() / 2.0);
        page.highlight.setCenterY(marker.y() + marker.height() / 2.0);
        page.highlight.setRadiusX(marker.width() / 2.0);
        page.highlight.setRadiusY(marker.height() / 2.0);
        page.highlight.setVisible(true);
    }

    private void onRecordOrStop() {
        if (recordingSessionActive) {
            stopRecording();
        } else {
            startRecordingWithCountdown();
        }
    }

    private void startRecordingWithCountdown() {
        if (currentPdfFile == null || !hasLoadedMedia()) {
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
            selectFirstMeasureOnPlaybackStart();
            stopLoadedMediaBeforeRecording();

            recordingSessionActive = true;
            recordButton.setText("Stop Recording");
            recordButton.getStyleClass().remove("record-button");
            if (!recordButton.getStyleClass().contains("stop-button")) {
                recordButton.getStyleClass().add("stop-button");
            }
            recordButton.setDisable(false);

            recordingService.start(recordingCaptureLayer, currentMediaFile);
            playLoadedMedia();
            status(currentMediaFile == null
                    ? "Recording remote media preview. Audio export is only available for local files."
                    : "Recording... click the score to change the highlighted measure.");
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
        pauseLoadedMedia();
        recordingSessionActive = false;
        recordButton.setDisable(true);
        status("Stopping recording and starting video generation...");

        CompletableFuture<File> generationFuture = recordingService.stopToTemporaryFileAsync(progress ->
                Platform.runLater(() -> updateExportProgress(progress))
        );

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save recording as");
        chooser.setInitialFileName(createDefaultRecordingFileName());
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("MP4 video", "*.mp4"));
        File destination = normalizeMp4Destination(chooser.showSaveDialog(stage));

        if (destination == null) {
            generationFuture.whenComplete((temporaryRecording, throwable) -> {
                // Generation may already be running in the background. Let it finish, then discard the temp file.
            });
            resetRecordButtonAfterExport();
            status("Recording stopped. Save cancelled; temporary generation will be discarded.");
            return;
        }

        showExportProgressOverlay();
        generationFuture
                .thenApply(temporaryRecording -> {
                    try {
                        Platform.runLater(() -> updateExportProgress(RecordingProgress.indeterminate("Copying MP4 to selected location...")));
                        recordingService.copyRecordingTo(temporaryRecording, destination);
                        return destination;
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                })
                .whenComplete((savedFile, throwable) -> Platform.runLater(() -> {
                    hideExportProgressOverlay();
                    resetRecordButtonAfterExport();
                    if (throwable != null) {
                        showError("Could not save recording", unwrapCompletionException(throwable));
                    } else {
                        status("Recording saved: " + savedFile.getAbsolutePath());
                    }
                }));
    }

    private void showExportProgressOverlay() {
        exportProgressStartedAtNanos = System.nanoTime();
        if (exportProgressOverlay != null) {
            screen.getChildren().remove(exportProgressOverlay);
        }

        exportProgressBar = new ProgressBar(ProgressIndicator.INDETERMINATE_PROGRESS);
        exportProgressBar.setPrefWidth(420);
        exportProgressLabel = new Label("Generating MP4 video...");
        exportProgressLabel.getStyleClass().add("export-progress-title");
        exportEtaLabel = new Label("Estimating time left...");
        exportEtaLabel.getStyleClass().add("export-progress-eta");

        VBox card = new VBox(12, exportProgressLabel, exportProgressBar, exportEtaLabel);
        card.getStyleClass().add("export-progress-card");
        card.setAlignment(Pos.CENTER);
        card.setMaxWidth(520);

        exportProgressOverlay = new StackPane(card);
        exportProgressOverlay.getStyleClass().add("export-progress-overlay");
        screen.getChildren().add(exportProgressOverlay);
        StackPane.setAlignment(exportProgressOverlay, Pos.CENTER);
        updateExportProgress(RecordingProgress.indeterminate("Finalizing captured frames..."));
    }

    private void updateExportProgress(RecordingProgress progress) {
        if (exportProgressBar == null || exportProgressLabel == null || exportEtaLabel == null) {
            return;
        }
        exportProgressLabel.setText(progress.phase());
        if (progress.isIndeterminate()) {
            exportProgressBar.setProgress(ProgressIndicator.INDETERMINATE_PROGRESS);
            exportEtaLabel.setText("Estimating time left...");
            return;
        }

        double value = Math.max(0.0, Math.min(1.0, progress.progress()));
        exportProgressBar.setProgress(value);
        if (value <= 0.01 || value >= 1.0) {
            exportEtaLabel.setText(value >= 1.0 ? "Almost done..." : "Estimating time left...");
            return;
        }

        long elapsedSeconds = Math.max(1, (System.nanoTime() - exportProgressStartedAtNanos) / 1_000_000_000L);
        long estimatedTotalSeconds = Math.max(elapsedSeconds, Math.round(elapsedSeconds / value));
        long remainingSeconds = Math.max(0, estimatedTotalSeconds - elapsedSeconds);
        exportEtaLabel.setText(String.format("%.0f%% complete · about %s left", value * 100.0, formatDuration(remainingSeconds)));
    }

    private void hideExportProgressOverlay() {
        if (exportProgressOverlay != null) {
            screen.getChildren().remove(exportProgressOverlay);
            exportProgressOverlay = null;
        }
        exportProgressBar = null;
        exportProgressLabel = null;
        exportEtaLabel = null;
    }

    private void resetRecordButtonAfterExport() {
        recordButton.setText("Record");
        recordButton.getStyleClass().remove("stop-button");
        if (!recordButton.getStyleClass().contains("record-button")) {
            recordButton.getStyleClass().add("record-button");
        }
        updateControls();
    }

    private static String createDefaultRecordingFileName() {
        String timestamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
        return "scorepointer-recording-" + timestamp + ".mp4";
    }

    private static File normalizeMp4Destination(File destination) {
        if (destination == null) {
            return null;
        }
        String path = destination.getAbsolutePath();
        if (path.toLowerCase().endsWith(".mp4")) {
            return destination;
        }
        return new File(path + ".mp4");
    }

    private static String formatDuration(long seconds) {
        if (seconds < 60) {
            return seconds + "s";
        }
        long minutes = seconds / 60;
        long remainingSeconds = seconds % 60;
        return minutes + "m " + remainingSeconds + "s";
    }

    private static Throwable unwrapCompletionException(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && (current instanceof RuntimeException || current instanceof java.util.concurrent.CompletionException)) {
            current = current.getCause();
        }
        return current;
    }

    private void updateControls() {
        if (recordingSessionActive) {
            recordButton.setDisable(false);
            return;
        }
        boolean readyToRecord = currentPdfFile != null && hasLoadedMedia() && !recordingService.isRecording();
        recordButton.setDisable(!readyToRecord);
        if (currentPdfFile == null) {
            loadPdfButton.setText("Load PDF score");
        } else {
            loadPdfButton.setText("Load new PDF");
        }
    }

    private boolean hasLoadedMedia() {
        return currentMediaFile != null || mediaPlayer != null || mediaWebView != null;
    }

    private void stopLoadedMediaBeforeRecording() {
        if (mediaPlayer != null) {
            mediaPlayer.stop();
            mediaPlayer.seek(Duration.ZERO);
        } else if (currentMediaIsYouTube) {
            executeYouTubeCommand("stopVideo");
        }
    }

    private void playLoadedMedia() {
        if (mediaPlayer != null) {
            mediaPlayer.play();
        } else if (currentMediaIsYouTube) {
            executeYouTubeCommand("playVideo");
        }
    }

    private void pauseLoadedMedia() {
        if (mediaPlayer != null) {
            mediaPlayer.pause();
        } else if (currentMediaIsYouTube) {
            executeYouTubeCommand("pauseVideo");
        }
    }

    private void executeYouTubeCommand(String command) {
        if (mediaWebView == null) {
            return;
        }
        try {
            mediaWebView.getEngine().executeScript("if (window.player && player." + command + ") { player." + command + "(); }");
        } catch (Exception ignored) {
            // The iframe API may still be loading. The visible YouTube player remains usable manually.
        }
    }


    private static Optional<File> downloadYouTubePlayableFile(String youtubeUrl) {
        // JavaFX MediaPlayer is much more reliable with a local progressive MP4 than
        // with YouTube's signed streaming URLs. We therefore cache a temporary MP4
        // using yt-dlp, then play that local file. This also gives the recorder a real
        // media file from which it can mux audio into the exported MP4.
        try {
            Path directory = Files.createTempDirectory("scorepointer-youtube-");
            Path outputTemplate = directory.resolve("youtube.%(ext)s");
            List<String> command = List.of(
                    resolveYtDlpExecutable(),
                    "--no-playlist",
                    "--force-overwrites",
                    "-f",
                    "18/best[ext=mp4][vcodec!=none][acodec!=none]/best[vcodec!=none][acodec!=none]",
                    "--merge-output-format",
                    "mp4",
                    "-o",
                    outputTemplate.toString(),
                    youtubeUrl
            );

            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                while (reader.readLine() != null) {
                    // Drain output so yt-dlp cannot block on a full process pipe.
                }
            }

            boolean finished = process.waitFor(180, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                return Optional.empty();
            }

            try (var files = Files.list(directory)) {
                Optional<File> mediaFile = files
                        .filter(Files::isRegularFile)
                        .filter(path -> {
                            String name = path.getFileName().toString().toLowerCase();
                            return name.endsWith(".mp4") || name.endsWith(".m4v") || name.endsWith(".mov");
                        })
                        .map(Path::toFile)
                        .findFirst();
                mediaFile.ifPresent(file -> file.deleteOnExit());
                directory.toFile().deleteOnExit();
                return mediaFile;
            }
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static Optional<String> resolveYouTubeStreamUrl(String youtubeUrl) {
        // JavaFX WebView is not a reliable YouTube player on Windows because modern
        // YouTube pages/iframes depend on browser features/codecs that WebView may not
        // expose. If yt-dlp is available, we resolve the YouTube page into a direct
        // progressive audio+video stream URL and play that URL with JavaFX MediaPlayer.
        List<String> command = List.of(
                resolveYtDlpExecutable(),
                "-g",
                "-f",
                "best[ext=mp4][vcodec!=none][acodec!=none]/best[vcodec!=none][acodec!=none]/18",
                youtubeUrl
        );
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();

            String firstHttpLine = null;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                        firstHttpLine = trimmed;
                        break;
                    }
                }
            }

            boolean finished = process.waitFor(20, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return Optional.empty();
            }
            return firstHttpLine == null ? Optional.empty() : Optional.of(firstHttpLine);
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }


    private static String resolveYtDlpExecutable() {
        String bundledResource = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? "/native/yt-dlp.exe"
                : "/native/yt-dlp";

        try (InputStream inputStream = ScorePointerUi.class.getResourceAsStream(bundledResource)) {
            if (inputStream != null) {
                String executableName = bundledResource.endsWith(".exe") ? "yt-dlp.exe" : "yt-dlp";
                Path executable = Path.of(System.getProperty("java.io.tmpdir"), "scorepointer", "native", executableName);
                Files.createDirectories(executable.getParent());
                Files.copy(inputStream, executable, StandardCopyOption.REPLACE_EXISTING);
                executable.toFile().setExecutable(true, true);
                return executable.toAbsolutePath().toString();
            }
        } catch (Exception ignored) {
            // If extraction fails, fall back to an executable available on PATH.
        }

        return System.getProperty("os.name", "").toLowerCase().contains("win") ? "yt-dlp.exe" : "yt-dlp";
    }

    private static Optional<String> extractYouTubeVideoId(String url) {
        List<Pattern> patterns = List.of(
                Pattern.compile("(?:youtube\\.com/watch\\?v=|youtube\\.com/embed/|youtu\\.be/)([A-Za-z0-9_-]{11})"),
                Pattern.compile("youtube\\.com/shorts/([A-Za-z0-9_-]{11})")
        );
        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(url);
            if (matcher.find()) {
                return Optional.of(matcher.group(1));
            }
        }
        return Optional.empty();
    }

    private static String youtubeEmbedHtml(String videoId) {
        return """
                <!doctype html>
                <html>
                <head>
                  <meta charset='utf-8'>
                  <style>
                    html, body { margin:0; padding:0; width:100%; height:100%; overflow:hidden; background:#000; }
                    #player { width:100%; height:100%; }
                  </style>
                </head>
                <body>
                  <div id='player'></div>
                  <script src='https://www.youtube.com/iframe_api'></script>
                  <script>
                    var player;
                    function onYouTubeIframeAPIReady() {
                      player = new YT.Player('player', {
                        width: '100%',
                        height: '100%',
                        videoId: '"\"" + videoId + "\""',
                        playerVars: { 'playsinline': 1, 'controls': 1, 'rel': 0, 'modestbranding': 1, 'enablejsapi': 1, 'origin': 'https://www.youtube.com' }
                      });
                    }
                  </script>
                </body>
                </html>
                """;
    }

    private void status(String message) {
        statusLabel.setText(message);
    }

    private void showError(String title, Throwable throwable) {
        if (throwable != null) {
            throwable.printStackTrace();
        }
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("ScorePointer");
        alert.setHeaderText(title);
        alert.setContentText(throwable == null ? title : throwable.getMessage());
        alert.initOwner(stage);
        alert.showAndWait();
        status(title + (throwable == null ? "" : ": " + throwable.getMessage()));
        updateControls();
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
