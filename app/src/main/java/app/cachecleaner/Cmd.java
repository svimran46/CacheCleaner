package app.cachecleaner;

import java.io.IOException;
import java.io.InputStream;

/** Thin wrapper around ProcessBuilder with a portable timeout (Process.waitFor(long, TimeUnit) is API 26+). */
public final class Cmd {

    public static final class Out {
        public int code = -1;
        public String text = "";
    }

    private Cmd() {
    }

    public static Out exec(String[] argv, int timeoutMs) throws IOException {
        Process p = new ProcessBuilder(argv).redirectErrorStream(true).start();
        final InputStream in = p.getInputStream();
        final StringBuffer sb = new StringBuffer();

        Thread reader = new Thread(() -> {
            byte[] buf = new byte[8192];
            int n;
            try {
                while ((n = in.read(buf)) > 0) {
                    sb.append(new String(buf, 0, n, "UTF-8"));
                }
            } catch (IOException ignored) {
                // process died mid-read; whatever was captured is still useful
            } finally {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        });
        reader.setDaemon(true);
        reader.start();

        Out o = new Out();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            try {
                o.code = p.exitValue();
                break;
            } catch (IllegalThreadStateException notYet) {
                if (System.currentTimeMillis() > deadline) {
                    p.destroy();
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException ignored) {
                    }
                    p.destroyForcibly();
                    o.code = -1;
                    break;
                }
                try {
                    Thread.sleep(30);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    o.code = -1;
                    break;
                }
            }
        }

        try {
            reader.join(1500);
        } catch (InterruptedException ignored) {
        }
        o.text = sb.toString();
        return o;
    }

    /** Convenience for a one-shot known-length command. */
    public static Out exec(String cmd, int timeoutMs) throws IOException {
        return exec(new String[]{"sh", "-c", cmd}, timeoutMs);
    }
}
