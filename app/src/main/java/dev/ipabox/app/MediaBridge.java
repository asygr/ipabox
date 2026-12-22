// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bridges guest iOS MediaRemote NowPlaying metadata and remote playback commands with Android's
 * system MediaSession, lock-screen controls, notification shade, and Bluetooth media keys.
 */
final class MediaBridge {
    private static final String TAG = "IpaBoxMedia";
    private static final String NOW_PLAYING_FILE = ".now-playing.json";
    private static final String CHANNEL_MEDIA = "ipabox_media_playback";
    private static final int MEDIA_NOTIFICATION_ID = 4;
    private static final int MAX_ARTWORK_DIM = 512;
    private static final long POLL_INTERVAL_MS = 2000L;
    private static final long DIAG_DELAY_MS = 1500L;
    private static final int DIAG_DAEMON_TAIL_BYTES = 8192;

    static final class NowPlayingState {
        static final NowPlayingState INACTIVE = new NowPlayingState(
                false, false, "", "", "", "", "", 0L, 0L, 0f, 0L, "");

        final boolean active;
        final boolean playing;
        final String title;
        final String artist;
        final String album;
        final String appName;
        final String bundleId;
        final long durationMs;
        final long elapsedMs;
        final float rate;
        final long updatedWallMs;
        final String artHash;

        NowPlayingState(boolean active, boolean playing, String title, String artist, String album,
                        String appName, String bundleId, long durationMs, long elapsedMs,
                        float rate, long updatedWallMs, String artHash) {
            this.active = active;
            this.playing = playing;
            this.title = title != null ? title : "";
            this.artist = artist != null ? artist : "";
            this.album = album != null ? album : "";
            this.appName = appName != null ? appName : "";
            this.bundleId = bundleId != null ? bundleId : "";
            this.durationMs = Math.max(0L, durationMs);
            this.elapsedMs = Math.max(0L, elapsedMs);
            this.rate = Math.max(0f, rate);
            this.updatedWallMs = updatedWallMs;
            this.artHash = artHash != null ? artHash : "";
        }

        boolean hasTrack() {
            return active && !title.isEmpty();
        }

        String subtitle() {
            if (!artist.isEmpty() && !album.isEmpty()) return artist + " · " + album;
            if (!artist.isEmpty()) return artist;
            if (!album.isEmpty()) return album;
            return appName;
        }

        long estimatedPositionMs(long nowWallMs) {
            long pos = elapsedMs;
            if (playing && rate > 0f && updatedWallMs > 0L && nowWallMs > updatedWallMs) {
                pos += Math.round((nowWallMs - updatedWallMs) * rate);
            }
            if (pos < 0L) pos = 0L;
            if (durationMs > 0L && pos > durationMs) pos = durationMs;
            return pos;
        }

        NowPlayingState withPlaying(boolean nowPlaying, long nowWallMs) {
            long pos = estimatedPositionMs(nowWallMs);
            return new NowPlayingState(active, nowPlaying, title, artist, album, appName, bundleId,
                    durationMs, pos, nowPlaying ? 1f : 0f, nowWallMs, artHash);
        }

        NowPlayingState withPosition(long posMs, long nowWallMs) {
            long clamped = Math.max(0L, durationMs > 0L ? Math.min(posMs, durationMs) : posMs);
            return new NowPlayingState(active, playing, title, artist, album, appName, bundleId,
                    durationMs, clamped, rate, nowWallMs, artHash);
        }

        /** Zero-dependency JSON parser so parsing works identically on Android and host JVM tests. */
        static NowPlayingState parse(String json) {
            if (json == null || json.isEmpty()) return INACTIVE;
            int start = json.indexOf('{');
            int end = json.lastIndexOf('}');
            if (start < 0 || end <= start) return INACTIVE;
            Boolean active = jsonBoolean(json, "active");
            if (active == null || !active) return INACTIVE;
            String title = jsonString(json, "title");
            if (title == null || title.isEmpty()) return INACTIVE;
            boolean playing = Boolean.TRUE.equals(jsonBoolean(json, "playing"));
            String artist = jsonString(json, "artist");
            String album = jsonString(json, "album");
            String app = jsonString(json, "app");
            String bundle = jsonString(json, "bundle");
            long durationMs = jsonLong(json, "durationMs", 0L);
            long elapsedMs = jsonLong(json, "elapsedMs", 0L);
            float rate = jsonFloat(json, "rate", playing ? 1f : 0f);
            long updatedMs = jsonLong(json, "updatedMs", 0L);
            String artHash = jsonString(json, "artHash");
            return new NowPlayingState(true, playing, title, artist, album, app, bundle,
                    durationMs, elapsedMs, rate, updatedMs, artHash);
        }

        private static int findValueStart(String json, String key) {
            String needle = "\"" + key + "\"";
            int idx = 0;
            while (idx < json.length()) {
                int pos = json.indexOf(needle, idx);
                if (pos < 0) return -1;
                int after = pos + needle.length();
                while (after < json.length() && Character.isWhitespace(json.charAt(after))) after++;
                if (after < json.length() && json.charAt(after) == ':') {
                    after++;
                    while (after < json.length() && Character.isWhitespace(json.charAt(after))) after++;
                    return after;
                }
                idx = after;
            }
            return -1;
        }

        private static Boolean jsonBoolean(String json, String key) {
            int i = findValueStart(json, key);
            if (i < 0) return null;
            if (json.startsWith("true", i)) return Boolean.TRUE;
            if (json.startsWith("false", i)) return Boolean.FALSE;
            return null;
        }

        private static String jsonString(String json, String key) {
            int i = findValueStart(json, key);
            if (i < 0 || i >= json.length() || json.charAt(i) != '"') return null;
            StringBuilder sb = new StringBuilder();
            i++;
            while (i < json.length()) {
                char c = json.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\' && i < json.length()) {
                    char esc = json.charAt(i++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (i + 4 <= json.length()) {
                                String hex = json.substring(i, i + 4);
                                try {
                                    sb.append((char) Integer.parseInt(hex, 16));
                                    i += 4;
                                } catch (NumberFormatException ignored) { }
                            }
                            break;
                        default: sb.append(esc); break;
                    }
                } else {
                    sb.append(c);
                }
            }
            return null;
        }

        private static long jsonLong(String json, String key, long fallback) {
            String raw = jsonToken(json, key);
            if (raw == null || raw.isEmpty()) return fallback;
            try {
                if (raw.indexOf('.') >= 0 || raw.indexOf('e') >= 0 || raw.indexOf('E') >= 0) {
                    return Math.round(Double.parseDouble(raw));
                }
                return Long.parseLong(raw);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }

        private static float jsonFloat(String json, String key, float fallback) {
            String raw = jsonToken(json, key);
            if (raw == null || raw.isEmpty()) return fallback;
            try {
                return Float.parseFloat(raw);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }

        private static String jsonToken(String json, String key) {
            int i = findValueStart(json, key);
            if (i < 0 || i >= json.length()) return null;
            int j = i;
            while (j < json.length()) {
                char c = json.charAt(j);
                if (c == ',' || c == '}' || c == ']' || Character.isWhitespace(c)) break;
                j++;
            }
            return json.substring(i, j);
        }
    }

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "media-bridge");
        t.setDaemon(true);
        return t;
    });

    private static Context appContext;
    private static FileObserver observer;
    private static MediaSession session;
    private static volatile MediaSession.Token liveToken;
    private static volatile NowPlayingState nowPlaying = NowPlayingState.INACTIVE;
    private static volatile boolean audioStreamActive;
    private static volatile long audioActiveSinceMs;
    private static volatile boolean diagLogged;
    private static volatile long lastJsonMtime = -1L;
    private static volatile long lastJsonSize = -1L;
    private static volatile String cachedArtHash = "";
    private static volatile Bitmap cachedArtwork;

    private static final Runnable POLL_RUNNABLE = new Runnable() {
        @Override
        public void run() {
            final Context app = appContext;
            if (!audioStreamActive || app == null) return;
            IO.execute(() -> {
                File f = new File(ContainerBridge.controlDir(app), NOW_PLAYING_FILE);
                long mtime = f.isFile() ? f.lastModified() : -1L;
                long size = f.isFile() ? f.length() : -1L;
                if (mtime != lastJsonMtime || size != lastJsonSize || !nowPlaying.hasTrack()) {
                    scheduleRefresh(app);
                }
            });
            MAIN.removeCallbacks(this);
            if (audioStreamActive) {
                MAIN.postDelayed(this, POLL_INTERVAL_MS);
            }
        }
    };

    private MediaBridge() { }

    static MediaSession.Token sessionToken() {
        return liveToken;
    }

    static NowPlayingState currentNowPlaying() {
        return nowPlaying;
    }

    static Bitmap currentArtwork() {
        return cachedArtwork;
    }

    @SuppressWarnings("deprecation")
    static void start(Context c) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        synchronized (LOCK) {
            appContext = app;
            if (observer == null) {
                File dir = ContainerBridge.controlDir(app);
                dir.mkdirs();
                observer = new FileObserver(dir.getPath(),
                        FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.DELETE) {
                    @Override
                    public void onEvent(int event, String path) {
                        if (NOW_PLAYING_FILE.equals(path)) {
                            scheduleRefresh(app);
                        }
                    }
                };
                observer.startWatching();
            }
        }
        scheduleRefresh(app);
    }

    static void stop(Context c) {
        final Context app = c != null ? c.getApplicationContext() : appContext;
        synchronized (LOCK) {
            if (observer != null) {
                observer.stopWatching();
                observer = null;
            }
            audioStreamActive = false;
            audioActiveSinceMs = 0L;
            diagLogged = false;
            lastJsonMtime = -1L;
            lastJsonSize = -1L;
            nowPlaying = NowPlayingState.INACTIVE;
            cachedArtHash = "";
            cachedArtwork = null;
        }
        MAIN.removeCallbacks(POLL_RUNNABLE);
        MAIN.post(() -> {
            releaseSession();
            if (app != null) {
                cancelStandaloneNotification(app);
                ContainerKeepAliveService.onMediaStateChanged(app, null);
            }
        });
    }

    static void onAudioStreamActive(Context c, boolean active) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        start(app);
        boolean wasActive = audioStreamActive;
        audioStreamActive = active;
        if (active) {
            if (!wasActive) {
                audioActiveSinceMs = System.currentTimeMillis();
                diagLogged = false;
            }
            MAIN.removeCallbacks(POLL_RUNNABLE);
            MAIN.postDelayed(POLL_RUNNABLE, POLL_INTERVAL_MS);
        } else {
            audioActiveSinceMs = 0L;
            diagLogged = false;
            MAIN.removeCallbacks(POLL_RUNNABLE);
        }
        MAIN.post(() -> syncPresentation(app));
        if (ContainerBridge.hasDirectLaunchDaemon(app)) {
            IO.execute(() -> ContainerBridge.requestMediaRefresh(app));
        }
    }

    static void handleControlAction(Context c, String action) {
        if (c == null || action == null || action.isEmpty()) return;
        final Context app = c.getApplicationContext();
        start(app);
        NowPlayingState cur = nowPlaying;
        long nowWall = System.currentTimeMillis();
        final String daemonCmd;
        final int hidUsage;
        switch (action) {
            case "play":
                daemonCmd = "play";
                hidUsage = PanelLink.USAGE_PLAY_PAUSE;
                if (cur.hasTrack()) nowPlaying = cur.withPlaying(true, nowWall);
                ensureAudioLinkForPlay(app);
                break;
            case "pause":
                daemonCmd = "pause";
                hidUsage = PanelLink.USAGE_PLAY_PAUSE;
                if (cur.hasTrack()) nowPlaying = cur.withPlaying(false, nowWall);
                break;
            case "play_pause":
            case "toggle": {
                boolean wantPlay = !cur.playing;
                daemonCmd = cur.hasTrack() ? (wantPlay ? "play" : "pause") : "toggle";
                hidUsage = PanelLink.USAGE_PLAY_PAUSE;
                if (cur.hasTrack()) nowPlaying = cur.withPlaying(wantPlay, nowWall);
                if (wantPlay) ensureAudioLinkForPlay(app);
                break;
            }
            case "next":
                daemonCmd = "next";
                hidUsage = PanelLink.USAGE_NEXT_TRACK;
                break;
            case "prev":
            case "previous":
                daemonCmd = "prev";
                hidUsage = PanelLink.USAGE_PREV_TRACK;
                break;
            case "stop":
                daemonCmd = "stop";
                hidUsage = PanelLink.USAGE_PLAY_PAUSE;
                if (cur.hasTrack()) nowPlaying = cur.withPlaying(false, nowWall);
                break;
            default:
                return;
        }
        MAIN.post(() -> syncPresentation(app));
        IO.execute(() -> {
            boolean sent = false;
            if (ContainerBridge.hasDirectLaunchDaemon(app)) {
                sent = ContainerBridge.requestMediaCommand(app, daemonCmd);
            }
            if (!sent) {
                PanelLink.sendMediaKeyToGuest(app, hidUsage);
            }
        });
    }

    static void handleSeek(Context c, long positionMs) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        long target = Math.max(0L, positionMs);
        NowPlayingState cur = nowPlaying;
        if (cur.hasTrack()) {
            nowPlaying = cur.withPosition(target, System.currentTimeMillis());
            MAIN.post(() -> syncPresentation(app));
        }
        IO.execute(() -> {
            if (ContainerBridge.hasDirectLaunchDaemon(app)) {
                ContainerBridge.requestMediaSeek(app, target);
            }
        });
    }

    private static void ensureAudioLinkForPlay(Context app) {
        if (Kernel.isRunning(app) && ContainerSettings.isBackgroundAudioEnabled(app)) {
            File sock = AudioLink.socketPath(app);
            AudioLink.obtain(app, sock, Kernel.generation()).start(sock);
        }
    }

    private static void scheduleRefresh(Context app) {
        IO.execute(() -> {
            File jsonFile = new File(ContainerBridge.controlDir(app), NOW_PLAYING_FILE);
            lastJsonMtime = jsonFile.isFile() ? jsonFile.lastModified() : -1L;
            lastJsonSize = jsonFile.isFile() ? jsonFile.length() : -1L;
            String json = ContainerBridge.readNowPlayingJson(app);
            NowPlayingState parsed = NowPlayingState.parse(json);
            Bitmap art = decodeArtworkIfChanged(app, parsed);
            NowPlayingState prev;
            synchronized (LOCK) {
                prev = nowPlaying;
                nowPlaying = parsed;
                cachedArtwork = art;
            }
            if (parsed.hasTrack()) {
                diagLogged = false;
            } else if (audioStreamActive && !diagLogged
                    && System.currentTimeMillis() - audioActiveSinceMs >= DIAG_DELAY_MS) {
                diagLogged = true;
                String jsonDesc;
                if (!jsonFile.isFile()) {
                    jsonDesc = "missing";
                } else if (json == null || json.isEmpty()) {
                    jsonDesc = "empty";
                } else {
                    String flat = json.replace('\r', ' ').replace('\n', ' ').trim();
                    jsonDesc = flat.length() > 160 ? flat.substring(0, 160) : flat;
                }
                String daemonTail = readDaemonMediaTail(app);
                Log.i(TAG, "diag no-track: json=[" + jsonDesc + "] daemon=[" + daemonTail + "]");
            }
            if (prev.active != parsed.active
                    || prev.playing != parsed.playing
                    || !prev.title.equals(parsed.title)) {
                Log.i(TAG, "now-playing: active=" + parsed.active
                        + " playing=" + parsed.playing
                        + " title=" + parsed.title
                        + " artist=" + parsed.artist
                        + " dur=" + parsed.durationMs);
            }
            MAIN.post(() -> syncPresentation(app));
        });
    }

    private static String readDaemonMediaTail(Context app) {
        File logFile = new File(ContainerBridge.controlDir(app), ".daemon.log");
        if (!logFile.isFile() || logFile.length() == 0) return "missing";
        try (RandomAccessFile raf = new RandomAccessFile(logFile, "r")) {
            long len = raf.length();
            long start = Math.max(0L, len - DIAG_DAEMON_TAIL_BYTES);
            int count = (int) Math.min(DIAG_DAEMON_TAIL_BYTES, len - start);
            byte[] buf = new byte[count];
            raf.seek(start);
            raf.readFully(buf);
            String text = new String(buf, StandardCharsets.UTF_8);
            String[] lines = text.split("\n");
            List<String> matched = new ArrayList<>();
            for (String raw : lines) {
                String line = raw.trim();
                if (line.contains("MediaRemote") || line.contains("media ")) {
                    matched.add(line);
                }
            }
            if (matched.isEmpty()) return "none";
            int from = Math.max(0, matched.size() - 3);
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < matched.size(); i++) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(matched.get(i));
            }
            return sb.toString();
        } catch (IOException | RuntimeException e) {
            return "err:" + e.getMessage();
        }
    }

    private static Bitmap decodeArtworkIfChanged(Context app, NowPlayingState state) {
        if (!state.hasTrack() || state.artHash.isEmpty()) {
            cachedArtHash = "";
            return null;
        }
        if (state.artHash.equals(cachedArtHash)) {
            return cachedArtwork;
        }
        File artFile = ContainerBridge.nowPlayingArtFile(app);
        if (!artFile.isFile() || artFile.length() == 0) {
            cachedArtHash = "";
            return null;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(artFile.getPath(), bounds);
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxDim / sample > MAX_ARTWORK_DIM) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(artFile.getPath(), opts);
            cachedArtHash = bmp != null ? state.artHash : "";
            return bmp;
        } catch (RuntimeException e) {
            Log.w(TAG, "artwork decode failed", e);
            return null;
        }
    }

    private static PendingIntent sessionActivityIntent(Context app, NowPlayingState state) {
        Intent launch = (state != null && state.hasTrack() && !state.bundleId.isEmpty())
                ? ContainerActivity.launchIntent(app, state.bundleId, state.appName)
                : new Intent(app, LauncherActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(
                app, 40, launch, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent mediaButtonIntent(Context app) {
        Intent mbr = new Intent(Intent.ACTION_MEDIA_BUTTON)
                .setComponent(new ComponentName(app, MediaButtonReceiver.class));
        int flags = Build.VERSION.SDK_INT >= 31
                ? (PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
                : PendingIntent.FLAG_UPDATE_CURRENT;
        return PendingIntent.getBroadcast(app, 44, mbr, flags);
    }

    @SuppressWarnings("deprecation")
    private static MediaSession ensureSessionLocked(Context app) {
        if (session != null) return session;
        MediaSession created = new MediaSession(app, "IpaBoxAudio");
        created.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        created.setPlaybackToLocal(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        created.setMediaButtonReceiver(mediaButtonIntent(app));
        created.setSessionActivity(sessionActivityIntent(app, nowPlaying));
        created.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                handleControlAction(app, "play");
            }

            @Override
            public void onPause() {
                handleControlAction(app, "pause");
            }

            @Override
            public void onSkipToNext() {
                handleControlAction(app, "next");
            }

            @Override
            public void onSkipToPrevious() {
                handleControlAction(app, "prev");
            }

            @Override
            public void onSeekTo(long pos) {
                handleSeek(app, pos);
            }

            @Override
            public void onStop() {
                handleControlAction(app, "stop");
            }
        });
        session = created;
        liveToken = created.getSessionToken();
        return created;
    }

    private static void releaseSession() {
        MediaSession s = session;
        session = null;
        liveToken = null;
        if (s != null) {
            try {
                s.setPlaybackState(new PlaybackState.Builder()
                        .setState(PlaybackState.STATE_STOPPED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                        .build());
                s.setActive(false);
                s.release();
            } catch (RuntimeException ignored) { }
        }
    }

    private static void syncPresentation(Context app) {
        NowPlayingState state = nowPlaying;
        boolean hasTrack = state.hasTrack();
        boolean keepActive = hasTrack || audioStreamActive;
        if (!keepActive) {
            MediaSession s = session;
            if (s != null) {
                try {
                    s.setPlaybackState(new PlaybackState.Builder()
                            .setState(PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                            .build());
                    s.setActive(false);
                } catch (RuntimeException ignored) { }
            }
            liveToken = null;
            cancelStandaloneNotification(app);
            ContainerKeepAliveService.onMediaStateChanged(app, null);
            return;
        }

        try {
            MediaSession s = ensureSessionLocked(app);
            liveToken = s.getSessionToken();
            MediaMetadata.Builder meta = new MediaMetadata.Builder();
            PlaybackState.Builder pb = new PlaybackState.Builder();
            long actions = PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_STOP;
            if (hasTrack) {
                meta.putString(MediaMetadata.METADATA_KEY_TITLE, state.title);
                meta.putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, state.title);
                if (!state.artist.isEmpty()) {
                    meta.putString(MediaMetadata.METADATA_KEY_ARTIST, state.artist);
                    meta.putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, state.artist);
                }
                if (!state.album.isEmpty()) meta.putString(MediaMetadata.METADATA_KEY_ALBUM, state.album);
                String sub = state.subtitle();
                if (!sub.isEmpty()) meta.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sub);
                if (state.durationMs > 0L) {
                    meta.putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs);
                    actions |= PlaybackState.ACTION_SEEK_TO;
                }
                Bitmap art = cachedArtwork;
                if (art != null) {
                    meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
                    meta.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
                }
                long pos = state.estimatedPositionMs(System.currentTimeMillis());
                pb.setState(
                        state.playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        pos,
                        state.playing ? (state.rate > 0f ? state.rate : 1f) : 0f);
            } else {
                meta.putString(MediaMetadata.METADATA_KEY_TITLE, "IpaBox");
                pb.setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f);
            }
            pb.setActions(actions);
            s.setSessionActivity(sessionActivityIntent(app, state));
            s.setMetadata(meta.build());
            s.setPlaybackState(pb.build());
            s.setActive(true);
        } catch (RuntimeException e) {
            Log.w(TAG, "media session update failed", e);
        }

        if (ContainerKeepAliveService.isRunning()) {
            cancelStandaloneNotification(app);
            ContainerKeepAliveService.onMediaStateChanged(app, liveToken);
        } else if (hasTrack && liveToken != null) {
            postStandaloneNotification(app, state, liveToken);
        } else {
            cancelStandaloneNotification(app);
        }
    }

    private static void postStandaloneNotification(Context app, NowPlayingState state, MediaSession.Token token) {
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm == null) return;
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_MEDIA,
                    app.getString(R.string.notification_channel_media),
                    NotificationManager.IMPORTANCE_LOW));

            PendingIntent contentIntent = sessionActivityIntent(app, state);

            PendingIntent prevPi = ContainerKeepAliveService.mediaActionIntent(
                    app, ContainerKeepAliveService.ACTION_MEDIA_PREV, 41);
            PendingIntent togglePi = ContainerKeepAliveService.mediaActionIntent(
                    app, ContainerKeepAliveService.ACTION_MEDIA_PLAY_PAUSE, 42);
            PendingIntent nextPi = ContainerKeepAliveService.mediaActionIntent(
                    app, ContainerKeepAliveService.ACTION_MEDIA_NEXT, 43);

            Bitmap art = cachedArtwork;
            Notification.Builder b = new Notification.Builder(app, CHANNEL_MEDIA)
                    .setSmallIcon(R.drawable.ic_stat_ipabox)
                    .setLargeIcon(art != null ? Icon.createWithBitmap(art)
                            : Icon.createWithResource(app, R.mipmap.ic_launcher))
                    .setContentTitle(state.title)
                    .setContentText(state.subtitle())
                    .setOnlyAlertOnce(true)
                    .setOngoing(state.playing)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setCategory(Notification.CATEGORY_TRANSPORT)
                    .setContentIntent(contentIntent)
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(app, R.drawable.ic_media_prev),
                            app.getString(R.string.media_action_previous),
                            prevPi).build())
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(app,
                                    state.playing ? R.drawable.ic_media_pause : R.drawable.ic_media_play),
                            app.getString(state.playing ? R.string.media_action_pause : R.string.media_action_play),
                            togglePi).build())
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(app, R.drawable.ic_media_next),
                            app.getString(R.string.media_action_next),
                            nextPi).build())
                    .setStyle(new Notification.MediaStyle()
                            .setMediaSession(token)
                            .setShowActionsInCompactView(0, 1, 2));
            nm.notify(MEDIA_NOTIFICATION_ID, b.build());
        } catch (RuntimeException e) {
            Log.w(TAG, "standalone media notification failed", e);
        }
    }

    private static void cancelStandaloneNotification(Context app) {
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(MEDIA_NOTIFICATION_ID);
        } catch (RuntimeException ignored) { }
    }
}
