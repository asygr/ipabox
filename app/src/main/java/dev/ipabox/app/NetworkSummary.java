// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/** What NetworkLink last wrote, even when the panel has since stopped. */
final class NetworkSummary {
    private NetworkSummary() { }

    static String ipv4(File file) {
        try {
            if (!file.isFile()) return "unavailable";
            // NetworkLink replaces the file on handover. Read the length and the
            // route from the same open file. All addresses share that route.
            try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                long bytes = in.length();
                if (bytes == 0) return "no IPv4 records";
                if (bytes % 16 != 0) return "invalid record";
                for (long off = 0; off < bytes; off += 16) {
                    in.seek(off + 8);  // skip address and mask
                    int gateway = in.readInt();
                    int flags = in.readInt();
                    if ((flags & 1) != 0) return gateway == 0 ? "direct" : "via gateway";
                }
                return "none";
            }
        } catch (IOException | SecurityException e) {
            return "unavailable";
        }
    }
}
