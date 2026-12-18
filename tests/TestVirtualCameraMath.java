// SPDX-License-Identifier: GPL-3.0-or-later

import dev.ipabox.app.VirtualCameraConfig;

public final class TestVirtualCameraMath {
    public static void main(String[] args) {
        testNormalizeRotation();
        testExactAspectMatch();
        testLandscapeIntoLandscapeCropAndFit();
        testPortraitRotatedIntoLandscapeCropAndFit();
        testSquareRotatedIntoLandscapeCropAndFit();
        testInvalidDimensions();
        testDetectStMatrixRotationCw();
        testAsymmetricDihedralCompensation();
        testStMatrixEndToEndCompensatedAspect();
        testBt601VideoRange420v();
        System.out.println("PASS: TestVirtualCameraMath (rotation + aspect crop/fit + stMatrix + 420v)");
    }

    private static void testNormalizeRotation() {
        assertEq(0, VirtualCameraConfig.normalizeRotation(0), "rot 0");
        assertEq(90, VirtualCameraConfig.normalizeRotation(90), "rot 90");
        assertEq(180, VirtualCameraConfig.normalizeRotation(180), "rot 180");
        assertEq(270, VirtualCameraConfig.normalizeRotation(270), "rot 270");
        assertEq(0, VirtualCameraConfig.normalizeRotation(360), "rot 360");
        assertEq(270, VirtualCameraConfig.normalizeRotation(-90), "rot -90");
        assertEq(90, VirtualCameraConfig.normalizeRotation(450), "rot 450");
        assertEq(0, VirtualCameraConfig.normalizeRotation(45), "rot non-cardinal");
    }

    private static void testExactAspectMatch() {
        float[] crop = VirtualCameraConfig.computeSourceAspectScale(
                1600, 1200, 1280, 960, 0, VirtualCameraConfig.SCALE_CENTER_CROP);
        assertNear(1.0f, crop[0], "exact crop X");
        assertNear(1.0f, crop[1], "exact crop Y");

        float[] fit = VirtualCameraConfig.computeSourceAspectScale(
                1200, 1600, 1280, 960, 270, VirtualCameraConfig.SCALE_FIT_CENTER);
        assertNear(1.0f, fit[0], "exact rotated fit X");
        assertNear(1.0f, fit[1], "exact rotated fit Y");
    }

    private static void testLandscapeIntoLandscapeCropAndFit() {
        // 16:9 source (1920x1080) into 4:3 output (1280x960) at 0 deg: srcAspect=16/9, outAspect=4/3.
        float[] crop = VirtualCameraConfig.computeSourceAspectScale(
                1920, 1080, 1280, 960, 0, VirtualCameraConfig.SCALE_CENTER_CROP);
        assertNear(0.75f, crop[0], "16:9->4:3 crop X");
        assertNear(1.0f, crop[1], "16:9->4:3 crop Y");

        float[] fit = VirtualCameraConfig.computeSourceAspectScale(
                1920, 1080, 1280, 960, 0, VirtualCameraConfig.SCALE_FIT_CENTER);
        assertNear(1.0f, fit[0], "16:9->4:3 fit X");
        assertNear(4.0f / 3.0f, fit[1], "16:9->4:3 fit Y");
    }

    private static void testPortraitRotatedIntoLandscapeCropAndFit() {
        // Upright 9:16 portrait photo (1080x1920) rotated 270 deg CW into 1280x960 sensor buffer
        // has effective landscape aspect 16:9 -> identical to 1920x1080 at 0 deg.
        float[] crop = VirtualCameraConfig.computeSourceAspectScale(
                1080, 1920, 1280, 960, 270, VirtualCameraConfig.SCALE_CENTER_CROP);
        assertNear(0.75f, crop[0], "portrait@270 crop X");
        assertNear(1.0f, crop[1], "portrait@270 crop Y");

        // If rotated 180 deg instead (effective 9:16 < 4:3), crop Y and fit X.
        float[] crop180 = VirtualCameraConfig.computeSourceAspectScale(
                1080, 1920, 1280, 960, 180, VirtualCameraConfig.SCALE_CENTER_CROP);
        assertNear(1.0f, crop180[0], "portrait@180 crop X");
        assertNear((9.0f / 16.0f) / (4.0f / 3.0f), crop180[1], "portrait@180 crop Y");
    }

    private static void testSquareRotatedIntoLandscapeCropAndFit() {
        // Square 1000x1000 into 4:3 (1280x960): srcAspect=1.0, outAspect=4/3.
        float[] crop = VirtualCameraConfig.computeSourceAspectScale(
                1000, 1000, 1280, 960, 270, VirtualCameraConfig.SCALE_CENTER_CROP);
        assertNear(1.0f, crop[0], "square crop X");
        assertNear(0.75f, crop[1], "square crop Y");

        float[] fit = VirtualCameraConfig.computeSourceAspectScale(
                1000, 1000, 1280, 960, 270, VirtualCameraConfig.SCALE_FIT_CENTER);
        assertNear(4.0f / 3.0f, fit[0], "square fit X");
        assertNear(1.0f, fit[1], "square fit Y");
    }

    private static void testInvalidDimensions() {
        float[] fallback = VirtualCameraConfig.computeSourceAspectScale(
                0, 100, 1280, 960, 0, VirtualCameraConfig.SCALE_CENTER_CROP);
        assertNear(1.0f, fallback[0], "invalid X");
        assertNear(1.0f, fallback[1], "invalid Y");
    }

    private static float[] makeStMatrix(int rotCw, boolean flipH, boolean flipV) {
        // Simulates AOSP GLConsumer 4x4 column-major stMatrix applied to (uv.x, 1 - uv.y, 0, 1).
        float[] m = new float[16];
        switch (rotCw) {
            case 90:
                // s = 1 - uv.y, t = 1 - uv.x
                m[1] = -1f;
                m[4] = -1f;
                break;
            case 180:
                m[0] = -1f;
                m[5] = 1f;
                break;
            case 270:
                // s = uv.y, t = uv.x
                m[1] = 1f;
                m[4] = 1f;
                break;
            default:
                // 0 deg: s = uv.x, t = uv.y
                m[0] = 1f;
                m[5] = -1f;
                break;
        }
        if (flipH) {
            m[0] = -m[0];
            m[1] = -m[1];
        }
        if (flipV) {
            m[4] = -m[4];
            m[5] = -m[5];
        }
        m[12] = 0.5f - 0.5f * (m[0] + m[4]);
        m[13] = 0.5f - 0.5f * (m[1] + m[5]);
        return m;
    }

    private static void applySampleTransform(
            float px, float py, float[] sampleMat, float[] stMatrix, float[] outSt) {
        float uvx = sampleMat[0] * px + sampleMat[2] * py + 0.5f;
        float uvy = sampleMat[1] * px + sampleMat[3] * py + 0.5f;
        float vx = uvx;
        float vy = 1.0f - uvy;
        outSt[0] = stMatrix[0] * vx + stMatrix[4] * vy + stMatrix[12];
        outSt[1] = stMatrix[1] * vx + stMatrix[5] * vy + stMatrix[13];
    }

    private static void expectedRawStForRotation(
            float px, float py, int desiredRotDeg, float[] outRaw) {
        float[] idSt = makeStMatrix(0, false, false);
        float[] targetMat;
        switch (VirtualCameraConfig.normalizeRotation(desiredRotDeg)) {
            case 90:
                targetMat = new float[]{0f, -1f, 1f, 0f};
                break;
            case 180:
                targetMat = new float[]{-1f, 0f, 0f, -1f};
                break;
            case 270:
                targetMat = new float[]{0f, 1f, -1f, 0f};
                break;
            default:
                targetMat = new float[]{1f, 0f, 0f, 1f};
                break;
        }
        applySampleTransform(px, py, targetMat, idSt, outRaw);
    }

    private static void testDetectStMatrixRotationCw() {
        assertEq(0, VirtualCameraConfig.detectStMatrixRotationCw(null), "null stMatrix");
        assertEq(0, VirtualCameraConfig.detectStMatrixRotationCw(makeStMatrix(0, false, false)), "stMatrix 0");
        assertEq(90, VirtualCameraConfig.detectStMatrixRotationCw(makeStMatrix(90, false, false)), "stMatrix 90");
        assertEq(180, VirtualCameraConfig.detectStMatrixRotationCw(makeStMatrix(180, false, false)), "stMatrix 180");
        assertEq(270, VirtualCameraConfig.detectStMatrixRotationCw(makeStMatrix(270, false, false)), "stMatrix 270");
        assertEq(90, VirtualCameraConfig.detectStMatrixRotationCw(makeStMatrix(90, true, false)), "stMatrix 90+flipH");
        assertEq(0, VirtualCameraConfig.detectStMatrixMirrored(makeStMatrix(90, false, false)) ? 1 : 0, "unmirrored 90");
        assertEq(1, VirtualCameraConfig.detectStMatrixMirrored(makeStMatrix(90, true, false)) ? 1 : 0, "mirrored 90 flipH");
        assertEq(1, VirtualCameraConfig.detectStMatrixMirrored(makeStMatrix(0, false, true)) ? 1 : 0, "mirrored 0 flipV");
    }

    private static void testAsymmetricDihedralCompensation() {
        int[] rots = {0, 90, 180, 270};
        boolean[][] flips = {{false, false}, {true, false}, {false, true}};
        float px = 0.3f;
        float py = -0.2f;
        float[] actualSt = new float[2];
        float[] expectedSt = new float[2];

        for (int stRot : rots) {
            for (boolean[] flip : flips) {
                float[] stMatrix = makeStMatrix(stRot, flip[0], flip[1]);
                for (int desiredRot : rots) {
                    float[] sampleMat = VirtualCameraConfig.computeOesSampleMatrix(desiredRot, stMatrix);
                    applySampleTransform(px, py, sampleMat, stMatrix, actualSt);
                    expectedRawStForRotation(px, py, desiredRot, expectedSt);
                    String label = "st=" + stRot + " flipH=" + flip[0] + " flipV=" + flip[1]
                            + " desired=" + desiredRot;
                    assertNear(expectedSt[0], actualSt[0], label + " st.x");
                    assertNear(expectedSt[1], actualSt[1], label + " st.y");
                }
            }
        }
    }

    private static void testBt601VideoRange420v() {
        assertEq(16, VirtualCameraConfig.rgbToVideoY(0f, 0f, 0f), "black Y");
        assertEq(128, VirtualCameraConfig.rgbToVideoU(0f, 0f, 0f), "black U");
        assertEq(128, VirtualCameraConfig.rgbToVideoV(0f, 0f, 0f), "black V");

        assertEq(235, VirtualCameraConfig.rgbToVideoY(1f, 1f, 1f), "white Y");
        assertEq(128, VirtualCameraConfig.rgbToVideoU(1f, 1f, 1f), "white U");
        assertEq(128, VirtualCameraConfig.rgbToVideoV(1f, 1f, 1f), "white V");

        assertEq(81, VirtualCameraConfig.rgbToVideoY(1f, 0f, 0f), "red Y");
        assertEq(90, VirtualCameraConfig.rgbToVideoU(1f, 0f, 0f), "red U");
        assertEq(240, VirtualCameraConfig.rgbToVideoV(1f, 0f, 0f), "red V");

        assertEq(145, VirtualCameraConfig.rgbToVideoY(0f, 1f, 0f), "green Y");
        assertEq(54, VirtualCameraConfig.rgbToVideoU(0f, 1f, 0f), "green U");
        assertEq(34, VirtualCameraConfig.rgbToVideoV(0f, 1f, 0f), "green V");

        assertEq(41, VirtualCameraConfig.rgbToVideoY(0f, 0f, 1f), "blue Y");
        assertEq(240, VirtualCameraConfig.rgbToVideoU(0f, 0f, 1f), "blue U");
        assertEq(110, VirtualCameraConfig.rgbToVideoV(0f, 0f, 1f), "blue V");
    }

    private static void testStMatrixEndToEndCompensatedAspect() {
        // Case 1: V2419A back camera 1920x1440 with stMatrix baking 90 deg CW rotation; desired=0.
        int stRot1 = VirtualCameraConfig.detectStMatrixRotationCw(makeStMatrix(90, false, false));
        int shaderRot1 = VirtualCameraConfig.normalizeRotation(0 - stRot1);
        int stSrcW1 = (stRot1 == 90 || stRot1 == 270) ? 1440 : 1920;
        int stSrcH1 = (stRot1 == 90 || stRot1 == 270) ? 1920 : 1440;
        float[] aspect1 = VirtualCameraConfig.computeSourceAspectScale(
                stSrcW1, stSrcH1, 1280, 960, shaderRot1, VirtualCameraConfig.SCALE_CENTER_CROP);
        assertEq(270, shaderRot1, "V2419A shaderRot");
        assertNear(1.0f, aspect1[0], "V2419A aspect X");
        assertNear(1.0f, aspect1[1], "V2419A aspect Y");

        // Case 2: Portrait video 1920x1080 with videoRot=90, stMatrix bakes 90 deg CW, desired=270+90=0.
        int stRot2 = VirtualCameraConfig.detectStMatrixRotationCw(makeStMatrix(90, false, false));
        int shaderRot2 = VirtualCameraConfig.normalizeRotation(0 - stRot2);
        int stSrcW2 = (stRot2 == 90 || stRot2 == 270) ? 1080 : 1920;
        int stSrcH2 = (stRot2 == 90 || stRot2 == 270) ? 1920 : 1080;
        float[] crop2 = VirtualCameraConfig.computeSourceAspectScale(
                stSrcW2, stSrcH2, 1280, 960, shaderRot2, VirtualCameraConfig.SCALE_CENTER_CROP);
        float[] fit2 = VirtualCameraConfig.computeSourceAspectScale(
                stSrcW2, stSrcH2, 1280, 960, shaderRot2, VirtualCameraConfig.SCALE_FIT_CENTER);
        assertEq(270, shaderRot2, "MediaCodec shaderRot");
        assertNear(0.75f, crop2[0], "MediaCodec crop X");
        assertNear(1.0f, crop2[1], "MediaCodec crop Y");
        assertNear(1.0f, fit2[0], "MediaCodec fit X");
        assertNear(4.0f / 3.0f, fit2[1], "MediaCodec fit Y");
    }

    private static void assertEq(int expected, int actual, String label) {
        if (expected != actual) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertNear(float expected, float actual, String label) {
        if (Math.abs(expected - actual) > 1e-4f) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
    }
}
