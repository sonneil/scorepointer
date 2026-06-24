package com.scorepointer;

import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Ellipse;

final class PdfPageView {
    final int pageIndex;
    final Pane pane;
    final ImageView imageView;
    final Ellipse highlight;

    PdfPageView(int pageIndex, Pane pane, ImageView imageView, Ellipse highlight) {
        this.pageIndex = pageIndex;
        this.pane = pane;
        this.imageView = imageView;
        this.highlight = highlight;
    }
}
