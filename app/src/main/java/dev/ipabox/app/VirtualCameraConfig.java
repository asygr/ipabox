// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Persisted camera pipeline and virtual camera source settings (GPU compat, legacy YUV,
 * static image, or looping video) plus geometry adjustments (rotation, mirror, scale mode).
 */
public final class VirtualCameraConfig {
    public static final int MODE_GPU_COMPAT = 0;
    public static final int MODE_LEGACY_YUV = 1;
    public static final int MODE_VIRTUAL_IMAGE = 2;
    public static final int MODE_VIRTUAL_VIDEO = 3;

    public static final int MIRROR_AUTO = 0;
    public static final int MIRROR_ON = 1;
    public static final int MIRROR_OFF = 2;

    public static final int SCALE_CENTER_CROP = 0;
    public static final int SCALE_FIT_CENTER = 1;

    static final int UNIFIED_WIDTH = 1280;
    static final int UNIFIED_HEIGHT = 960;

    private static final String PREFS = "ipabox_virtual_camera";
    private static final String KEY_MODE = "mode";
    private static final String KEY_IMAGE_PATH = "image_path";
    private static final String KEY_IMAGE_NAME = "image_name";
    private static final String KEY_VIDEO_PATH = "video_path";
    private static final String KEY_VIDEO_NAME = "video_name";
    private static final String KEY_EXTRA_ROTATION = "extra_rotation";
    private static final String KEY_MIRROR = "mirror";
    private static final String KEY_SCALE_MODE = "scale_mode";

    private static final String DIR_NAME = "virtual-camera";
    private static final String IMAGE_FILE_NAME = "virtual_image.bin";
    private static final String VIDEO_FILE_NAME = "virtual_video.mp4";
    private static final long MAX_IMPORT_BYTES = 512L * 1024L * 1024L;

    private VirtualCameraConfig() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int getMode(Context c) {
        int m = prefs(c).getInt(KEY_MODE, MODE_GPU_COMPAT);
        if (m < MODE_GPU_COMPAT || m > MODE_VIRTUAL_VIDEO) return MODE_GPU_COMPAT;
        return m;
    }

    public static void setMode(Context c, int mode) {
        int safe = (mode >= MODE_GPU_COMPAT && mode <= MODE_VIRTUAL_VIDEO) ? mode : MODE_GPU_COMPAT;
        prefs(c).edit().putInt(KEY_MODE, safe).apply();
    }

    public static boolean isVirtualMode(Context c) {
        int m = getMode(c);
        return m == MODE_VIRTUAL_IMAGE || m == MODE_VIRTUAL_VIDEO;
    }

    public static String modeName(Context c) {
        switch (getMode(c)) {
            case MODE_LEGACY_YUV: return "legacy_yuv";
            case MODE_VIRTUAL_IMAGE: return "virtual_image";
            case MODE_VIRTUAL_VIDEO: return "virtual_video";
            default: return "gpu";
        }
    }

    public static int getExtraRotation(Context c) {
        return normalizeRotation(prefs(c).getInt(KEY_EXTRA_ROTATION, 0));
    }

    public static void setExtraRotation(Context c, int degrees) {
        prefs(c).edit().putInt(KEY_EXTRA_ROTATION, normalizeRotation(degrees)).apply();
    }

    public static int getMirror(Context c) {
        int m = prefs(c).getInt(KEY_MIRROR, MIRROR_AUTO);
        if (m < MIRROR_AUTO || m > MIRROR_OFF) return MIRROR_AUTO;
        return m;
    }

    public static void setMirror(Context c, int mirror) {
        int safe = (mirror >= MIRROR_AUTO && mirror <= MIRROR_OFF) ? mirror : MIRROR_AUTO;
        prefs(c).edit().putInt(KEY_MIRROR, safe).apply();
    }

    public static int getScaleMode(Context c) {
        int s = prefs(c).getInt(KEY_SCALE_MODE, SCALE_CENTER_CROP);
        return s == SCALE_FIT_CENTER ? SCALE_FIT_CENTER : SCALE_CENTER_CROP;
    }

    public static void setScaleMode(Context c, int scaleMode) {
        int safe = scaleMode == SCALE_FIT_CENTER ? SCALE_FIT_CENTER : SCALE_CENTER_CROP;
        prefs(c).edit().putInt(KEY_SCALE_MODE, safe).apply();
    }

    public static String getImagePath(Context c) {
        return prefs(c).getString(KEY_IMAGE_PATH, "");
    }

    public static String getImageName(Context c) {
        return prefs(c).getString(KEY_IMAGE_NAME, "");
    }

    public static String getVideoPath(Context c) {
        return prefs(c).getString(KEY_VIDEO_PATH, "");
    }

    public static String getVideoName(Context c) {
        return prefs(c).getString(KEY_VIDEO_NAME, "");
    }

    public static boolean hasMedia(Context c, boolean isVideo) {
        String path = isVideo ? getVideoPath(c) : getImagePath(c);
        if (path == null || path.isEmpty()) return false;
        File f = new File(path);
        return f.isFile() && f.length() > 0;
    }

    public static String importMedia(Context c, Uri uri, boolean isVideo) {
        if (c == null || uri == null) return null;
        File dir = new File(c.getFilesDir(), DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) return null;
        String fileName = isVideo ? VIDEO_FILE_NAME : IMAGE_FILE_NAME;
        File dst = new File(dir, fileName);
        File tmp = new File(dir, fileName + ".tmp");

        ContentResolver cr = c.getContentResolver();
        String displayName = queryDisplayName(cr, uri, isVideo ? "video.mp4" : "image.jpg");
        long total = 0;
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) return null;
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > MAX_IMPORT_BYTES) {
                        throw new IOException("Media file exceeds limit");
                    }
                    out.write(buf, 0, n);
                }
                out.getFD().sync();
            }
            if (total <= 0) {
                tmp.delete();
                return null;
            }
            if (dst.exists() && !dst.delete()) {
                // ignore; renameTo may still overwrite on POSIX
            }
            if (!tmp.renameTo(dst)) {
                tmp.delete();
                return null;
            }
            prefs(c).edit()
                    .putString(isVideo ? KEY_VIDEO_PATH : KEY_IMAGE_PATH, dst.getAbsolutePath())
                    .putString(isVideo ? KEY_VIDEO_NAME : KEY_IMAGE_NAME, displayName)
                    .apply();
            return displayName;
        } catch (IOException | SecurityException e) {
            tmp.delete();
            return null;
        }
    }

    public static void clearMedia(Context c, boolean isVideo) {
        String path = isVideo ? getVideoPath(c) : getImagePath(c);
        if (path != null && !path.isEmpty()) {
            new File(path).delete();
        }
        prefs(c).edit()
                .remove(isVideo ? KEY_VIDEO_PATH : KEY_IMAGE_PATH)
                .remove(isVideo ? KEY_VIDEO_NAME : KEY_IMAGE_NAME)
                .apply();
    }

    private static String queryDisplayName(ContentResolver cr, Uri uri, String fallback) {
        try (Cursor cursor = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name.trim();
            }
        } catch (Exception ignored) { }
        String last = uri.getLastPathSegment();
        if (last != null && !last.trim().isEmpty()) {
            int slash = last.lastIndexOf('/');
            return slash >= 0 ? last.substring(slash + 1) : last;
        }
        return fallback;
    }

    public static int normalizeRotation(int degrees) {
        int r = ((degrees % 360) + 360) % 360;
        if (r == 90 || r == 180 || r == 270) return r;
        return 0;
    }

    /**
     * Detects the clockwise rotation already baked into a SurfaceTexture 4x4 column-major transform
     * matrix {@code m} after accounting for the standard top-down GL flip (`uv.y -> 1 - uv.y`).
     */
    public static int detectStMatrixRotationCw(float[] m) {
        if (m == null || m.length < 16) return 0;
        if (Math.abs(m[1]) > Math.abs(m[0])) {
            return (-m[4] >= 0f) ? 90 : 270;
        }
        return (-m[5] >= 0f) ? 0 : 180;
    }

    /**
     * Returns {@code true} if the top-down SurfaceTexture transform matrix {@code m} contains an odd
     * reflection (producer mirroring, negative determinant of the 2x2 Jacobian
     * {@code J = [[m0, -m4], [m1, -m5]]}).
     */
    public static boolean detectStMatrixMirrored(float[] m) {
        if (m == null || m.length < 16) return false;
        return (m[1] * m[4] - m[0] * m[5]) < 0f;
    }

    /**
     * Computes a column-major 2x2 sampling matrix {@code A = J^T * T} (for GLSL
     * {@code uniform mat2 uSampleMat}) such that the SurfaceTexture Jacobian
     * {@code J = [[m0, -m4], [m1, -m5]]} composed with {@code A} yields the exact unmirrored
     * inverse clockwise rotation {@code T(desiredRotDeg)}, cancelling both producer-baked rotation
     * and any producer mirroring. Passing {@code stMatrix = null} yields {@code T(desiredRotDeg)}
     * for 2D texture rendering.
     */
    public static float[] computeOesSampleMatrix(int desiredRotDeg, float[] stMatrix) {
        float j00, j01, j10, j11;
        if (stMatrix == null || stMatrix.length < 16) {
            j00 = 1f;
            j01 = 0f;
            j10 = 0f;
            j11 = 1f;
        } else if (Math.abs(stMatrix[1]) > Math.abs(stMatrix[0])) {
            j00 = 0f;
            j10 = stMatrix[1] >= 0f ? 1f : -1f;
            j01 = -stMatrix[4] >= 0f ? 1f : -1f;
            j11 = 0f;
        } else {
            j00 = stMatrix[0] >= 0f ? 1f : -1f;
            j10 = 0f;
            j01 = 0f;
            j11 = -stMatrix[5] >= 0f ? 1f : -1f;
        }

        float t00, t01, t10, t11;
        switch (normalizeRotation(desiredRotDeg)) {
            case 90:
                t00 = 0f;  t01 = 1f;
                t10 = -1f; t11 = 0f;
                break;
            case 180:
                t00 = -1f; t01 = 0f;
                t10 = 0f;  t11 = -1f;
                break;
            case 270:
                t00 = 0f;  t01 = -1f;
                t10 = 1f;  t11 = 0f;
                break;
            default:
                t00 = 1f;  t01 = 0f;
                t10 = 0f;  t11 = 1f;
                break;
        }

        float a00 = j00 * t00 + j10 * t10;
        float a01 = j00 * t01 + j10 * t11;
        float a10 = j01 * t00 + j11 * t10;
        float a11 = j01 * t01 + j11 * t11;
        return new float[]{a00, a10, a01, a11};
    }

    public static int rgbToVideoY(float r, float g, float b) {
        float y = (0.299f * r + 0.587f * g + 0.114f * b) * (219f / 255f) + (16f / 255f);
        return Math.round(Math.max(16f / 255f, Math.min(235f / 255f, y)) * 255f);
    }

    public static int rgbToVideoU(float r, float g, float b) {
        float u = (-0.168736f * r - 0.331264f * g + 0.5f * b) * (224f / 255f) + (128f / 255f);
        return Math.round(Math.max(16f / 255f, Math.min(240f / 255f, u)) * 255f);
    }

    public static int rgbToVideoV(float r, float g, float b) {
        float v = (0.5f * r - 0.418688f * g - 0.081312f * b) * (224f / 255f) + (128f / 255f);
        return Math.round(Math.max(16f / 255f, Math.min(240f / 255f, v)) * 255f);
    }

    /**
     * Computes UV scale factors `(scaleX, scaleY)` applied in output normalized space before inverse
     * rotation so the source `(srcW x srcH)` rotated clockwise by `totalRotDeg` maps onto
     * `(outW x outH)` without aspect distortion.
     */
    public static float[] computeSourceAspectScale(
            int srcW, int srcH, int outW, int outH, int totalRotDeg, int scaleMode) {
        if (srcW <= 0 || srcH <= 0 || outW <= 0 || outH <= 0) {
            return new float[]{1f, 1f};
        }
        int rot = normalizeRotation(totalRotDeg);
        float effW = (rot == 90 || rot == 270) ? srcH : srcW;
        float effH = (rot == 90 || rot == 270) ? srcW : srcH;
        float srcAspect = effW / effH;
        float outAspect = (float) outW / (float) outH;
        if (Math.abs(srcAspect - outAspect) < 1e-4f) {
            return new float[]{1f, 1f};
        }
        if (scaleMode == SCALE_FIT_CENTER) {
            if (srcAspect > outAspect) {
                return new float[]{1f, srcAspect / outAspect};
            } else {
                return new float[]{outAspect / srcAspect, 1f};
            }
        } else {
            if (srcAspect > outAspect) {
                return new float[]{outAspect / srcAspect, 1f};
            } else {
                return new float[]{1f, srcAspect / outAspect};
            }
        }
    }
}
