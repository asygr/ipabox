// SPDX-License-Identifier: GPL-3.0-or-later
package dev.ipabox.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayDeque;

/**
 * Resolves symlinks without relying on File.getCanonicalPath(), whose Unix implementation
 * caches canonical paths per process. A path that was canonicalized while it was a symlink
 * to another directory keeps returning that stale target after the link is replaced by a
 * real directory, which breaks containment checks on long-lived app processes.
 */
final class RealPath {
    private RealPath() { }

    static String canonical(File file) throws IOException {
        Path current = file.toPath().toAbsolutePath();
        ArrayDeque<Path> missing = new ArrayDeque<>();
        for (;;) {
            try {
                Path resolved = current.toRealPath();
                for (Path name : missing) resolved = resolved.resolve(name);
                return resolved.normalize().toString();
            } catch (NoSuchFileException e) {
                Path name = current.getFileName();
                if (name == null || name.toString().equals("..")
                        || !Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) throw e;
                missing.addFirst(name);
                current = current.getParent();
            }
        }
    }
}
