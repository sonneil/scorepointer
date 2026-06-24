package com.scorepointer;

import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Rectangle;

final class PdfPageView {
    final int pageIndex;
    final Pane pane;
    final ImageView imageView;
    final Rectangle highlight;

    PdfPageView(int pageIndex, Pane pane, ImageView imageView, Rectangle highlight) {
        this.pageIndex = pageIndex;
        this.pane = pane;
        this.imageView = imageView;
        this.highlight = highlight;
    }
}
