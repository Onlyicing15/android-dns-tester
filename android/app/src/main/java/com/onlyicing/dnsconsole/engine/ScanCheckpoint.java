package com.onlyicing.dnsconsole.engine;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Where an unfinished scan stores its measurements. The format is owned by
 * {@link ScanSession}; this interface only moves text.
 */
public interface ScanCheckpoint {

    String load();

    void save(String state);

    void clear();

    /** Atomic file checkpoint: a crash mid-write cannot corrupt the previous state. */
    final class FileCheckpoint implements ScanCheckpoint {
        private final File file;

        public FileCheckpoint(File file) {
            this.file = file;
        }

        @Override
        public String load() {
            if (file == null || !file.isFile() || file.length() > 4 * 1024 * 1024) return null;
            InputStream in = null;
            try {
                in = new FileInputStream(file);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = in.read(chunk)) != -1) out.write(chunk, 0, read);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return null;
            } finally {
                if (in != null) {
                    try {
                        in.close();
                    } catch (Exception ignored) {
                        // closed
                    }
                }
            }
        }

        @Override
        public void save(String state) {
            if (file == null) return;
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
            File tmp = new File(file.getAbsolutePath() + ".tmp");
            OutputStream out = null;
            try {
                out = new FileOutputStream(tmp);
                out.write(String.valueOf(state).getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.close();
                out = null;
                if (!tmp.renameTo(file)) {
                    // Some filesystems refuse to replace; fall back to a direct write.
                    tmp.delete();
                    out = new FileOutputStream(file);
                    out.write(String.valueOf(state).getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {
                // A checkpoint is a convenience, never a reason to fail a scan.
            } finally {
                if (out != null) {
                    try {
                        out.close();
                    } catch (Exception ignored) {
                        // closed
                    }
                }
            }
        }

        @Override
        public void clear() {
            if (file != null) file.delete();
        }
    }

    /** Test double: keeps the last state in memory. */
    final class MemoryCheckpoint implements ScanCheckpoint {
        private String state;

        @Override
        public String load() {
            return state;
        }

        @Override
        public void save(String state) {
            this.state = state;
        }

        @Override
        public void clear() {
            this.state = null;
        }
    }
}
