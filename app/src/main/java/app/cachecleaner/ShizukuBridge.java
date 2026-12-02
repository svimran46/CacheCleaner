package app.cachecleaner;

import android.content.Context;
import android.content.pm.PackageManager;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

/** Shizuku (ADB-grade shell) bridge: permission state plus a command runner. */
public final class ShizukuBridge {

    public static final int REQUEST_CODE = 7711;
    public static final String PACKAGE = "moe.shizuku.privileged.api";

    private ShizukuBridge() {
    }

    public static boolean alive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean granted() {
        try {
            return alive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean installed(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int version() {
        try {
            return Shizuku.getVersion();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static void request() {
        try {
            Shizuku.requestPermission(REQUEST_CODE);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Runs a shell snippet as the Shizuku service user (uid 2000 by default).
     * Blocks until the process exits or the timeout elapses.
     */
    public static String run(String script, int timeoutMs) throws Exception {
        ShizukuRemoteProcess p = spawnShell(script);

        final InputStream in = p.getInputStream();
        final InputStream err = p.getErrorStream();
        final StringBuffer out = new StringBuffer();
        final StringBuffer errBuf = new StringBuffer();

        Thread drainOut = drain(in, out);
        Thread drainErr = drain(err, errBuf);
        drainOut.start();
        drainErr.start();

        int code = -1;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            try {
                code = p.exitValue();
                break;
            } catch (IllegalThreadStateException notYet) {
                if (System.currentTimeMillis() > deadline) {
                    try {
                        p.destroy();
                    } catch (Throwable ignored) {
                    }
                    break;
                }
                try {
                    Thread.sleep(30);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        try {
            drainOut.join(1500);
            drainErr.join(500);
        } catch (InterruptedException ignored) {
        }

        String combined = out.toString().trim();
        String errText = errBuf.toString().trim();
        if (errText.length() > 0) {
            combined = combined.length() > 0 ? combined + "\n" + errText : errText;
        }
        return "exit=" + code + "\n" + combined;
    }

    /**
     * Shizuku 13.x kept newProcess private even though ShizukuRemoteProcess is public. The
     * method is present in the bundled AAR and returns a fully wired process, so bind it
     * reflectively once instead of rebuilding the IRemoteProcess plumbing by hand. This is
     * a class shipped inside our own APK, so hidden-API restrictions do not apply.
     */
    private static ShizukuRemoteProcess spawnShell(String script) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod(
                "newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        try {
            return (ShizukuRemoteProcess) m.invoke(null,
                    new Object[]{new String[]{"/system/bin/sh", "-c", script}, null, null});
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new IllegalStateException(cause == null ? e.toString() : cause.toString());
        }
    }

    private static Thread drain(final InputStream in, final StringBuffer into) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[4096];
            int n;
            try {
                while ((n = in.read(buf)) > 0) {
                    into.append(new String(buf, 0, n, "UTF-8"));
                }
            } catch (IOException ignored) {
            } finally {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        });
        t.setDaemon(true);
        return t;
    }
}
