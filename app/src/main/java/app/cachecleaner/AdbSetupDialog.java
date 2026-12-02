package app.cachecleaner;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The one-time setup sheet.
 *
 * Its whole job is to make the pairing step happen exactly once: after adbd stores this install's
 * key, every clear reconnects silently.
 */
final class AdbSetupDialog {

    private AdbSetupDialog() {
    }

    static void show(MainActivity activity) {
        final boolean paired = AdbEngine.configured(activity);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 22);
        root.setPadding(pad, dp(activity, 4), pad, 0);

        TextView body = new TextView(activity);
        body.setTextSize(13f);
        body.setLineSpacing(0, 1.15f);
        body.setTextColor(activity.getColor(R.color.text_dim));
        body.setText(paired
                ? "Paired. Wireless debugging only has to stay switched on — the app reconnects by "
                  + "itself and clearing is one tap."
                : "Android only exposes another app's cache through its debugging service. This app "
                  + "does that handshake itself: same channel as Shizuku, without Shizuku, a PC or "
                  + "root.\n\n"
                  + "1.  Phone on Wi-Fi (mobile data is not enough)\n"
                  + "2.  Developer options → Debugging → Wireless debugging\n"
                  + "3.  “Pair device with pairing code” — leave it open\n"
                  + "4.  Enter the 6-digit code here\n\n"
                  + "Once per install. After that, every clear is one tap.");
        root.addView(body);

        Button open = ghost(activity, "Open Wireless debugging", R.color.text);
        open.setOnClickListener(v -> openWirelessDebugging(activity));
        root.addView(open, matchWrap(activity, 12));

        EditText code = new EditText(activity);
        code.setHint("6-digit code");
        code.setInputType(InputType.TYPE_CLASS_NUMBER);
        code.setTextSize(20f);
        code.setGravity(Gravity.CENTER);
        code.setVisibility(paired ? View.GONE : View.VISIBLE);
        root.addView(code, matchWrap(activity, 12));

        final TextView status = new TextView(activity);
        status.setTextSize(12f);
        status.setLineSpacing(0, 1.1f);
        status.setTextColor(activity.getColor(R.color.text_faint));
        status.setText(paired ? "Wireless debugging required while clearing." : "");
        root.addView(status, matchWrap(activity, 10));

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row, matchWrap(activity, 14));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(paired ? "ADB channel" : "One-time setup")
                .setView(root)
                .create();

        Button primary = solid(activity, paired ? "Reconnect" : "Pair");
        row.addView(primary, weight(activity));

        Button secondary = ghost(activity, paired ? "Forget" : "Close", R.color.text);
        secondary.setOnClickListener(v -> {
            if (paired) {
                AdbEngine.forget(activity);
                activity.refreshStatus();
                Toast.makeText(activity, "Pairing forgotten — pair again to restore", Toast.LENGTH_SHORT).show();
            }
            dialog.dismiss();
        });
        row.addView(secondary, weight(activity));

        TextView shizuku = new TextView(activity);
        shizuku.setText("Use Shizuku instead");
        shizuku.setTextSize(12f);
        shizuku.setTextColor(activity.getColor(R.color.info));
        shizuku.setGravity(Gravity.CENTER);
        shizuku.setPadding(0, dp(activity, 16), 0, dp(activity, 16));
        shizuku.setOnClickListener(v -> {
            dialog.dismiss();
            activity.onShizukuButton();
        });
        root.addView(shizuku, matchWrap(activity, 0));

        primary.setOnClickListener(v -> {
            if (paired) {
                status.setText("Reconnecting…");
                primary.setEnabled(false);
                new Thread(() -> {
                    final boolean ok = AdbEngine.connect(activity, 12000);
                    activity.runOnUiThread(() -> {
                        primary.setEnabled(true);
                        status.setText(ok
                                ? "Connected. Clearing is one tap."
                                : "No channel. Check that Wireless debugging is on.");
                        if (ok) {
                            activity.refreshStatus();
                        }
                    });
                }).start();
                return;
            }

            String value = code.getText().toString().trim();
            if (value.length() != 6) {
                status.setText("Enter all six digits from the pairing screen.");
                return;
            }

            status.setText("Pairing…");
            primary.setEnabled(false);
            secondary.setEnabled(false);
            code.setEnabled(false);

            new Thread(() -> {
                Cleaner.Log log = line -> activity.runOnUiThread(() -> status.setText(line));
                final boolean ok = AdbEngine.pair(activity, value, log);
                activity.runOnUiThread(() -> {
                    primary.setEnabled(true);
                    secondary.setEnabled(true);
                    code.setEnabled(true);
                    if (ok) {
                        activity.refreshStatus();
                        status.setText("Paired. Every clear is one tap from now on.");
                        primary.postDelayed(dialog::dismiss, 1200);
                    } else {
                        status.setText("Pairing failed. Keep the pairing screen open and retry.");
                    }
                });
            }).start();
        });

        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
    }

    // -------------------------------------------------------------- ui

    private static Button solid(Activity activity, String text) {
        Button button = new Button(activity);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(13f);
        button.setTextColor(activity.getColor(R.color.accent_ink));
        button.setBackgroundResource(R.drawable.bg_primary);
        button.setStateListAnimator(null);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        return button;
    }

    private static Button ghost(Activity activity, String text, int colorRes) {
        Button button = new Button(activity);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(13f);
        button.setTextColor(activity.getColor(colorRes));
        button.setBackgroundResource(R.drawable.bg_ghost);
        button.setStateListAnimator(null);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        return button;
    }

    private static LinearLayout.LayoutParams weight(Activity activity) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(activity, 48), 1f);
        lp.rightMargin = dp(activity, 4);
        lp.leftMargin = dp(activity, 4);
        return lp;
    }

    private static LinearLayout.LayoutParams matchWrap(Activity activity, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, topDp);
        return lp;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static void openWirelessDebugging(Activity activity) {
        Intent direct = new Intent();
        direct.setClassName("com.android.settings",
                "com.android.settings.Settings$WirelessDebuggingActivity");
        try {
            activity.startActivity(direct);
            return;
        } catch (Throwable ignored) {
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            Toast.makeText(activity, "Open “Wireless debugging”", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(activity, "Open Settings → Developer options",
                    Toast.LENGTH_LONG).show();
        }
    }
}
