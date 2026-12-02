package app.cachecleaner;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final StringBuilder logBuf = new StringBuilder();

    private ScrollView scroll;
    private TextView tvChip, tvFree, tvFreeSub, tvMode, tvModeDetail, tvLog, tvResultBig, tvResultSub;
    private ProgressBar barUsed;
    private LinearLayout cardResult, listApps;
    private Button btnClear, btnSetup, btnRefresh;
    private CheckBox cbCodeCache, cbExternal;

    private volatile boolean busy;
    private volatile boolean shizukuGranted;

    private final Shizuku.OnRequestPermissionResultListener permListener =
            new Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    if (requestCode != ShizukuBridge.REQUEST_CODE) {
                        return;
                    }
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        toast("Shizuku authorized");
                    } else {
                        toast("Shizuku authorization denied");
                    }
                    refreshStatus();
                }
            };

    private final Shizuku.OnBinderReceivedListener binderReceived = new Shizuku.OnBinderReceivedListener() {
        @Override
        public void onBinderReceived() {
            refreshStatus();
        }
    };

    private final Shizuku.OnBinderDeadListener binderDead = new Shizuku.OnBinderDeadListener() {
        @Override
        public void onBinderDead() {
            shizukuGranted = false;
            refreshStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        scroll = findViewById(R.id.scroll);
        tvChip = findViewById(R.id.tvChip);
        tvFree = findViewById(R.id.tvFree);
        tvFreeSub = findViewById(R.id.tvFreeSub);
        tvMode = findViewById(R.id.tvMode);
        tvModeDetail = findViewById(R.id.tvModeDetail);
        tvLog = findViewById(R.id.tvLog);
        tvResultBig = findViewById(R.id.tvResultBig);
        tvResultSub = findViewById(R.id.tvResultSub);
        barUsed = findViewById(R.id.barUsed);
        cardResult = findViewById(R.id.cardResult);
        listApps = findViewById(R.id.listApps);
        btnClear = findViewById(R.id.btnClear);
        btnSetup = findViewById(R.id.btnSetup);
        btnRefresh = findViewById(R.id.btnRefresh);
        cbCodeCache = findViewById(R.id.cbCodeCache);
        cbExternal = findViewById(R.id.cbExternal);

        btnClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!busy) {
                    doClear();
                }
            }
        });
        btnSetup.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AdbSetupDialog.show(MainActivity.this);
            }
        });
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!busy) {
                    refreshStatus();
                }
            }
        });

        Shizuku.addRequestPermissionResultListener(permListener);
        Shizuku.addBinderReceivedListener(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);

        refreshStatus();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(permListener);
            Shizuku.removeBinderReceivedListener(binderReceived);
            Shizuku.removeBinderDeadListener(binderDead);
        } catch (Throwable ignored) {
        }
        pool.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------- status

    void refreshStatus() {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                final boolean su = Privilege.hasSuBinary();
                final boolean shAlive = ShizukuBridge.alive();
                final boolean shGranted = ShizukuBridge.granted();
                final boolean shInstalled = ShizukuBridge.installed(MainActivity.this);
                final int shVersion = ShizukuBridge.version();
                final String dataPath = Environment.getDataDirectory().getAbsolutePath();
                final long total = Cleaner.totalOf(dataPath);
                final long free = Cleaner.freeOf(dataPath);
                final int apps = getPackageManager().getInstalledPackages(0).size();
                final boolean adb = AdbEngine.configured(MainActivity.this)
                        || AdbEngine.legacyListening();

                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        applyStatus(su, shAlive, shGranted, shInstalled, shVersion, total, free, apps, adb);
                    }
                });
            }
        });
    }

    private void applyStatus(boolean su, boolean shAlive, boolean shGranted, boolean shInstalled,
                             int shVersion, long total, long free, int apps, boolean adb) {
        shizukuGranted = shGranted;

        if (su) {
            tvChip.setText("ROOT");
            tvChip.setBackgroundResource(R.drawable.bg_chip_ok);
            tvChip.setTextColor(getColor(R.color.accent));
            tvMode.setText("Root (superuser)");
        } else if (adb) {
            tvChip.setText("READY");
            tvChip.setBackgroundResource(R.drawable.bg_chip_ok);
            tvChip.setTextColor(getColor(R.color.accent));
            tvMode.setText("On-device ADB");
        } else if (shGranted) {
            tvChip.setText("SHIZUKU");
            tvChip.setBackgroundResource(R.drawable.bg_chip_info);
            tvChip.setTextColor(getColor(R.color.info));
            tvMode.setText(shVersion > 0 ? "Shizuku v" + shVersion : "Shizuku");
        } else {
            tvChip.setText("SETUP NEEDED");
            tvChip.setBackgroundResource(R.drawable.bg_chip_bad);
            tvChip.setTextColor(getColor(R.color.danger));
            tvMode.setText("Not configured");
        }

        if (su && shGranted) {
            tvModeDetail.setText("Root is used first — it reports per-app sizes and reaches external caches. "
                    + "Shizuku (v" + shVersion + ") stays available as a fallback.");
        } else if (su) {
            tvModeDetail.setText("Superuser is present but not granted yet. The first run asks for it, then "
                    + "the tool deletes every app's cache directly and reports what it freed.");
        } else if (adb) {
            tvModeDetail.setText("Connected to this phone's own debugging service — the same channel "
                    + "Shizuku uses, with nothing else installed. No PC required for clearing.");
        } else if (shGranted) {
            tvModeDetail.setText("Clearing runs through the system package manager as the adb shell user. "
                    + "The OS trims every app's cache; only the total gained space can be reported.");
        } else if (shAlive) {
            tvModeDetail.setText("Shizuku is running but this app is not authorized. Tap “Set up once”, "
                    + "then “Use Shizuku instead”.");
        } else {
            tvModeDetail.setText("One-time setup: pair this app with the phone's own debugging service. "
                    + "Tap “Set up once”, enter the 6-digit code once — no PC, no Shizuku, no root.");
        }

        boolean rootOnly = !su;
        cbCodeCache.setEnabled(!rootOnly);
        cbExternal.setEnabled(!rootOnly);
        cbCodeCache.setAlpha(rootOnly ? 0.4f : 1f);
        cbExternal.setAlpha(rootOnly ? 0.4f : 1f);
        if (rootOnly) {
            // A disabled box that stays ticked reads as "will be included". It cannot be.
            cbCodeCache.setChecked(false);
            cbExternal.setChecked(false);
        }

        long used = Math.max(0, total - free);
        int permille = total > 0 ? (int) (used * 1000L / total) : 0;
        tvFree.setText(Cleaner.human(free));
        tvFreeSub.setText(Cleaner.human(used) + " used of " + Cleaner.human(total)
                + "  ·  " + (permille / 10) + "%  ·  " + apps + " apps");
        barUsed.setProgress(permille);
    }

    // --------------------------------------------------------------- run

    private void doClear() {
        busy = true;
        logBuf.setLength(0);
        appendLog("run started · " + Cleaner.human(Cleaner.freeOf(
                Environment.getDataDirectory().getAbsolutePath())) + " free");
        cardResult.setVisibility(View.GONE);
        btnClear.setEnabled(false);
        btnClear.setText("CLEARING…");
        btnRefresh.setEnabled(false);

        final boolean codeCache = cbCodeCache.isChecked();
        final boolean external = cbExternal.isChecked();
        final long t0 = System.currentTimeMillis();

        pool.execute(new Runnable() {
            @Override
            public void run() {
                final Cleaner.Result[] holder = new Cleaner.Result[1];
                String err = null;
                try {
                    holder[0] = Cleaner.run(MainActivity.this, new Cleaner.Log() {
                        @Override
                        public void line(final String s) {
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    appendLog(s);
                                }
                            });
                        }
                    }, codeCache, external);
                } catch (Throwable t) {
                    err = t.getClass().getSimpleName()
                            + (t.getMessage() == null ? "" : ": " + t.getMessage());
                }
                final String failure = err;
                final long elapsed = System.currentTimeMillis() - t0;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        finishRun(holder[0], failure, elapsed);
                    }
                });
            }
        });
    }

    private void finishRun(Cleaner.Result r, String failure, long elapsed) {
        busy = false;
        btnClear.setEnabled(true);
        btnClear.setText("CLEAR ALL CACHES");
        btnRefresh.setEnabled(true);

        if (failure != null) {
            appendLog("failed — " + failure);
            toast("Failed: " + failure);
            scrollDown();
            return;
        }
        if (r == null) {
            return;
        }
        if ("no-access".equals(r.note)) {
            appendLog("no elevated channel configured");
            AdbSetupDialog.show(this);
            scrollDown();
            return;
        }

        cardResult.setVisibility(View.VISIBLE);
        if (!r.ok) {
            tvResultBig.setText("Channel offline");
        } else {
            tvResultBig.setText(r.freed > 0 ? Cleaner.human(r.freed) + " freed" : "Nothing freed");
        }

        StringBuilder sub = new StringBuilder();
        if ("root".equals(r.engine)) {
            sub.append("Root engine");
        } else if ("adb".equals(r.engine)) {
            sub.append("On-device ADB engine");
        } else {
            sub.append("Shizuku engine");
        }
        if (r.apps > 0) {
            sub.append("  ·  ").append(r.apps).append(" apps");
        } else {
            sub.append("  ·  all apps");
        }
        sub.append("  ·  ").append(String.format(Locale.US, "%.1fs", elapsed / 1000.0));
        if (r.cacheBefore > 0) {
            sub.append("\ncache ").append(Cleaner.human(r.cacheBefore))
                    .append("  →  ").append(Cleaner.human(r.cacheAfter));
        }
        tvResultSub.setText(sub.toString());

        listApps.removeAllViews();
        int shown = 0;
        for (Cleaner.Entry e : r.entries) {
            if (e.bytes <= 0 || shown >= 25) {
                break;
            }
            addAppRow(e.label, Cleaner.human(e.bytes));
            shown++;
        }
        if (shown == 0) {
            addAppRow("adb".equals(r.engine)
                    ? "System-wide trim · per-app sizes need root"
                    : "No cached data found", "");
        }

        if ("trim-noop".equals(r.note)) {
            appendLog("nothing measurable freed — this ROM may block trim-caches");
        }
        if ("adb-offline".equals(r.note)) {
            appendLog("adb channel offline — check Wireless debugging, then tap Set up once");
        }
        appendLog("finished — " + Cleaner.human(r.freed) + " freed");
        scrollDown();
    }

    // --------------------------------------------------------------- ui

    private void addAppRow(String label, String size) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int pad = dp(6);
        row.setPadding(0, pad, 0, pad);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(getColor(R.color.text));
        name.setTextSize(12.5f);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(this);
        value.setText(size);
        value.setTextColor(getColor(R.color.accent));
        value.setTextSize(12f);
        value.setSingleLine(true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.leftMargin = dp(12);
        row.addView(value, vlp);

        listApps.addView(row);
    }

    private void appendLog(String line) {
        if (logBuf.length() > 0) {
            logBuf.append('\n');
        }
        logBuf.append(line);
        tvLog.setText(logBuf.toString());
        tvLog.setTextColor(getColor(R.color.text_dim));
    }

    private void scrollDown() {
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------- shizuku

    void onShizukuButton() {
        if (ShizukuBridge.granted()) {
            toast("Shizuku is already authorized");
            refreshStatus();
            return;
        }
        if (ShizukuBridge.alive()) {
            ShizukuBridge.request();
            return;
        }
        if (ShizukuBridge.installed(this)) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(ShizukuBridge.PACKAGE);
            if (launch != null) {
                try {
                    startActivity(launch);
                    toast("Start Shizuku, then come back");
                    return;
                } catch (Throwable ignored) {
                }
            }
        }
        openUrl(getString(R.string.shizuku_play_url));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            toast("No browser available");
        }
    }
}
