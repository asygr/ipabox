// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

/** One local boot. All timestamps are elapsedRealtime milliseconds. */
final class BootStats {
    final long start;
    long launched = -1, connected = -1, ready = -1, first = -1, last = -1;
    long sampled = -1, fps = -1;
    int displayHz;
    boolean failed, gpu, serviceGpu;
    Process child;
    private long frames, since;

    BootStats(long now, long baseline) {
        start = since = now;
        frames = baseline;
    }

    synchronized boolean ended() {
        return failed || (child != null && !child.isAlive());
    }

    synchronized boolean wasShown() {
        return connected >= 0 || ready >= 0 || first >= 0;
    }

    synchronized void sample(long now, long count, int hz) {
        if (now <= since) return;
        if (count > frames) {
            if (first < 0) first = now;
            last = now;
        }
        if (now - since >= 500 && count >= frames) {
            fps = Math.round((count - frames) * 1000.0 / (now - since));
            sampled = now;
            displayHz = hz;
        }
        frames = count;
        since = now;
    }

    synchronized void resume(long now, long count) {
        // Never pair frames from before a background interval with a new display.
        sampled = fps = -1;
        displayHz = 0;
        since = now;
        frames = count;
    }

    synchronized void connection(long now) {
        if (connected < 0) connected = now;
    }

    synchronized void home(long now) {
        if (ready < 0) ready = now;
    }

    static boolean decoderFlag(String option) {
        return "--avc-decoder".equals(option) || "--hevc-decoder".equals(option)
                || "--vp9-decoder".equals(option) || "--av1-decoder".equals(option);
    }

    // Option widths from kernel/main.cpp: the number of argv entries an option and its
    // values take. The input-device options (--keyboard, --mouse, --gamepad) take six values.
    static int optionWidth(String arg) {
        if ("--keyboard".equals(arg) || "--mouse".equals(arg) || "--gamepad".equals(arg)) return 7;
        if ("--direct-lookup".equals(arg) || "--carplay-bluetooth".equals(arg) || "--carplay".equals(arg)
                || "--no-carplay".equals(arg)) return 1;
        return "--no-qos-nice".equals(arg) || "--packages".equals(arg)
                || "--tweaks".equals(arg) || decoderFlag(arg) || "--pacga-trap".equals(arg)
                || "--home-cores".equals(arg) || "--adaptive-phase".equals(arg)
                || "--no-frame-pace".equals(arg) ? 1 : 2;
    }

    // Only an explicit boot option can start the RFCOMM listener. An
    // option's value and the guest program's arguments are opaque.
    static boolean takeCarPlayBluetooth(java.util.List<String> args) {
        return takeFlag(args, "--carplay-bluetooth");
    }

    static boolean takeCarPlay(java.util.List<String> args) {
        return takeFlag(args, "--carplay");
    }

    private static boolean takeFlag(java.util.List<String> args, String flag) {
        boolean enabled = false;
        int i = 0;
        while (i < args.size()) {
            String option = args.get(i);
            if (!option.startsWith("-") || "--".equals(option)) return false;
            if (flag.equals(option)) {
                args.remove(i);
                enabled = true;
            } else i += optionWidth(option);
        }
        return enabled && i == args.size();
    }

    static java.util.List<String> withoutPhonePackageFlags(java.util.List<String> args) {
        java.util.List<String> result = new java.util.ArrayList<>(args.size());
        for (int i = 0; i < args.size(); ) {
            String option = args.get(i++);
            if (option == null || !option.startsWith("-")) {
                result.add(option);
                while (i < args.size()) result.add(args.get(i++));
                break;
            }
            if ("--packages".equals(option) || "--tweaks".equals(option)) continue;
            result.add(option);
            int width = optionWidth(option);
            for (int n = 1; n < width && i < args.size(); ++n) result.add(args.get(i++));
        }
        return result;
    }

    // ikernel takes options up to the guest executable (kernel/main.cpp), each taking the
    // width optionWidth gives.
    static boolean requestsGpu(java.util.List<String> command) {
        boolean gpu = false;
        for (int i = 1; i < command.size(); ) {
            String option = command.get(i++);
            if (!option.startsWith("-")) break;
            int width = optionWidth(option);
            if (width == 1) continue;
            if (i + width - 1 > command.size()) break;
            if (width == 2 && "--gpu".equals(option)) gpu = !command.get(i).isEmpty();
            i += width - 1;
        }
        return gpu;
    }
}
