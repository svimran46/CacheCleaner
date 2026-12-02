package app.cachecleaner;

import java.io.File;
import java.io.IOException;

/** Root availability probing. Deliberately never triggers a superuser prompt during detection. */
public final class Privilege {

    private static final String[] SU_PATHS = {
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/system/sbin/su",
            "/system/xbin/daemonsu",
            "/data/adb/magisk/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su"
    };

    private static Boolean suCached;

    private Privilege() {
    }

    /** Presence of a su binary (Magisk / KernelSU / APatch / SuperSU). Does not grant anything. */
    public static synchronized boolean hasSuBinary() {
        if (suCached != null) {
            return suCached;
        }
        boolean found = false;
        for (String path : SU_PATHS) {
            if (new File(path).exists()) {
                found = true;
                break;
            }
        }
        if (!found) {
            try {
                Cmd.Out o = Cmd.exec(new String[]{"sh", "-c", "command -v su 2>/dev/null"}, 4000);
                String s = o.text == null ? "" : o.text.trim();
                found = s.length() > 0 && (s.endsWith("/su") || s.equals("su"));
            } catch (IOException ignored) {
            }
        }
        suCached = found;
        return found;
    }

    /** Actually asks for root. May show the superuser prompt; caller must be on a worker thread. */
    public static boolean canRoot() {
        if (!hasSuBinary()) {
            return false;
        }
        try {
            Cmd.Out o = Cmd.exec(new String[]{"su", "-c", "id"}, 30000);
            return o.text != null && o.text.contains("uid=0");
        } catch (IOException e) {
            return false;
        }
    }
}
