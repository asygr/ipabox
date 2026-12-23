// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

/**
 * Remaps Android sensor vectors and attitude quaternions from the device's natural sensor
 * frame (Surface.ROTATION_0) into the current display's coordinate frame (x right, y up,
 * z out of the screen).
 */
final class MotionAxes {
    static final int ROTATION_0 = 0, ROTATION_90 = 1, ROTATION_180 = 2, ROTATION_270 = 3;
    private static final float INV_SQRT2 = 0.70710678f;

    // Where gravity is in the screen's plane for portrait, upside down, landscape left, right.
    private static final double[] ANGLES = {0, 0, 180, -90, 90};

    private MotionAxes() { }

    /** Screen-frame X component from natural sensor (x, y) at {@code rotation} (Surface.ROTATION_*). */
    static float remapX(int rotation, float x, float y) {
        switch (rotation) {
            case ROTATION_90:  return -y;
            case ROTATION_180: return -x;
            case ROTATION_270: return y;
            default:           return x;
        }
    }

    /** Screen-frame Y component from natural sensor (x, y) at {@code rotation} (Surface.ROTATION_*). */
    static float remapY(int rotation, float x, float y) {
        switch (rotation) {
            case ROTATION_90:  return x;
            case ROTATION_180: return -y;
            case ROTATION_270: return -x;
            default:           return y;
        }
    }

    /**
     * Returns true for an exact identity attitude quaternion [w=±1, x=0, y=0, z=0].
     * Qualcomm SEE HALs can emit (0, 0, 0, 1) as the first Game Rotation Vector sample
     * right after cold-start activation before sensor fusion initializes.
     */
    static boolean isExactIdentityQuaternion(float[] q) {
        return q != null && q.length >= 4
                && Math.abs(q[0]) == 1.0f && q[1] == 0.0f && q[2] == 0.0f && q[3] == 0.0f;
    }

    /**
     * Remaps a unit attitude quaternion {@code q} (Android's [w, x, y, z] order) into
     * screen-frame attitude {@code out} ([x, y, z, w] order, matching CMQuaternion).
     */
    static void remapQuaternion(int rotation, float[] q, float[] out) {
        float w = q[0], x = q[1], y = q[2], z = q[3];
        switch (rotation) {
            case ROTATION_90:
                out[0] = (x - y) * INV_SQRT2;
                out[1] = (y + x) * INV_SQRT2;
                out[2] = (z - w) * INV_SQRT2;
                out[3] = (w + z) * INV_SQRT2;
                break;
            case ROTATION_180:
                out[0] = y;
                out[1] = -x;
                out[2] = w;
                out[3] = -z;
                break;
            case ROTATION_270:
                out[0] = (x + y) * INV_SQRT2;
                out[1] = (y - x) * INV_SQRT2;
                out[2] = (z + w) * INV_SQRT2;
                out[3] = (w - z) * INV_SQRT2;
                break;
            default:
                out[0] = x;
                out[1] = y;
                out[2] = z;
                out[3] = w;
                break;
        }
    }

    /**
     * UIDeviceOrientation (1 portrait, 2 upside down, 3 landscape left, 4 landscape right,
     * 5 face up, 6 face down) from Android accelerometer reading {@code v} and display
     * {@code rotation}, with 60 deg hysteresis from {@code held}.
     */
    static int fromGravity(float[] v, float gEarth, int rotation, int held) {
        float sx = remapX(rotation, v[0], v[1]);
        float sy = remapY(rotation, v[0], v[1]);
        float x = -sx / gEarth, y = -sy / gEarth, z = -v[2] / gEarth;
        float g = (float) Math.sqrt(x * x + y * y + z * z);
        if (g < 0.8f || g > 1.2f) return held;
        int now = held;
        if (Math.hypot(x, y) > 0.5f * g) {
            double angle = Math.toDegrees(Math.atan2(x, -y));
            if (held < 1 || held > 4 || distance(angle, ANGLES[held]) > 60) {
                now = 1;
                for (int o = 2; o <= 4; ++o)
                    if (distance(angle, ANGLES[o]) < distance(angle, ANGLES[now])) now = o;
            }
        } else if (Math.abs(z) > 0.9f * g) {
            now = z < 0 ? 5 : 6;
        }
        return now;
    }

    private static double distance(double a, double b) {
        double d = Math.abs(a - b) % 360;
        return d > 180 ? 360 - d : d;
    }

    static float filterSpeed(boolean hasSpeed, float speedMetersPerSec) {
        if (!hasSpeed || !(speedMetersPerSec >= 0f) || !Float.isFinite(speedMetersPerSec)) return -1f;
        return speedMetersPerSec;
    }

    static float filterCourse(boolean hasBearing, float bearingDeg, boolean hasSpeed, float speedMetersPerSec) {
        if (!hasBearing || !hasSpeed || !(speedMetersPerSec >= 1.0f) || !Float.isFinite(bearingDeg)) {
            return -1f;
        }
        float c = bearingDeg % 360f;
        return c < 0f ? c + 360f : (c >= 360f ? 0f : c);
    }
}
