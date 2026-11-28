package at.freak.radio;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_PERMS = 1;
    private static final int REQ_BACKUP_SAVE = 2;
    private static final int REQ_BACKUP_LOAD = 3;

    private static final int BG = Color.rgb(0x15, 0x17, 0x1C);
    private static final int CARD = Color.rgb(0x1E, 0x20, 0x27);
    private static final int BORDER = Color.rgb(0x3A, 0x3F, 0x4B);
    private static final int ACCENT = Color.rgb(0x1E, 0x6B, 0xB8);
    private static final int TEXT2 = Color.rgb(0xA9, 0xB0, 0xBC);

    private final Handler main = new Handler(Looper.getMainLooper());
    private ListenableFuture<MediaController> controllerFuture;
    private MediaController controller;
    private Updater updater;

    private TextView weatherView, cardTempView, stationView, titleView, statusView;
    private ImageView logoView;
    private Button playButton;
    private LinearLayout stationList;
    private final List<View> stationRows = new ArrayList<>();

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
            refresh();
        }
    };

    // ------------------------------------------------------------------ Lebenszyklus

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        setContentView(buildUi());
        updater = new Updater(this);
        rebuildStations();
        refresh();
        askPermissions();
        updater.check(true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        SessionToken token = new SessionToken(this, new ComponentName(this, RadioService.class));
        controllerFuture = new MediaController.Builder(this, token).buildAsync();
        controllerFuture.addListener(() -> {
            try {
                controller = controllerFuture.get();
                controller.addListener(playerListener);
                refresh();
            } catch (Exception e) {
                controller = null;
            }
        }, MoreExecutors.directExecutor());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (updater.hasPending()) updater.install();
        updateWeather();
    }

    @Override
    protected void onStop() {
        if (controller != null) controller.removeListener(playerListener);
        if (controllerFuture != null) MediaController.releaseFuture(controllerFuture);
        controller = null;
        super.onStop();
    }

    // ------------------------------------------------------------------ Oberflaeche

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable box(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(14));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private StateListDrawable focusable(int fill) {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable focused = box(fill, Color.WHITE);
        focused.setStroke(dp(2), Color.WHITE);
        s.addState(new int[] {android.R.attr.state_focused}, focused);
        s.addState(new int[] {android.R.attr.state_pressed}, box(ACCENT, 0));
        s.addState(new int[] {}, box(fill, BORDER));
        return s;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setBackground(focusable(CARD));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setOnClickListener(l);
        return b;
    }

    private View buildUi() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(BG);
        // Android 15+: App liegt unter Status- und Navigationsleiste -> Abstand halten
        screen.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottomInset, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                top = bars.top; bottomInset = bars.bottom; left = bars.left; right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottomInset = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(left, top, right, bottomInset);
            return insets;
        });
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        scroll.addView(root);

        // Kopf: Hahn, Name, Temperatur
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView rooster = new ImageView(this);
        rooster.setImageResource(R.drawable.radio_rooster);
        rooster.setAdjustViewBounds(true);
        head.addView(rooster, new LinearLayout.LayoutParams(dp(96), dp(57)));
        LinearLayout headText = new LinearLayout(this);
        headText.setOrientation(LinearLayout.VERTICAL);
        headText.setPadding(dp(12), 0, 0, 0);
        headText.addView(text("Freak Radio", 24, Color.WHITE, true));
        weatherView = text("", 15, TEXT2, false);
        weatherView.setOnClickListener(v -> {
            if (!Weather.hasPermission(this)) askPermissions(); else updateWeather();
        });
        headText.addView(weatherView);
        head.addView(headText, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(head);

        // Jetzt laeuft
        LinearLayout now = new LinearLayout(this);
        now.setOrientation(LinearLayout.VERTICAL);
        now.setBackground(box(CARD, BORDER));
        now.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(-1, -2);
        nowLp.topMargin = dp(16);
        root.addView(now, nowLp);

        LinearLayout info = new LinearLayout(this);
        info.setGravity(Gravity.CENTER_VERTICAL);
        logoView = new ImageView(this);
        logoView.setAdjustViewBounds(true);
        logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        info.addView(logoView, new LinearLayout.LayoutParams(dp(110), dp(80)));
        LinearLayout infoText = new LinearLayout(this);
        infoText.setOrientation(LinearLayout.VERTICAL);
        infoText.setPadding(dp(14), 0, 0, 0);
        stationView = text("", 19, Color.WHITE, true);
        titleView = text("", 15, TEXT2, false);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        statusView = text("", 13, ACCENT, false);
        infoText.addView(stationView);
        infoText.addView(titleView);
        infoText.addView(statusView);
        info.addView(infoText, new LinearLayout.LayoutParams(0, -2, 1));
        // Temperatur oben rechts in der Karte
        cardTempView = text("", 24, Color.WHITE, true);
        cardTempView.setGravity(Gravity.END | Gravity.TOP);
        cardTempView.setPadding(dp(8), 0, 0, 0);
        cardTempView.setOnClickListener(v -> updateWeather());
        LinearLayout.LayoutParams tempLp = new LinearLayout.LayoutParams(-2, -2);
        tempLp.gravity = Gravity.TOP;
        info.addView(cardTempView, tempLp);
        now.addView(info);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(14), 0, 0);
        Button prev = button("⏮", v -> step(-1));
        playButton = button("▶  Play", v -> toggle());
        playButton.setBackground(focusable(ACCENT));
        Button next = button("⏭", v -> step(1));
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(dp(64), dp(52));
        LinearLayout.LayoutParams mid = new LinearLayout.LayoutParams(0, dp(52), 1);
        mid.leftMargin = dp(10);
        mid.rightMargin = dp(10);
        controls.addView(prev, side);
        controls.addView(playButton, mid);
        controls.addView(next, new LinearLayout.LayoutParams(dp(64), dp(52)));
        now.addView(controls);

        // Sender
        TextView label = text("Sender", 17, Color.WHITE, true);
        label.setPadding(dp(4), dp(20), 0, dp(8));
        root.addView(label);
        stationList = new LinearLayout(this);
        stationList.setOrientation(LinearLayout.VERTICAL);
        root.addView(stationList);

        TextView hint = text("Lange drücken: Sender bearbeiten, verschieben oder löschen", 12,
                TEXT2, false);
        hint.setPadding(dp(4), dp(6), 0, 0);
        root.addView(hint);

        TextView ver = text("Version " + Updater.installedVersion(this), 12, TEXT2, false);
        ver.setPadding(dp(4), dp(16), 0, 0);
        root.addView(ver);

        // Unten fest: Einstellungen
        LinearLayout bottom = new LinearLayout(this);
        bottom.setPadding(dp(16), dp(8), dp(16), dp(16));
        Button settings = button("⚙  Einstellungen", v -> settings());
        bottom.addView(settings, new LinearLayout.LayoutParams(-1, dp(56)));
        screen.addView(bottom);
        return screen;
    }

    private int logoRes(Station s) {
        if (s.logo.isEmpty()) return R.drawable.radio_rooster;
        int id = getResources().getIdentifier(s.logo, "drawable", getPackageName());
        return id == 0 ? R.drawable.radio_rooster : id;
    }

    private void rebuildStations() {
        stationList.removeAllViews();
        stationRows.clear();
        List<Station> list = Store.stations(this);
        for (int i = 0; i < list.size(); i++) {
            final int index = i;
            Station s = list.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setFocusable(true);
            row.setClickable(true);
            ImageView logo = new ImageView(this);
            logo.setImageResource(logoRes(s));
            logo.setAdjustViewBounds(true);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(logo, new LinearLayout.LayoutParams(dp(84), dp(36)));
            TextView name = text(s.name, 17, Color.WHITE, false);
            name.setPadding(dp(14), 0, 0, 0);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.setOnClickListener(v -> playIndex(index));
            row.setOnLongClickListener(v -> {
                stationMenu(index);
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            stationList.addView(row, lp);
            stationRows.add(row);
        }
        refresh();
    }

    private void refresh() {
        if (stationView == null) return;
        List<Station> list = Store.stations(this);
        Station current = null;
        int index = Store.lastIndex(this);
        boolean active = false, buffering = false;
        CharSequence song = null, artist = null;
        byte[] art = null;
        if (controller != null && controller.getMediaItemCount() > 0) {
            MediaItem item = controller.getCurrentMediaItem();
            if (item != null) current = Store.find(this, item.mediaId);
            index = controller.getCurrentMediaItemIndex();
            active = controller.getPlayWhenReady()
                    && controller.getPlaybackState() != Player.STATE_IDLE
                    && controller.getPlaybackState() != Player.STATE_ENDED;
            buffering = active && controller.getPlaybackState() == Player.STATE_BUFFERING;
            MediaMetadata md = controller.getMediaMetadata();
            song = md.title;
            artist = md.artist;
            art = md.artworkData;
        }
        if (current == null && !list.isEmpty()) current = list.get(Math.min(Math.max(index, 0), list.size() - 1));
        if (current != null) {
            stationView.setText(current.name);
            Bitmap cover = null;
            if (active && art != null) {
                try { cover = BitmapFactory.decodeByteArray(art, 0, art.length); } catch (Exception ignored) { }
            }
            if (cover != null) logoView.setImageBitmap(cover);
            else logoView.setImageResource(logoRes(current));
            if (active && song != null && !TextUtils.equals(song, current.name)) {
                String who = artist == null ? "" : artist.toString().split("  ·  ")[0];
                titleView.setText(who.isEmpty() || who.equals(current.name) || song.toString().contains(who)
                        ? song : song + "\n" + who);
            } else {
                titleView.setText(active ? "Live" : "Bereit");
            }
        }
        statusView.setText(buffering ? "Verbinde …" : (active ? "● Läuft" : ""));
        playButton.setText(active ? "■  Stop" : "▶  Play");
        String currentId = current == null ? "" : current.id;
        for (int i = 0; i < stationRows.size() && i < list.size(); i++) {
            boolean on = active && list.get(i).id.equals(currentId);
            stationRows.get(i).setBackground(focusable(on ? ACCENT : CARD));
        }
    }

    // ------------------------------------------------------------------ Wiedergabe

    private void playIndex(int index) {
        if (controller == null) {
            Toast.makeText(this, "Player startet noch …", Toast.LENGTH_SHORT).show();
            return;
        }
        List<Station> list = Store.stations(this);
        if (list.isEmpty()) return;
        index = ((index % list.size()) + list.size()) % list.size();
        List<MediaItem> items = new ArrayList<>();
        for (Station s : list) items.add(new MediaItem.Builder().setMediaId(s.id).setUri(s.url).build());
        Store.setLastIndex(this, index);
        controller.setMediaItems(items, index, C.TIME_UNSET);
        controller.prepare();
        controller.play();
    }

    private void toggle() {
        if (controller == null) return;
        if (controller.getPlayWhenReady() && controller.getPlaybackState() != Player.STATE_IDLE) {
            controller.pause();
            controller.stop();
        } else if (controller.getMediaItemCount() > 0) {
            controller.prepare();
            controller.play();
        } else {
            playIndex(Store.lastIndex(this));
        }
    }

    private void step(int dir) {
        if (controller != null && controller.getMediaItemCount() > 1) {
            if (dir > 0) controller.seekToNextMediaItem(); else controller.seekToPreviousMediaItem();
            controller.prepare();
            controller.play();
        } else {
            playIndex(Store.lastIndex(this) + dir);
        }
    }

    // ------------------------------------------------------------------ Temperatur

    private void askPermissions() {
        List<String> perms = new ArrayList<>();
        if (!Weather.hasPermission(this)) perms.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!perms.isEmpty()) requestPermissions(perms.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) updateWeather();
    }

    @SuppressWarnings("MissingPermission")
    private void updateWeather() {
        String cached = Store.temperature(this);
        if (!Weather.hasPermission(this)) {
            if (cached != null) showTemp(cached);
            else showWeatherHint("🌡 Tippen: Standort für Temperatur freigeben");
            return;
        }
        if (cached != null) showTemp(cached); else showWeatherHint("🌡 Temperatur wird geladen …");
        new Thread(() -> {
            double[] loc = Weather.location(this);
            if (loc != null) {
                fetchWeather(loc[0], loc[1]);
            } else if (Build.VERSION.SDK_INT >= 30) {
                // Noch kein Standort bekannt: einmal aktiv bestimmen.
                main.post(() -> {
                    try {
                        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
                        String provider = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                                ? LocationManager.NETWORK_PROVIDER : LocationManager.GPS_PROVIDER;
                        lm.getCurrentLocation(provider, null, getMainExecutor(), l -> {
                            if (l == null) {
                                showWeatherHint("🌡 Standort nicht verfügbar");
                                return;
                            }
                            Store.setLocation(this, l.getLatitude(), l.getLongitude());
                            new Thread(() -> fetchWeather(l.getLatitude(), l.getLongitude())).start();
                        });
                    } catch (Exception e) {
                        showWeatherHint("🌡 Standort nicht verfügbar");
                    }
                });
            } else {
                main.post(() -> showWeatherHint("🌡 Standort nicht verfügbar"));
            }
        }).start();
    }

    /** Temperatur in der Karte zeigen; Kopfzeile nur fuer Hinweise nutzen. */
    private void showTemp(String t) {
        cardTempView.setText(t == null ? "" : "🌡 " + t);
        if (t != null) {
            weatherView.setText("");
            weatherView.setVisibility(View.GONE);
        }
    }

    private void showWeatherHint(String hint) {
        weatherView.setVisibility(View.VISIBLE);
        weatherView.setText(hint);
    }

    private void fetchWeather(double lat, double lon) {
        String t = Weather.fetch(lat, lon);
        main.post(() -> {
            if (t != null) {
                Store.setTemperature(this, t);
                showTemp(t);
            } else if (Store.temperature(this) == null) {
                String why = Weather.lastError;
                showWeatherHint("🌡 Temperatur nicht verfügbar"
                        + (why != null ? " (" + why + ")" : "") + " – tippen");
            }
        });
    }

    // ------------------------------------------------------------------ Sender bearbeiten

    private void stationMenu(int index) {
        List<Station> list = Store.stations(this);
        if (index < 0 || index >= list.size()) return;
        String[] items = {"Bearbeiten", "Nach oben", "Nach unten", "Löschen"};
        new AlertDialog.Builder(this)
                .setTitle(list.get(index).name)
                .setItems(items, (d, which) -> {
                    List<Station> l = new ArrayList<>(Store.stations(this));
                    if (which == 0) {
                        editStation(index);
                        return;
                    } else if (which == 1 && index > 0) {
                        l.add(index - 1, l.remove(index));
                    } else if (which == 2 && index < l.size() - 1) {
                        l.add(index + 1, l.remove(index));
                    } else if (which == 3) {
                        if (l.size() <= 1) {
                            Toast.makeText(this, "Mindestens ein Sender muss bleiben.",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        l.remove(index);
                    } else {
                        return;
                    }
                    Store.saveStations(this, l);
                    rebuildStations();
                })
                .show();
    }

    private void editStation(int index) {
        List<Station> list = Store.stations(this);
        Station old = index >= 0 && index < list.size() ? list.get(index) : null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText name = new EditText(this);
        name.setHint("Name");
        name.setSingleLine(true);
        EditText url = new EditText(this);
        url.setHint("https://stream-adresse");
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (old != null) {
            name.setText(old.name);
            url.setText(old.url);
        }
        box.addView(name);
        box.addView(url);
        new AlertDialog.Builder(this)
                .setTitle(old == null ? "Sender hinzufügen" : "Sender bearbeiten")
                .setView(box)
                .setPositiveButton("Speichern", (d, w) -> {
                    String n = name.getText().toString().trim();
                    String u = url.getText().toString().trim();
                    if (!u.startsWith("http://") && !u.startsWith("https://")) {
                        Toast.makeText(this, "Bitte eine Adresse mit http:// oder https:// eingeben.",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (n.isEmpty()) n = u;
                    List<Station> l = new ArrayList<>(Store.stations(this));
                    if (old == null) {
                        l.add(new Station("s" + System.currentTimeMillis(), n, u, ""));
                    } else {
                        l.set(index, new Station(old.id, n, u, old.logo));
                    }
                    Store.saveStations(this, l);
                    rebuildStations();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // ------------------------------------------------------------------ Sicherung

    private void backupSave() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "Freak_Radio_Backup.json");
        try {
            startActivityForResult(i, REQ_BACKUP_SAVE);
        } catch (Exception e) {
            Toast.makeText(this, "Dateiauswahl nicht verfügbar.", Toast.LENGTH_LONG).show();
        }
    }

    private void backupLoad() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            startActivityForResult(i, REQ_BACKUP_LOAD);
        } catch (Exception e) {
            Toast.makeText(this, "Dateiauswahl nicht verfügbar.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_BACKUP_SAVE) {
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                out.write(Store.backupJson(this).getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this, "Sicherung gespeichert.", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Speichern fehlgeschlagen.", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_BACKUP_LOAD) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                List<Station> list = Store.parse(Weather.readAll(in));
                if (list.isEmpty()) {
                    Toast.makeText(this, "Keine Sender in der Datei gefunden.", Toast.LENGTH_LONG).show();
                    return;
                }
                Store.saveStations(this, list);
                rebuildStations();
                Toast.makeText(this, list.size() + " Sender geladen.", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Laden fehlgeschlagen.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void settings() {
        String[] items = {
                "＋  Sender hinzufügen",
                "⟳  Nach Updates suchen",
                "🌡  Temperatur aktualisieren",
                "💾  Sicherung speichern",
                "📂  Sicherung laden",
                "ⓘ  Über Freak Radio"};
        new AlertDialog.Builder(this)
                .setTitle("Einstellungen")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: editStation(-1); break;
                        case 1: updater.check(false); break;
                        case 2:
                            if (!Weather.hasPermission(this)) askPermissions(); else updateWeather();
                            break;
                        case 3: backupSave(); break;
                        case 4: backupLoad(); break;
                        default: about(); break;
                    }
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void about() {
        new AlertDialog.Builder(this)
                .setTitle("Über Freak Radio")
                .setMessage("Freak Radio " + Updater.installedVersion(this)
                        + "\n\nAndroid-Version nach dem Freak-Radio-Dreambox-Plugin."
                        + "\n\nAndroid Auto: Sender, Titel, Logo und Temperatur in der Medienkarte."
                        + "\nTemperatur: Open-Meteo.com (Standort ungefähr)."
                        + "\nUpdates: github.com/" + Updater.REPO)
                .setPositiveButton("OK", null)
                .show();
    }
}
