package at.freak.radio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Sucht auf GitHub (Releases von Freak7x7/freak-radio-android) nach einer neueren
 * Version, laedt die APK und startet die Installation.
 */
final class Updater {
    static final String REPO = "Freak7x7/freak-radio-android";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";

    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private File pendingApk;

    Updater(Activity activity) { this.activity = activity; }

    static String installedVersion(Activity a) {
        try {
            return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    /** Vergleicht "0.2.10" mit "0.2.9" zahlenweise. */
    static int compare(String a, String b) {
        String[] x = a.replaceAll("[^0-9.]", "").split("\\.");
        String[] y = b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    /** @param silent true = nur melden, wenn es wirklich ein Update gibt (App-Start). */
    void check(boolean silent) {
        if (!silent) Toast.makeText(activity, Lang.t("Suche nach Updates …"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String error = null;
            String tag = null, notes = "", apkUrl = null;
            HttpURLConnection con = null;
            try {
                con = (HttpURLConnection) new URL(API).openConnection();
                con.setConnectTimeout(10000);
                con.setReadTimeout(15000);
                con.setRequestProperty("Accept", "application/vnd.github+json");
                con.setRequestProperty("User-Agent", "FreakRadioAndroid");
                int code = con.getResponseCode();
                if (code == 404) {
                    error = Lang.t("Noch keine Version auf GitHub veröffentlicht.");
                } else if (code != 200) {
                    error = Lang.t("GitHub antwortet nicht (Fehler ") + code + ").";
                } else {
                    JSONObject o = new JSONObject(Weather.readAll(con.getInputStream()));
                    tag = o.optString("tag_name", "");
                    notes = o.optString("body", "");
                    JSONArray assets = o.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            if (a.optString("name").toLowerCase().endsWith(".apk")) {
                                apkUrl = a.optString("browser_download_url");
                                break;
                            }
                        }
                    }
                    if (apkUrl == null) error = Lang.t("Die neueste Version enthält keine APK.");
                }
            } catch (Exception e) {
                error = Lang.t("Keine Verbindung zu GitHub.");
            } finally {
                if (con != null) con.disconnect();
            }
            final String fError = error, fTag = tag, fNotes = notes, fUrl = apkUrl;
            main.post(() -> {
                if (gone()) return;
                if (fError != null) {
                    if (!silent) Toast.makeText(activity, fError, Toast.LENGTH_LONG).show();
                    return;
                }
                String current = installedVersion(activity);
                if (compare(fTag, current) <= 0) {
                    if (!silent) {
                        Toast.makeText(activity, "Freak Radio " + current + Lang.t(" ist aktuell."),
                                Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                String msg = Lang.t("Installiert: ") + current + Lang.t("\nNeu: ") + fTag.replaceFirst("^v", "");
                if (!fNotes.trim().isEmpty()) msg += "\n\n" + fNotes.trim();
                new AlertDialog.Builder(activity)
                        .setTitle(Lang.t("Update verfügbar"))
                        .setMessage(msg)
                        .setPositiveButton(Lang.t("Jetzt installieren"), (d, w) -> download(fUrl))
                        .setNegativeButton(Lang.t("Später"), null)
                        .show();
            });
        }).start();
    }

    private void download(String url) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        TextView label = new TextView(activity);
        label.setText(Lang.t("Lade Update …"));
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(label);
        box.addView(bar);
        AlertDialog dlg = new AlertDialog.Builder(activity)
                .setTitle("Freak Radio Update")
                .setView(box)
                .setCancelable(false)
                .show();

        new Thread(() -> {
            File dir = new File(activity.getCacheDir(), "updates");
            File apk = new File(dir, "Freak_Radio_Update.apk");
            boolean ok = false;
            HttpURLConnection con = null;
            try {
                dir.mkdirs();
                String next = url;
                // GitHub leitet auf einen anderen Server um: Weiterleitungen selbst folgen.
                for (int hop = 0; hop < 5; hop++) {
                    con = (HttpURLConnection) new URL(next).openConnection();
                    con.setInstanceFollowRedirects(false);
                    con.setConnectTimeout(15000);
                    con.setReadTimeout(30000);
                    con.setRequestProperty("User-Agent", "FreakRadioAndroid");
                    int code = con.getResponseCode();
                    if (code >= 300 && code < 400) {
                        next = con.getHeaderField("Location");
                        con.disconnect();
                        continue;
                    }
                    break;
                }
                if (con != null && con.getResponseCode() == 200) {
                    long total = con.getContentLengthLong();
                    try (InputStream in = con.getInputStream();
                         FileOutputStream out = new FileOutputStream(apk)) {
                        byte[] buf = new byte[16384];
                        long done = 0;
                        int n, lastPct = -1;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            done += n;
                            if (total > 0) {
                                int pct = (int) (done * 100 / total);
                                if (pct != lastPct) {
                                    lastPct = pct;
                                    main.post(() -> bar.setProgress(pct));
                                }
                            }
                        }
                    }
                    ok = apk.length() > 0;
                }
            } catch (Exception ignored) {
            } finally {
                if (con != null) con.disconnect();
            }
            final boolean fOk = ok;
            main.post(() -> {
                if (gone()) return;
                dlg.dismiss();
                if (!fOk) {
                    Toast.makeText(activity, Lang.t("Download fehlgeschlagen."), Toast.LENGTH_LONG).show();
                    return;
                }
                pendingApk = apk;
                install();
            });
        }).start();
    }

    /** Auch aus onResume aufrufen: nach Erlauben der Installationsquelle weitermachen. */
    void install() {
        if (pendingApk == null || !pendingApk.exists()) return;
        if (Build.VERSION.SDK_INT >= 26
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity)
                    .setTitle(Lang.t("Installation erlauben"))
                    .setMessage(Lang.t("Bitte im nächsten Fenster „Aus dieser Quelle zulassen“ ")
                            + Lang.t("einschalten und dann zurück zu Freak Radio gehen."))
                    .setPositiveButton(Lang.t("Weiter"), (d, w) -> activity.startActivity(
                            new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()))))
                    .setNegativeButton(Lang.t("Abbrechen"), (d, w) -> pendingApk = null)
                    .show();
            return;
        }
        File apk = pendingApk;
        pendingApk = null;
        Uri uri = FileProvider.getUriForFile(activity,
                activity.getPackageName() + ".updates", apk);
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(i);
    }

    /** Bildschirm inzwischen geschlossen oder neu aufgebaut (Farbe, Sprache): kein Fenster mehr zeigen. */
    private boolean gone() { return activity.isFinishing() || activity.isDestroyed(); }

    boolean hasPending() { return pendingApk != null; }
}
