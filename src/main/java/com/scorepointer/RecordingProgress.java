package com.scorepointer;

public record RecordingProgress(String phase, double progress) {
    public static RecordingProgress indeterminate(String phase) {
        return new RecordingProgress(phase, -1.0);
    }

    public static RecordingProgress of(String phase, double progress) {
        return new RecordingProgress(phase, Math.max(0.0, Math.min(1.0, progress)));
    }

    public boolean isIndeterminate() {
        return progress < 0.0;
    }
}
