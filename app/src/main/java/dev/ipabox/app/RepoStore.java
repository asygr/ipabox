// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AltStore / SideStore JSON IPA repository client: manages subscriptions, parses v1/v2 feeds,
 * caches feeds and icons, compares semantic versions against installed user apps, and downloads
 * IPAs into IpaInstaller.
 */
public final class RepoStore {
    private static final String TAG = "IpaBox";
    private static final String PREFS = "ipabox_repos";
    private static final String KEY_URLS = "repo_urls_json";
    private static final String KEY_INITIALIZED = "repos_initialized";
    private static final String KEY_SEED_VERSION = "repos_seed_version";
    private static final int CURRENT_SEED_VERSION = 2;

    private static final String[] DEFAULT_REPOS = {
            "https://apps.altstore.io",
            "https://community-apps.sidestore.io/sidecommunity.json",
    };

    private static final String[] DEFAULT_REPOS_V2 = {
            "https://raw.githubusercontent.com/bebound/AltGallery/refs/heads/master/all-apps.json",
            "https://apps.nabzclan.vip/repos/altstore.php",
            "https://ipa.cypwn.xyz/cypwn.json",
            "https://raw.githubusercontent.com/Omni-Development/The-Omni-Repository/refs/heads/main/app-repo.json",
            "https://wuxu1.github.io/wuxu-complete-plus.json",
            "https://raw.githubusercontent.com/Yakult00/ios-source/main/apps.json",
            "https://raw.githubusercontent.com/GodKerwin/sidestore-source/main/source.json",
            "https://raw.githubusercontent.com/Bakaflamemaster/ios-source/main/apps.json",
            "https://github.com/laincat/AltStore/releases/download/latest/apps.json",
    };

    private static final LruCache<String, Bitmap> ICON_CACHE = new LruCache<String, Bitmap>(8 << 20) {
        @Override protected int sizeOf(String key, Bitmap bmp) {
            return bmp == null ? 0 : bmp.getAllocationByteCount();
        }
    };

    public interface ProgressCallback {
        void onProgress(long doneBytes, long totalBytes);
    }

    public static final class RepoAppVersion {
        public final String version;
        public final String date;
        public final String downloadUrl;
        public final long size;
        public final String changelog;
        public final String minOsVersion;

        public RepoAppVersion(String version, String date, String downloadUrl,
                              long size, String changelog, String minOsVersion) {
            this.version = version != null ? version : "";
            this.date = date != null ? date : "";
            this.downloadUrl = downloadUrl != null ? downloadUrl : "";
            this.size = Math.max(0L, size);
            this.changelog = changelog != null ? changelog : "";
            this.minOsVersion = minOsVersion != null ? minOsVersion : "";
        }
    }

    public static final class RepoApp {
        public final String name;
        public final String bundleId;
        public final String developerName;
        public final String subtitle;
        public final String description;
        public final String iconUrl;
        public final String repoName;
        public final String repoUrl;
        public final List<RepoAppVersion> versions;

        public RepoApp(String name, String bundleId, String developerName, String subtitle,
                       String description, String iconUrl, String repoName, String repoUrl,
                       List<RepoAppVersion> versions) {
            this.name = name != null ? name : "";
            this.bundleId = bundleId != null ? bundleId : "";
            this.developerName = developerName != null ? developerName : "";
            this.subtitle = subtitle != null ? subtitle : "";
            this.description = description != null ? description : "";
            this.iconUrl = iconUrl != null ? iconUrl : "";
            this.repoName = repoName != null ? repoName : "";
            this.repoUrl = repoUrl != null ? repoUrl : "";
            this.versions = versions != null ? versions : Collections.emptyList();
        }

        public RepoAppVersion latest() {
            return versions.get(0);
        }
    }

    public static final class RepoSource {
        public final String url;
        public final String name;
        public final String subtitle;
        public final String iconUrl;
        public final List<RepoApp> apps;
        public final String error;
        public final long fetchedAt;

        public RepoSource(String url, String name, String subtitle, String iconUrl,
                          List<RepoApp> apps, String error, long fetchedAt) {
            this.url = url;
            this.name = name != null ? name : "";
            this.subtitle = subtitle != null ? subtitle : "";
            this.iconUrl = iconUrl != null ? iconUrl : "";
            this.apps = apps != null ? apps : Collections.emptyList();
            this.error = error;
            this.fetchedAt = fetchedAt;
        }
    }

    private RepoStore() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized List<String> getRepoUrls(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean(KEY_INITIALIZED, false)) {
            List<String> seeds = new ArrayList<>();
            appendMissingUrls(seeds, DEFAULT_REPOS);
            appendMissingUrls(seeds, DEFAULT_REPOS_V2);
            saveRepoUrlsLocked(p, seeds);
            p.edit()
                    .putBoolean(KEY_INITIALIZED, true)
                    .putInt(KEY_SEED_VERSION, CURRENT_SEED_VERSION)
                    .apply();
            return seeds;
        }
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(p.getString(KEY_URLS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String u = arr.optString(i, "").trim();
                if (!u.isEmpty() && !out.contains(u)) out.add(u);
            }
        } catch (JSONException ignored) { }
        if (p.getInt(KEY_SEED_VERSION, 1) < CURRENT_SEED_VERSION) {
            if (appendMissingUrls(out, DEFAULT_REPOS_V2)) {
                saveRepoUrlsLocked(p, out);
            }
            p.edit().putInt(KEY_SEED_VERSION, CURRENT_SEED_VERSION).apply();
        }
        return out;
    }

    private static boolean appendMissingUrls(List<String> target, String[] urls) {
        boolean changed = false;
        for (String raw : urls) {
            String u = raw != null ? raw.trim() : "";
            if (!u.isEmpty() && !target.contains(u)) {
                target.add(u);
                changed = true;
            }
        }
        return changed;
    }

    public static synchronized void addRepoUrl(Context c, String url) {
        String clean = url != null ? url.trim() : "";
        if (clean.isEmpty()) return;
        List<String> urls = getRepoUrls(c);
        if (!urls.contains(clean)) {
            urls.add(clean);
            saveRepoUrlsLocked(prefs(c), urls);
        }
    }

    public static synchronized void removeRepoUrl(Context c, String url) {
        List<String> urls = getRepoUrls(c);
        if (urls.remove(url)) {
            saveRepoUrlsLocked(prefs(c), urls);
        }
    }

    private static void saveRepoUrlsLocked(SharedPreferences p, List<String> urls) {
        JSONArray arr = new JSONArray();
        for (String u : urls) arr.put(u);
        p.edit().putString(KEY_URLS, arr.toString()).apply();
    }

    private static File cacheDir(Context c) {
        File dir = new File(c.getCacheDir(), "repo-cache");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    private static File iconCacheDir(Context c) {
        File dir = new File(c.getCacheDir(), "repo-icons");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    private static final long CACHE_TTL_MS = 15 * 60 * 1000L;

    private static File cacheFileForUrl(Context c, String url) {
        return new File(cacheDir(c), sha256(url) + ".json");
    }

    public static boolean isCacheFresh(Context c, String url) {
        File cacheFile = cacheFileForUrl(c, url);
        if (!cacheFile.isFile()) return false;
        long ageMs = System.currentTimeMillis() - cacheFile.lastModified();
        return ageMs >= 0 && ageMs < CACHE_TTL_MS;
    }

    public static RepoSource loadCachedRepo(Context c, String url) {
        File cacheFile = cacheFileForUrl(c, url);
        if (!cacheFile.isFile()) return null;
        try {
            String cached = new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8);
            return parseRepoJson(url, cached, cacheFile.lastModified());
        } catch (IOException | JSONException ignored) {
            return null;
        }
    }

    public static RepoSource fetchRepo(Context c, String url, boolean forceRefresh) {
        if (!forceRefresh && isCacheFresh(c, url)) {
            RepoSource cached = loadCachedRepo(c, url);
            if (cached != null) return cached;
        }

        File cacheFile = cacheFileForUrl(c, url);
        try {
            String raw = httpGetString(url, 10000, 20000);
            RepoSource parsed = parseRepoJson(url, raw, System.currentTimeMillis());
            try (OutputStream out = new FileOutputStream(cacheFile)) {
                out.write(raw.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) { }
            return parsed;
        } catch (Exception netErr) {
            RepoSource stale = loadCachedRepo(c, url);
            if (stale != null) return stale;
            return new RepoSource(url, url, "", "", Collections.emptyList(),
                    netErr.getMessage() != null ? netErr.getMessage() : netErr.getClass().getSimpleName(), 0L);
        }
    }

    public static RepoSource parseRepoJson(String url, String rawJson, long fetchedAt) throws JSONException {
        String cleaned = rawJson == null ? "" : rawJson.trim();
        if (cleaned.startsWith("\uFEFF")) {
            cleaned = cleaned.substring(1).trim();
        }
        JSONObject root = new JSONObject(cleaned);
        String repoName = optFirstString(root, "name", "title", "sourceName");
        if (repoName.isEmpty()) repoName = url;
        String repoSubtitle = optFirstString(root, "subtitle", "description");
        String repoIcon = optFirstString(root, "iconURL", "iconUrl", "icon");

        JSONArray appsArr = root.optJSONArray("apps");
        if (appsArr == null) appsArr = root.optJSONArray("data");
        List<RepoApp> apps = new ArrayList<>();
        if (appsArr != null) {
            for (int i = 0; i < appsArr.length(); i++) {
                JSONObject o = appsArr.optJSONObject(i);
                if (o == null) continue;
                if (isLocked(o)) continue;
                String name = optFirstString(o, "name", "title", "appName");
                if (name.isEmpty()) continue;
                String bundleId = optFirstString(o, "bundleIdentifier", "bundleID", "bundleId");

                String dev = optFirstString(o, "developerName", "developer", "author");
                String subtitle = optFirstString(o, "subtitle");
                String desc = optFirstString(o, "localizedDescription", "description", "versionDescription");
                String icon = optFirstString(o, "iconURL", "iconUrl", "icon", "img");

                List<RepoAppVersion> versions = new ArrayList<>();
                JSONArray versArr = o.optJSONArray("versions");
                if (versArr != null) {
                    for (int v = 0; v < versArr.length(); v++) {
                        JSONObject vo = versArr.optJSONObject(v);
                        if (vo == null) continue;
                        String dl = optFirstString(vo, "downloadURL", "downloadUrl", "down", "url", "ipa");
                        if (!isHttpUrl(dl)) continue;
                        String ver = optFirstString(vo, "version", "ver", "buildVersion");
                        if (ver.isEmpty()) ver = "1.0";
                        versions.add(new RepoAppVersion(
                                ver,
                                optFirstString(vo, "versionDate", "date", "time", "updateTime"),
                                dl,
                                optSizeBytes(vo, "size", "fileSize"),
                                optFirstString(vo, "localizedDescription", "changelog", "description", "versionDescription"),
                                optFirstString(vo, "minOSVersion", "minOsVersion")
                        ));
                    }
                }
                if (versions.isEmpty()) {
                    String dl = optFirstString(o, "downloadURL", "downloadUrl", "down", "url", "ipa");
                    if (isHttpUrl(dl)) {
                        String ver = optFirstString(o, "version", "ver", "buildVersion");
                        if (ver.isEmpty()) ver = "1.0";
                        versions.add(new RepoAppVersion(
                                ver,
                                optFirstString(o, "versionDate", "date", "time", "updateTime"),
                                dl,
                                optSizeBytes(o, "size", "fileSize"),
                                optFirstString(o, "versionDescription", "localizedDescription", "changelog", "description"),
                                optFirstString(o, "minOSVersion", "minOsVersion")
                        ));
                    }
                }
                if (versions.isEmpty()) continue;
                apps.add(new RepoApp(name, bundleId, dev, subtitle, desc, icon, repoName, url, versions));
            }
        }
        return new RepoSource(url, repoName, repoSubtitle, repoIcon, apps, null, fetchedAt);
    }

    private static boolean isLocked(JSONObject o) {
        if (o.isNull("lock")) return false;
        Object v = o.opt("lock");
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        String s = String.valueOf(v).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    private static long optSizeBytes(JSONObject obj, String... keys) {
        for (String k : keys) {
            if (obj.isNull(k)) continue;
            Object raw = obj.opt(k);
            if (raw instanceof Number) {
                long n = ((Number) raw).longValue();
                if (n > 0) return n;
            } else if (raw != null) {
                String s = String.valueOf(raw).trim().toUpperCase(Locale.ROOT);
                if (s.isEmpty()) continue;
                try {
                    long mult = 1L;
                    if (s.endsWith("GB")) {
                        mult = 1024L * 1024L * 1024L;
                        s = s.substring(0, s.length() - 2).trim();
                    } else if (s.endsWith("MB")) {
                        mult = 1024L * 1024L;
                        s = s.substring(0, s.length() - 2).trim();
                    } else if (s.endsWith("KB")) {
                        mult = 1024L;
                        s = s.substring(0, s.length() - 2).trim();
                    } else if (s.endsWith("G")) {
                        mult = 1024L * 1024L * 1024L;
                        s = s.substring(0, s.length() - 1).trim();
                    } else if (s.endsWith("M")) {
                        mult = 1024L * 1024L;
                        s = s.substring(0, s.length() - 1).trim();
                    } else if (s.endsWith("K")) {
                        mult = 1024L;
                        s = s.substring(0, s.length() - 1).trim();
                    } else if (s.endsWith("B")) {
                        s = s.substring(0, s.length() - 1).trim();
                    }
                    double d = Double.parseDouble(s);
                    if (d > 0) return Math.round(d * mult);
                } catch (NumberFormatException ignored) { }
            }
        }
        return 0L;
    }

    private static String optFirstString(JSONObject obj, String... keys) {
        for (String k : keys) {
            if (!obj.isNull(k)) {
                String v = obj.optString(k, "").trim();
                if (!v.isEmpty()) return v;
            }
        }
        return "";
    }

    private static boolean isHttpUrl(String u) {
        if (u == null) return false;
        String lower = u.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    public static Bitmap loadIcon(Context c, String iconUrl) {
        if (!isHttpUrl(iconUrl)) return null;
        Bitmap cached = ICON_CACHE.get(iconUrl);
        if (cached != null) return cached;

        File disk = new File(iconCacheDir(c), sha256(iconUrl) + ".img");
        if (disk.isFile() && disk.length() > 0) {
            Bitmap bmp = decodeScaledBitmap(disk, 192);
            if (bmp != null) {
                ICON_CACHE.put(iconUrl, bmp);
                return bmp;
            }
        }

        HttpURLConnection conn = null;
        try {
            conn = openWithRedirects(iconUrl, 6000, 10000);
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;
            byte[] bytes;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > (4 << 20)) return null;
                    bos.write(buf, 0, n);
                }
                bytes = bos.toByteArray();
            }
            if (bytes.length == 0) return null;
            try (OutputStream out = new FileOutputStream(disk)) {
                out.write(bytes);
            } catch (IOException ignored) { }
            Bitmap bmp = decodeScaledBitmap(disk, 192);
            if (bmp != null) {
                ICON_CACHE.put(iconUrl, bmp);
            }
            return bmp;
        } catch (IOException ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Bitmap decodeScaledBitmap(File f, int maxPx) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while ((bounds.outWidth / sample) > maxPx * 2 || (bounds.outHeight / sample) > maxPx * 2) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        return BitmapFactory.decodeFile(f.getPath(), opts);
    }

    public static IpaInstaller.InstallResult downloadAndInstall(
            Context c,
            RepoApp app,
            RepoAppVersion ver,
            ProgressCallback progressCb,
            AtomicBoolean cancelFlag) {
        if (app == null || ver == null || !isHttpUrl(ver.downloadUrl)) {
            return new IpaInstaller.InstallResult(false, "Invalid download URL", null, null);
        }
        Bitmap cachedIcon = !app.iconUrl.isEmpty() ? ICON_CACHE.get(app.iconUrl) : null;
        if (cachedIcon == null && isHttpUrl(app.iconUrl)) {
            File diskIcon = new File(iconCacheDir(c), sha256(app.iconUrl) + ".img");
            if (diskIcon.isFile() && diskIcon.length() > 0) {
                cachedIcon = decodeScaledBitmap(diskIcon, 192);
                if (cachedIcon != null) ICON_CACHE.put(app.iconUrl, cachedIcon);
            }
        }
        String taskId = InstallProgressStore.begin(app.name, app.bundleId, cachedIcon, InstallPhase.DOWNLOADING);
        File dlDir = new File(c.getCacheDir(), "repo-downloads");
        if (!dlDir.isDirectory() && !dlDir.mkdirs()) {
            InstallProgressStore.fail(taskId);
            return new IpaInstaller.InstallResult(false, "Cannot create download cache", null, null);
        }
        String safeName = app.name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safeName.isEmpty()) safeName = "app";
        File tmpFile = new File(dlDir, safeName + "-" + UUID.randomUUID() + ".ipa");
        HttpURLConnection conn = null;
        try {
            conn = openWithRedirects(ver.downloadUrl, 10000, 30000);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                InstallProgressStore.fail(taskId);
                return new IpaInstaller.InstallResult(false, "HTTP " + code, app.bundleId, app.name);
            }
            long total = conn.getContentLengthLong();
            if (total <= 0) total = ver.size;
            long done = 0L;
            long lastNotify = 0L;
            if (progressCb != null) progressCb.onProgress(0L, total);

            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
                 OutputStream out = new FileOutputStream(tmpFile)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (cancelFlag != null && cancelFlag.get()) {
                        InstallProgressStore.fail(taskId);
                        return new IpaInstaller.InstallResult(false, c.getString(R.string.repo_download_cancelled), app.bundleId, app.name);
                    }
                    out.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastNotify >= 100 || (total > 0 && done >= total)) {
                        lastNotify = now;
                        if (progressCb != null) progressCb.onProgress(done, total);
                        float dlFrac = total > 0
                                ? Math.min(1f, (float) done / total)
                                : (0.85f * (1f - (float) Math.exp(-done / (32f * 1024f * 1024f))));
                        InstallProgressStore.updateProgress(taskId, InstallPhase.DOWNLOADING, 0.70f * dlFrac);
                    }
                }
            }
            if (progressCb != null) progressCb.onProgress(done, total > 0 ? total : done);
            InstallProgressStore.updateProgress(taskId, InstallPhase.DOWNLOADING, 0.70f);
            return IpaInstaller.installFile(c, tmpFile, safeName + ".ipa", taskId, 0.70f, 0.92f);
        } catch (IOException | RuntimeException e) {
            InstallProgressStore.fail(taskId);
            Log.e(TAG, "Repo download/install failed for " + app.bundleId, e);
            return new IpaInstaller.InstallResult(
                    false, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(),
                    app.bundleId, app.name);
        } finally {
            if (conn != null) conn.disconnect();
            tmpFile.delete();
        }
    }

    public static boolean isNewerVersion(String remote, String installed) {
        if (remote == null || installed == null) return false;
        String r = stripVersionPrefix(remote);
        String i = stripVersionPrefix(installed);
        if (r.isEmpty() || i.isEmpty() || r.equalsIgnoreCase(i)) return false;

        String[] rParts = r.split("\\.");
        String[] iParts = i.split("\\.");
        int max = Math.max(rParts.length, iParts.length);
        for (int idx = 0; idx < max; idx++) {
            int rv = idx < rParts.length ? leadingInt(rParts[idx]) : 0;
            int iv = idx < iParts.length ? leadingInt(iParts[idx]) : 0;
            if (rv != iv) return rv > iv;
        }
        return false;
    }

    private static String stripVersionPrefix(String raw) {
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1).trim();
        return s;
    }

    private static int leadingInt(String seg) {
        int val = 0;
        for (int i = 0; i < seg.length(); i++) {
            char ch = seg.charAt(i);
            if (ch < '0' || ch > '9') break;
            val = val * 10 + (ch - '0');
        }
        return val;
    }

    private static String httpGetString(String urlStr, int connectMs, int readMs) throws IOException {
        HttpURLConnection conn = openWithRedirects(urlStr, connectMs, readMs);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 32768)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[32768];
                int total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > (16 << 20)) throw new IOException("Repo JSON too large");
                    bos.write(buf, 0, n);
                }
                return new String(bos.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String initialUrl, int connectMs, int readMs)
            throws IOException {
        String current = initialUrl;
        for (int hop = 0; hop < 5; hop++) {
            URL url = new URL(current);
            String proto = url.getProtocol().toLowerCase(Locale.ROOT);
            if (!"http".equals(proto) && !"https".equals(proto)) {
                throw new IOException("Unsupported URL scheme: " + proto);
            }
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestProperty("User-Agent", "IpaBox/1.0");
            conn.setRequestProperty("Accept", "*/*");
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Redirect without Location");
                current = new URL(url, loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
