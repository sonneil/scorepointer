package com.scorepointer;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Locale;

/**
 * Maven build helper executed by exec-maven-plugin.
 *
 * It downloads the correct yt-dlp executable for the current build OS and places
 * it inside target/classes/native so Spring Boot packages it inside the final jar.
 */
public final class YtDlpBundler {
    private YtDlpBundler() {
    }

    public static void main(String[] args) throws Exception {
        if (Boolean.getBoolean("scorepointer.ytdlp.skip")) {
            System.out.println("Skipping bundled yt-dlp download because -Dscorepointer.ytdlp.skip=true was provided.");
            return;
        }

        Path outputDirectory = args.length > 0
                ? Path.of(args[0])
                : Path.of("target", "classes");

        YtDlpAsset asset = assetForCurrentOs();
        Path nativeDirectory = outputDirectory.resolve("native");
        Files.createDirectories(nativeDirectory);

        Path target = nativeDirectory.resolve(asset.executableName());
        if (Files.exists(target) && Files.size(target) > 0) {
            System.out.println("Bundled yt-dlp already exists: " + target.toAbsolutePath());
            return;
        }

        System.out.println("Downloading bundled yt-dlp from " + asset.downloadUrl());
        download(asset.downloadUrl(), target);
        target.toFile().setExecutable(true, true);
        System.out.println("Bundled yt-dlp written to " + target.toAbsolutePath());
    }

    private static void download(String url, Path target) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .connectTimeout(Duration.ofSeconds(20))
                .build();

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(3))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        int statusCode = response.statusCode();
        if (statusCode < 200 || statusCode >= 300) {
            throw new IOException("Could not download yt-dlp. HTTP status: " + statusCode);
        }

        Path partial = target.resolveSibling(target.getFileName() + ".download");
        try (InputStream inputStream = response.body()) {
            Files.copy(inputStream, partial, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private static YtDlpAsset assetForCurrentOs() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String base = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/";

        if (os.contains("win")) {
            return new YtDlpAsset(base + "yt-dlp.exe", "yt-dlp.exe");
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return new YtDlpAsset(base + "yt-dlp_macos", "yt-dlp");
        }
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return new YtDlpAsset(base + "yt-dlp_linux_aarch64", "yt-dlp");
        }
        return new YtDlpAsset(base + "yt-dlp_linux", "yt-dlp");
    }

    private record YtDlpAsset(String downloadUrl, String executableName) {
    }
}
