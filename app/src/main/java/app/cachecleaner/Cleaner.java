package app.cachecleaner;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.os.StatFs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The cache engine.
 *
 * Android does not expose another app's cache to ordinary apps (CLEAR_APP_CACHE is a
 * signature|privileged permission), so clearing works through one of these channels:
 *
 *  - root:    delete the contents of every cache directory directly (also reaches external
 *             app caches and code_cache, and can report per-app sizes);
 *  - adb:     this app's own wireless-debugging channel, paired once inside the app, running
 *             "pm trim-caches" as the shell user — no PC, no Shizuku;
 *  - shizuku: the same command through Shizuku, kept as a fallback.
 */
public final class Cleaner {

    public interface Log {
        void line(String s);
    }

    public static final class Entry {
        public final String pkg;
        public final long bytes;
        public String label;

        Entry(String pkg, long bytes) {
            this.pkg = pkg;
            this.bytes = bytes;
            this.label = pkg;
        }
    }

    public static final class Result {
        public String engine = "none";
        public String note = "";
        public boolean ok;
        public long freed;
        public long before;
        public long after;
        public long cacheBefore;
        public long cacheAfter;
        public int apps;
        public long ms;
        public List<Entry> entries = new ArrayList<>();
    }

    private Cleaner() {
    }

    public static Result run(Context ctx, Log log, boolean codeCache, boolean external) {
        Result r = new Result();
        long t0 = System.currentTimeMillis();

        int engine = 0; // 1 = root, 2 = shizuku, 4 = this app's own adb channel

        log.line("probing privileges…");
        if (Privilege.hasSuBinary()) {
            log.line("su binary found — requesting root");
            if (Privilege.canRoot()) {
                engine = 1;
                log.line("root granted");
            } else {
                log.line("superuser denied, falling back");
            }
        } else {
            log.line("no su binary");
        }

        if (engine == 0 && (AdbEngine.configured(ctx) || AdbEngine.legacyListening())) {
            engine = 4;
            log.line("adb channel available");
        }

        if (engine == 0) {
            if (ShizukuBridge.granted()) {
                engine = 2;
                log.line("shizuku ready (v" + ShizukuBridge.version() + ")");
            } else if (ShizukuBridge.alive()) {
                log.line("shizuku is running but not authorized");
            } else {
                log.line("shizuku is not running");
            }
        }

        if (engine == 0) {
            r.ok = false;
            r.note = "no-access";
            r.ms = System.currentTimeMillis() - t0;
            return r;
        }

        try {
            if (engine == 1) {
                runRoot(ctx, r, log, codeCache, external);
            } else if (engine == 4) {
                runAdb(ctx, r, log);
                if (!r.ok && ShizukuBridge.granted()) {
                    log.line("adb channel offline — trying shizuku");
                    runShizuku(r, log);
                }
            } else {
                runShizuku(r, log);
            }
        } catch (Throwable t) {
            r.ok = false;
            r.note = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
            log.line("aborted — " + r.note);
        }

        r.ms = System.currentTimeMillis() - t0;
        return r;
    }

    // ------------------------------------------------------------- adb

    private static void runAdb(Context ctx, Result r, Log log) {
        r.engine = "adb";
        r.apps = -1;

        log.line("opening the on-device adb channel…");
        if (!AdbEngine.connect(ctx, 8000)) {
            r.ok = false;
            r.note = "adb-offline";
            log.line("channel offline — Wireless debugging may be switched off");
            return;
        }
        log.line("channel open");

        String path = Environment.getDataDirectory().getAbsolutePath();
        r.before = freeOf(path);

        log.line("asking the package manager to trim every cache…");
        String out;
        try {
            out = AdbEngine.exec(ctx, "pm trim-caches 999G", 900000);
        } catch (Throwable t) {
            r.ok = false;
            r.note = "adb-exec: " + AdbEngine.describe(t);
            r.after = freeOf(path);
            log.line("command failed — " + r.note);
            return;
        }
        if (!out.isEmpty()) {
            log.line(out);
        }

        r.after = freeOf(path);
        r.freed = Math.max(0, r.after - r.before);
        r.ok = true;
        if (r.freed <= 0) {
            r.note = "trim-noop";
            log.line("nothing measurable freed — caches may already be small");
        }
    }

    // ---------------------------------------------------------------- root

    private static void runRoot(Context ctx, Result r, Log log, boolean codeCache, boolean external)
            throws IOException {
        r.engine = "root";

        List<String> roots = new ArrayList<>();
        roots.add("/data/data/*/cache");
        roots.add("/data/user_de/*/*/cache");
        if (codeCache) {
            roots.add("/data/data/*/code_cache");
        }
        if (external) {
            roots.add("/data/media/0/Android/data/*/cache");
        }

        r.before = freeWithExternal(external);
        log.line("measuring " + roots.size() + " cache roots…");

        Map<String, Long> before = scan(roots);
        r.cacheBefore = sum(before);
        r.apps = before.size();
        log.line("cache on disk: " + human(r.cacheBefore) + " across " + before.size() + " apps");

        if (r.cacheBefore > 0) {
            log.line("deleting cache contents…");
            Cmd.exec(new String[]{"su", "-c", findDelete(roots)}, 900000);
        }

        // Framework sweep: catches anything the rm pass skipped (SELinux labels, open handles).
        log.line("framework sweep…");
        Cmd.exec(new String[]{"su", "-c", "pm trim-caches 999G >/dev/null 2>&1"}, 300000);

        Map<String, Long> after = scan(roots);
        r.cacheAfter = sum(after);
        r.after = freeWithExternal(external);
        r.freed = Math.max(0, r.after - r.before);
        r.entries = toEntries(ctx, before);
        r.ok = true;

        log.line("cache now: " + human(r.cacheAfter));
    }

    private static Map<String, Long> scan(List<String> roots) throws IOException {
        Cmd.Out o = Cmd.exec(new String[]{"su", "-c", "du -sk " + join(roots) + " 2>/dev/null"}, 180000);
        return parseDu(o.text);
    }

    private static String findDelete(List<String> roots) {
        StringBuilder sb = new StringBuilder("find");
        for (String root : roots) {
            sb.append(' ').append(root);
        }
        sb.append(" -mindepth 1 -maxdepth 1 -exec rm -rf '{}' + 2>/dev/null");
        return sb.toString();
    }

    // ------------------------------------------------------------- shizuku

    private static void runShizuku(Result r, Log log) throws Exception {
        r.engine = "shizuku";
        r.before = freeOf(Environment.getDataDirectory().getAbsolutePath());

        log.line("asking the package manager to trim caches…");
        String out = ShizukuBridge.run("pm trim-caches 999G 2>&1", 600000);
        logBlock(log, out);

        r.after = freeOf(Environment.getDataDirectory().getAbsolutePath());
        r.freed = Math.max(0, r.after - r.before);

        // Some ROMs ship a pm wrapper that refuses the verb; the raw cmd entry point repeats it.
        if (r.freed <= 0) {
            log.line("no gain — retrying through /system/bin/cmd");
            String second = ShizukuBridge.run(
                    "/system/bin/cmd package trim-caches 999G 2>&1", 600000);
            logBlock(log, second);
            r.after = freeOf(Environment.getDataDirectory().getAbsolutePath());
            r.freed = Math.max(0, r.after - r.before);
        }

        r.ok = true;
        if (r.freed <= 0) {
            r.note = "trim-noop";
            log.line("no measurable gain — this ROM may refuse trim-caches");
        }
    }

    private static void logBlock(Log log, String block) {
        if (block == null) {
            return;
        }
        for (String line : block.split("\n")) {
            String s = line.trim();
            if (s.length() > 0) {
                log.line("  " + s);
            }
        }
    }

    // -------------------------------------------------------------- shared

    static long freeWithExternal(boolean external) {
        long total = freeOf(Environment.getDataDirectory().getAbsolutePath());
        if (external && externalIsSeparate()) {
            total += freeOf(Environment.getExternalStorageDirectory().getAbsolutePath());
        }
        return total;
    }

    private static Boolean separateSurface;

    private static boolean externalIsSeparate() {
        if (separateSurface != null) {
            return separateSurface;
        }
        long a = totalOf(Environment.getDataDirectory().getAbsolutePath());
        long b = totalOf(Environment.getExternalStorageDirectory().getAbsolutePath());
        separateSurface = b > 0 && Math.abs(a - b) > 64L * 1024 * 1024;
        return separateSurface;
    }

    public static long totalOf(String path) {
        try {
            return new StatFs(path).getTotalBytes();
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static long freeOf(String path) {
        try {
            return new StatFs(path).getAvailableBytes();
        } catch (Throwable t) {
            return 0L;
        }
    }

    static Map<String, Long> parseDu(String text) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (text == null) {
            return map;
        }
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.length() == 0) {
                continue;
            }
            int i = 0;
            while (i < line.length() && !Character.isWhitespace(line.charAt(i))) {
                i++;
            }
            if (i == 0 || i >= line.length()) {
                continue;
            }
            long kb;
            try {
                kb = Long.parseLong(line.substring(0, i));
            } catch (NumberFormatException e) {
                continue;
            }
            String path = line.substring(i).trim();
            String pkg = pkgOf(path);
            if (pkg == null) {
                continue;
            }
            Long prev = map.get(pkg);
            map.put(pkg, (prev == null ? 0L : prev) + kb * 1024L);
        }
        return map;
    }

    private static String pkgOf(String path) {
        String[] parts = path.split("/");
        if (parts.length < 2) {
            return null;
        }
        String last = parts[parts.length - 1];
        if (!"cache".equals(last) && !"code_cache".equals(last)) {
            return null;
        }
        String pkg = parts[parts.length - 2];
        return pkg.length() == 0 || !pkg.contains(".") ? null : pkg;
    }

    private static List<Entry> toEntries(Context ctx, Map<String, Long> sizes) {
        PackageManager pm = ctx.getPackageManager();
        List<Entry> list = new ArrayList<>();
        for (Map.Entry<String, Long> e : sizes.entrySet()) {
            Entry entry = new Entry(e.getKey(), e.getValue());
            try {
                ApplicationInfo ai = pm.getApplicationInfo(e.getKey(), 0);
                CharSequence label = pm.getApplicationLabel(ai);
                if (label != null) {
                    entry.label = label.toString();
                }
            } catch (Throwable ignored) {
                // uninstalled leftover or hidden package — keep the raw id
            }
            list.add(entry);
        }
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return Long.compare(b.bytes, a.bytes);
            }
        });
        return list;
    }

    private static long sum(Map<String, Long> map) {
        long total = 0;
        for (Long v : map.values()) {
            total += v;
        }
        return total;
    }

    private static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    public static String human(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = bytes;
        int u = -1;
        do {
            v /= 1024.0;
            u++;
        } while (v >= 1024.0 && u < units.length - 1);
        if (v >= 100) {
            return String.format(Locale.US, "%.0f %s", v, units[u]);
        }
        if (v >= 10) {
            return String.format(Locale.US, "%.1f %s", v, units[u]);
        }
        return String.format(Locale.US, "%.2f %s", v, units[u]);
    }
}
