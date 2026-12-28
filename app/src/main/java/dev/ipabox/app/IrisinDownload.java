// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Downloads the latest Irisin {@code .deb} directly from {@code github.com} release pages,
 * verifies it against {@code SHA256SUMS}, and stages it into the guest's
 * {@code /var/root/Library/Caches/vphoned-irisin-<UUID>.deb} path so {@code idroid-daemon}
 * installs it via {@code package_path} without hitting {@code api.github.com}'s 60/hr IP rate limit.
 */
final class IrisinDownload {
    static final String LATEST_RELEASE_URL = "https://github.com/Lakr233/Irisin/releases/latest";
    static final String DOWNLOAD_BASE_URL = "https://github.com/Lakr233/Irisin/releases/download/";
    static final String GUEST_STAGING_PREFIX = "/var/root/Library/Caches/vphoned-irisin-";
    static final long MAX_DEB_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_SUMS_BYTES = 64 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final long PROGRESS_INTERVAL_MS = 100L;
    private static final String USER_AGENT = "IpaBox-Irisin-Installer";
    private static final String TAG_PATH_PREFIX = "/Lakr233/Irisin/releases/tag/";
    private static final Pattern TAG_PATTERN = Pattern.compile("^v[0-9]+(\\.[0-9]+){2,3}$");
    private static final Pattern HEX64_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    interface Progress {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    static final class StagedPackage {
        final File hostFile;
        final String guestPath;
        final String tag;
        final String version;

        StagedPackage(File hostFile, String guestPath, String tag, String version) {
            this.hostFile = hostFile;
            this.guestPath = guestPath;
            this.tag = tag;
            this.version = version;
        }
    }

    private IrisinDownload() { }

    static String architectureForLayout(String layout) {
        if (DaemonClient.LAYOUT_ROOTHIDE.equals(layout)) {
            return "iphoneos-arm64e";
        }
        if (DaemonClient.LAYOUT_ROOTLESS.equals(layout)) {
            return "iphoneos-arm64";
        }
        throw new IllegalArgumentException("layout must be roothide or rootless");
    }

    static String parseTagFromLocation(String location) throws IOException {
        if (location == null || location.isEmpty()) {
            throw new IOException("Irisin release redirect had no Location header");
        }
        String path;
        if (location.startsWith("/")) {
            path = location;
        } else {
            URL url = new URL(location);
            if (!"https".equalsIgnoreCase(url.getProtocol())
                    || !"github.com".equalsIgnoreCase(url.getHost())) {
                throw new IOException("Unexpected Irisin release redirect: " + location);
            }
            path = url.getPath();
        }
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int hash = path.indexOf('#');
        if (hash >= 0) path = path.substring(0, hash);
        if (!path.startsWith(TAG_PATH_PREFIX)) {
            throw new IOException("Unexpected Irisin release tag URL: " + location);
        }
        String tag = path.substring(TAG_PATH_PREFIX.length());
        if (!TAG_PATTERN.matcher(tag).matches()) {
            throw new IOException("Invalid Irisin release tag: " + tag);
        }
        return tag;
    }

    static String parseSha256ForAsset(String sumsText, String assetName) throws IOException {
        if (sumsText == null || sumsText.isEmpty()) {
            throw new IOException("Empty Irisin SHA256SUMS");
        }
        for (String rawLine : sumsText.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int split = -1;
            for (int i = 0; i < line.length(); i++) {
                if (Character.isWhitespace(line.charAt(i))) {
                    split = i;
                    break;
                }
            }
            if (split <= 0) continue;
            String hash = line.substring(0, split);
            String name = line.substring(split).trim();
            if (name.startsWith("*")) name = name.substring(1);
            if (assetName.equals(name)) {
                if (!HEX64_PATTERN.matcher(hash).matches()) {
                    throw new IOException("Invalid SHA-256 entry for " + assetName);
                }
                return hash.toLowerCase(Locale.ROOT);
            }
        }
        throw new IOException("Irisin SHA256SUMS has no entry for " + assetName);
    }

    private static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static String resolveLatestTag() throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(LATEST_RELEASE_URL).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            int code = conn.getResponseCode();
            if (!isRedirect(code)) {
                throw new IOException("Irisin release lookup returned HTTP " + code);
            }
            return parseTagFromLocation(conn.getHeaderField("Location"));
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openFollowingHttpsRedirects(String startUrl) throws IOException {
        URL current = new URL(startUrl);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!"https".equalsIgnoreCase(current.getProtocol())) {
                throw new IOException("Refusing non-HTTPS redirect: " + current);
            }
            HttpURLConnection conn = (HttpURLConnection) current.openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            int code;
            try {
                code = conn.getResponseCode();
            } catch (IOException e) {
                conn.disconnect();
                throw e;
            }
            if (isRedirect(code)) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IOException("Redirect without Location from " + current.getHost());
                }
                current = new URL(current, loc);
                continue;
            }
            if (code != 200) {
                conn.disconnect();
                throw new IOException("Irisin download returned HTTP " + code);
            }
            return conn;
        }
        throw new IOException("Too many redirects downloading Irisin");
    }

    private static String downloadText(String url, int maxBytes) throws IOException {
        HttpURLConnection conn = openFollowingHttpsRedirects(url);
        try (InputStream in = conn.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            for (int n; (n = in.read(buf)) != -1; ) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("Irisin SHA256SUMS exceeds size limit");
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return hex.toString();
    }

    /**
     * Resolves the latest Irisin release via {@code github.com} redirect, verifies the package
     * with {@code SHA256SUMS}, and writes it to the guest cache path expected by
     * {@code idroid-daemon}'s {@code package_path} parameter.
     */
    static StagedPackage downloadAndStage(File root, String layout, Progress progress) throws IOException {
        String arch = architectureForLayout(layout);
        String tag = resolveLatestTag();
        String version = tag.substring(1);
        String assetName = "wiki.qaq.irisin_" + version + "_" + arch + ".deb";
        String baseUrl = DOWNLOAD_BASE_URL + tag + "/";

        String sums = downloadText(baseUrl + "SHA256SUMS", MAX_SUMS_BYTES);
        String expectedSha256 = parseSha256ForAsset(sums, assetName);

        File cachesDir = new File(root, "private/var/root/Library/Caches");
        if (!cachesDir.isDirectory() && !cachesDir.mkdirs()) {
            throw new IOException("Cannot create guest cache directory: " + cachesDir);
        }

        // GuestIrisinInstaller.copyLocalPackage requires uppercase Swift UUID.uuidString.
        String uuid = UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        String fileName = "vphoned-irisin-" + uuid + ".deb";
        File hostFile = new File(cachesDir, fileName);
        File partFile = new File(cachesDir, fileName + ".part");
        Files.deleteIfExists(partFile.toPath());

        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }

        HttpURLConnection conn = openFollowingHttpsRedirects(baseUrl + assetName);
        try (InputStream in = conn.getInputStream();
             OutputStream out = Files.newOutputStream(partFile.toPath(),
                     StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            long total = conn.getContentLengthLong();
            if (total > MAX_DEB_BYTES) {
                throw new IOException("Irisin download exceeds 64 MiB");
            }
            if (progress != null) progress.onProgress(0L, total);

            byte[] buf = new byte[65536];
            long received = 0L;
            long lastReport = android.os.SystemClock.uptimeMillis();
            for (int n; (n = in.read(buf)) != -1; ) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Irisin download cancelled");
                }
                received += n;
                if (received > MAX_DEB_BYTES) {
                    throw new IOException("Irisin download exceeds 64 MiB");
                }
                digest.update(buf, 0, n);
                out.write(buf, 0, n);
                if (progress != null) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                        lastReport = now;
                        progress.onProgress(received, total);
                    }
                }
            }
            if (received == 0L) {
                throw new IOException("Empty Irisin download response");
            }
            if (progress != null) progress.onProgress(received, total > 0L ? total : received);

            String gotSha256 = toHex(digest.digest());
            if (!expectedSha256.equals(gotSha256)) {
                throw new IOException("Irisin package SHA-256 mismatch (expected "
                        + expectedSha256 + ", got " + gotSha256 + ")");
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(partFile.toPath());
            throw e;
        } finally {
            conn.disconnect();
        }

        try {
            Files.move(partFile.toPath(), hostFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            hostFile.setReadable(true, false);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(partFile.toPath());
            Files.deleteIfExists(hostFile.toPath());
            throw e;
        }

        return new StagedPackage(hostFile, GUEST_STAGING_PREFIX + uuid + ".deb", tag, version);
    }
}
