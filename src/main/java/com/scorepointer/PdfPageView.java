package com.scorepointer;

import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Rectangle;

import java.awt.image.BufferedImage;

final class PdfPageView {
    final int pageIndex;
    final Pane pane;
    final ImageView imageView;
    final Rectangle highlight;
    final BufferedImage sourceImage;

    PdfPageView(int pageIndex, Pane pane, ImageView imageView, Rectangle highlight, BufferedImage sourceImage) {
        this.pageIndex = pageIndex;
        this.pane = pane;
        this.imageView = imageView;
        this.highlight = highlight;
        this.sourceImage = sourceImage;
    }
}
