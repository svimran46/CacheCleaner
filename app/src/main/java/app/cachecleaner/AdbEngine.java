package app.cachecleaner;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.LocalServices;
import io.github.muntashirakon.adb.android.AdbMdns;
import io.github.muntashirakon.adb.android.AndroidUtils;

/**
 * The on-device ADB channel.
 *
 * This app talks to its own phone's adbd — the same daemon Shizuku and a USB cable use — over the
 * wireless-debugging TLS service. Pairing happens once, inside this app; the RSA key is then stored
 * by adbd, so every later clear reconnects silently with no code, no PC and no Shizuku.
 *
 * The only standing requirement is that Wireless debugging stays switched on (the toggle persists
 * across reboots).
 */
final class AdbEngine {

    private static final String PREFS = "adb_pairing";
    private static final String KEY_PAIRED = "paired";

    private AdbEngine() {
    }

    // ------------------------------------------------------------- state

    static boolean configured(Context context) {
        return prefs(context).getBoolean(KEY_PAIRED, false)
                && new java.io.File(context.getFilesDir(), AdbManager.KEY_FILE).exists();
    }

    static void forget(Context context) {
        prefs(context).edit().putBoolean(KEY_PAIRED, false).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ pairing

    /**
     * Registers this install's key with adbd. Requires the "Pair device with pairing code" screen to
     * be open, because adbd only advertises the pairing service while it is.
     */
    static boolean pair(Context context, String code, Cleaner.Log log) {
        try {
            AdbManager manager = AdbManager.get(context);

            log.line("looking for the pairing service…");
            Discovery pairing = discover(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING, 60000);
            if (pairing == null) {
                log.line("pairing service not found — keep the pairing dialog open and retry");
                return false;
            }

            log.line("pairing on " + pairing.host + ":" + pairing.port + "…");
            if (!manager.pair(pairing.host, pairing.port, code)) {
                log.line("pairing rejected — the code is wrong or expired");
                return false;
            }
            prefs(context).edit().putBoolean(KEY_PAIRED, true).apply();
            log.line("paired");

            if (manager.autoConnect(context, 10000)) {
                log.line("shell channel open");
                return true;
            }

            log.line("paired, but the debug channel did not open");
            Discovery connect = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 8000);
            if (connect != null && manager.connect(connect.host, connect.port)) {
                log.line("shell channel open");
                return true;
            }
            return false;
        } catch (Throwable t) {
            log.line("pair failed: " + describe(t));
            return false;
        }
    }

    // ---------------------------------------------------------- connect

    /** Reconnects using the stored key. No code needed after the first pairing. */
    static boolean connect(Context context, int timeoutMs) {
        AdbManager manager;
        try {
            manager = AdbManager.get(context);
        } catch (Throwable t) {
            return false;
        }

        // TLS first: this is the wireless-debugging path and works silently once adbd trusts the key
        // (paired in-app, or authorised earlier through any other adb transport).
        try {
            try {
                if (manager.autoConnect(context, timeoutMs)) {
                    markConnected(context);
                    return true;
                }
            } catch (AdbPairingRequiredException e) {
                // adbd no longer trusts the key (reinstall of the app, or adb keys revoked).
                forget(context);
            } catch (Throwable ignored) {
            }

            Discovery connect = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, timeoutMs);
            if (connect != null && manager.connect(connect.host, connect.port)) {
                markConnected(context);
                return true;
            }
        } catch (Throwable ignored) {
        }

        // Legacy TCP mode (adb tcpip 5555): no TLS, but the key still has to be authorised.
        if (legacyConnect(manager)) {
            markConnected(context);
            return true;
        }
        return false;
    }

    private static void markConnected(Context context) {
        prefs(context).edit().putBoolean(KEY_PAIRED, true).apply();
    }

    /**
     * Legacy TCP mode (adb tcpip 5555). No TLS, but the key still has to be authorised; adbd raises
     * the usual "Allow debugging?" prompt the first time.
     */
    private static boolean legacyConnect(AdbManager manager) {
        try {
            return manager.connect("127.0.0.1", 5555);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when adbd is already listening in legacy TCP mode on the loopback port. */
    static boolean legacyListening() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("127.0.0.1", 5555), 250);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------- shell

    /** Runs one command as the adb shell user and returns its combined output. */
    static String exec(Context context, String command, long timeoutMs) throws Exception {
        AdbManager manager = AdbManager.get(context);
        AdbStream stream = manager.openStream(LocalServices.SHELL);
        try {
            final String marker = "__CC" + Long.toHexString(System.nanoTime()) + "__";

            OutputStream out = stream.openOutputStream();
            out.write((command + " 2>&1; echo " + marker + "$?\n").getBytes(StandardCharsets.UTF_8));
            out.flush();

            final BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream.openInputStream(), StandardCharsets.UTF_8));

            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                Future<String> read = worker.submit(() -> {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith(marker)) {
                            break;
                        }
                        sb.append(line).append('\n');
                    }
                    return sb.toString().trim();
                });

                try {
                    return read.get(timeoutMs, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    try {
                        stream.close();
                    } catch (IOException ignored) {
                    }
                    return "";
                }
            } finally {
                worker.shutdownNow();
            }
        } finally {
            try {
                stream.close();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------------------------------------------------- discovery

    private static final class Discovery {
        final String host;
        final int port;

        Discovery(String host, int port) {
            this.host = host;
            this.port = port;
        }
    }

    private static Discovery discover(Context context, String serviceType, long timeoutMs)
            throws InterruptedException {
        final Discovery[] holder = new Discovery[1];
        final CountDownLatch latch = new CountDownLatch(1);

        AdbMdns mdns = new AdbMdns(context, serviceType,
                (InetAddress host, int port) -> {
                    if (port > 0 && host != null && holder[0] == null) {
                        holder[0] = new Discovery(host.getHostAddress(), port);
                        latch.countDown();
                    }
                });
        mdns.start();
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } finally {
            try {
                mdns.stop();
            } catch (Throwable ignored) {
            }
        }
        return holder[0];
    }

    static String describe(Throwable t) {
        String message = t.getMessage();
        return t.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    /** Local Wi-Fi address, used only for logging. */
    static String localAddress(Context context) {
        try {
            return AndroidUtils.getHostIpAddress(context);
        } catch (Throwable t) {
            return "?";
        }
    }
}
