package com.scorepointer;

import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Component
public class MeasureDetector {
    private static final int DARK_THRESHOLD = 165;
    private static final int MAX_STAFF_LINE_GAP = 28;
    private static final int MIN_STAFF_LINE_GAP = 4;

    public Optional<MeasureBounds> detect(BufferedImage pageImage,
                                          double displayClickX,
                                          double displayClickY,
                                          double displayWidth,
                                          double displayHeight) {
        if (pageImage == null || displayWidth <= 0 || displayHeight <= 0) {
            return Optional.empty();
        }

        double scaleX = pageImage.getWidth() / displayWidth;
        double scaleY = pageImage.getHeight() / displayHeight;
        int imageX = clamp((int) Math.round(displayClickX * scaleX), 0, pageImage.getWidth() - 1);
        int imageY = clamp((int) Math.round(displayClickY * scaleY), 0, pageImage.getHeight() - 1);

        StaffBand staffBand = findStaffBand(pageImage, imageY).orElseGet(() -> fallbackStaffBand(pageImage, imageY));
        Optional<BarRange> barRange = findBarRange(pageImage, staffBand, imageX);
        if (barRange.isEmpty()) {
            return Optional.empty();
        }

        BarRange range = barRange.get();
        int paddingX = Math.max(2, (int) Math.round(3 * scaleX));
        int paddingY = Math.max(2, (int) Math.round(2 * scaleY));

        int left = clamp(range.left() + paddingX, 0, pageImage.getWidth() - 1);
        int right = clamp(range.right() - paddingX, left + 1, pageImage.getWidth());
        int top = clamp(staffBand.top() - paddingY, 0, pageImage.getHeight() - 1);
        int bottom = clamp(staffBand.bottom() + paddingY, top + 1, pageImage.getHeight());

        return Optional.of(new MeasureBounds(
                left / scaleX,
                top / scaleY,
                Math.max(1, (right - left) / scaleX),
                Math.max(1, (bottom - top) / scaleY)
        ));
    }

    private Optional<StaffBand> findStaffBand(BufferedImage image, int clickY) {
        List<Integer> lineCenters = findHorizontalLineCenters(image);
        if (lineCenters.size() < 4) {
            return Optional.empty();
        }

        List<StaffBand> bands = new ArrayList<>();
        int start = 0;
        for (int i = 1; i <= lineCenters.size(); i++) {
            boolean split = i == lineCenters.size()
                    || lineCenters.get(i) - lineCenters.get(i - 1) > MAX_STAFF_LINE_GAP
                    || lineCenters.get(i) - lineCenters.get(i - 1) < MIN_STAFF_LINE_GAP;
            if (split) {
                int count = i - start;
                if (count >= 4) {
                    int first = lineCenters.get(start);
                    int last = lineCenters.get(i - 1);
                    double avgGap = count > 1 ? (last - first) / (double) (count - 1) : 12;
                    int extra = Math.max(8, (int) Math.round(avgGap * 1.4));
                    bands.add(new StaffBand(
                            clamp(first - extra, 0, image.getHeight() - 1),
                            clamp(last + extra, 0, image.getHeight() - 1)
                    ));
                }
                start = i;
            }
        }

        return bands.stream()
                .min((a, b) -> Integer.compare(distanceToBand(a, clickY), distanceToBand(b, clickY)));
    }

    private List<Integer> findHorizontalLineCenters(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int threshold = Math.max(80, (int) Math.round(width * 0.075));
        List<Integer> centers = new ArrayList<>();

        int runStart = -1;
        int weightedSum = 0;
        int rows = 0;
        for (int y = 0; y < height; y++) {
            int count = 0;
            for (int x = 0; x < width; x += 2) {
                if (isDark(image.getRGB(x, y))) {
                    count += 2;
                }
            }

            if (count >= threshold) {
                if (runStart < 0) {
                    runStart = y;
                    weightedSum = 0;
                    rows = 0;
                }
                weightedSum += y;
                rows++;
            } else if (runStart >= 0) {
                centers.add(Math.round(weightedSum / (float) rows));
                runStart = -1;
            }
        }
        if (runStart >= 0) {
            centers.add(Math.round(weightedSum / (float) rows));
        }
        return centers;
    }

    private Optional<BarRange> findBarRange(BufferedImage image, StaffBand band, int clickX) {
        List<LineGroup> verticalLines = findVerticalLineGroups(image, band);
        if (verticalLines.size() < 2) {
            return Optional.empty();
        }

        LineGroup left = null;
        LineGroup right = null;
        for (LineGroup line : verticalLines) {
            int center = line.center();
            if (center <= clickX) {
                if (left == null || center > left.center()) {
                    left = line;
                }
            } else if (right == null || center < right.center()) {
                right = line;
            }
        }

        if (left == null || right == null) {
            return Optional.empty();
        }

        int minWidth = Math.max(12, image.getWidth() / 120);
        if (right.start() - left.end() < minWidth) {
            return Optional.empty();
        }
        return Optional.of(new BarRange(left.end(), right.start()));
    }

    private List<LineGroup> findVerticalLineGroups(BufferedImage image, StaffBand band) {
        int height = Math.max(1, band.bottom() - band.top());
        int runThreshold = Math.max(10, (int) Math.round(height * 0.58));
        List<LineGroup> groups = new ArrayList<>();

        int runStart = -1;
        for (int x = 0; x < image.getWidth(); x++) {
            boolean columnLooksLikeBarline = longestDarkVerticalRun(image, x, band.top(), band.bottom()) >= runThreshold;
            if (columnLooksLikeBarline) {
                if (runStart < 0) {
                    runStart = x;
                }
            } else if (runStart >= 0) {
                addLineGroupIfValid(groups, runStart, x - 1);
                runStart = -1;
            }
        }
        if (runStart >= 0) {
            addLineGroupIfValid(groups, runStart, image.getWidth() - 1);
        }
        return groups;
    }

    private void addLineGroupIfValid(List<LineGroup> groups, int start, int end) {
        int width = end - start + 1;
        if (width <= 16) {
            groups.add(new LineGroup(start, end));
        }
    }

    private int longestDarkVerticalRun(BufferedImage image, int x, int top, int bottom) {
        int best = 0;
        int current = 0;
        for (int y = top; y <= bottom; y++) {
            if (isDark(image.getRGB(x, y))) {
                current++;
                best = Math.max(best, current);
            } else {
                current = 0;
            }
        }
        return best;
    }

    private StaffBand fallbackStaffBand(BufferedImage image, int y) {
        int h = Math.max(36, image.getHeight() / 35);
        return new StaffBand(
                clamp(y - h / 2, 0, image.getHeight() - 1),
                clamp(y + h / 2, 0, image.getHeight() - 1)
        );
    }

    private static boolean isDark(int rgb) {
        int r = (rgb >> 16) & 0xff;
        int g = (rgb >> 8) & 0xff;
        int b = rgb & 0xff;
        int luminance = (int) Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b);
        return luminance < DARK_THRESHOLD;
    }

    private static int distanceToBand(StaffBand band, int y) {
        if (y < band.top()) {
            return band.top() - y;
        }
        if (y > band.bottom()) {
            return y - band.bottom();
        }
        return 0;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private record StaffBand(int top, int bottom) {}
    private record LineGroup(int start, int end) {
        int center() {
            return (start + end) / 2;
        }
    }
    private record BarRange(int left, int right) {}
}
