package com.scorepointer;

import javafx.scene.image.Image;

import java.awt.image.BufferedImage;

public record RenderedPdfPage(Image image, BufferedImage bufferedImage) {
}
