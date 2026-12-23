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
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
import java.util.Random;

public class MainActivity extends Activity {
    private static final int REQ_PERMS = 1;
    private static final int REQ_CAR_LOCATION = 4;
    private static final int REQ_BACKUP_SAVE = 2;
    private static final int REQ_BACKUP_LOAD = 3;

    // Colour scheme like Freak Radio on the TV: Dunkel / Hell (settings → 🎨 Farbe), set by applyTheme().
    private static int BG = Color.rgb(0x15, 0x17, 0x1C);
    private static int CARD = Color.rgb(0x1E, 0x20, 0x27);
    private static int BORDER = Color.rgb(0x3A, 0x3F, 0x4B);
    private static final int ACCENT = Color.rgb(0x1E, 0x6B, 0xB8);
    private static int TEXT2 = Color.rgb(0xA9, 0xB0, 0xBC);
    /** Main text colour: white on Dunkel, near black on Hell. */
    private static int TEXT = Color.WHITE;
    private static final String[] THEMES = {"dark", "light"};

    private final Handler main = new Handler(Looper.getMainLooper());
    private ListenableFuture<MediaController> controllerFuture;
    private MediaController controller;
    private Updater updater;

    private TextView weatherView, cardTempView, stationView, titleView, statusView;
    private ImageView logoView;
    private Button playButton;
    private LinearLayout stationList;
    private final List<View> stationRows = new ArrayList<>();

    // Bildschirmschoner
    private static final int[] SAVER_DELAYS = {0, 10, 20, 30, 60, 120};
    private FrameLayout saverView;
    private LinearLayout saverBox;
    private ImageView saverImage;
    private TextView saverClock, saverStation, saverTrack, saverTemp, saverHint;
    private final Random random = new Random();
    private boolean resumed;
    private final Runnable saverStart = this::showSaver;
    private final Runnable saverTick = new Runnable() {
        @Override public void run() {
            if (saverView.getVisibility() != View.VISIBLE) return;
            saverClock.setText(new java.text.SimpleDateFormat("HH:mm",
                    java.util.Locale.GERMANY).format(new java.util.Date()));
            main.postDelayed(this, 1000);
        }
    };
    private final Runnable saverMove = new Runnable() {
        @Override public void run() {
            if (saverView.getVisibility() != View.VISIBLE) return;
            moveSaverBox(true);
            main.postDelayed(this, 12000);
        }
    };

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
            refresh();
        }
    };

    // ------------------------------------------------------------------ Lebenszyklus

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.init(this);
        applyTheme();
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (light()) {   // dark clock and icons in the status bar on the light background
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
        }
        FrameLayout frame = new FrameLayout(this);
        frame.addView(buildUi(), new FrameLayout.LayoutParams(-1, -1));
        frame.addView(buildSaver(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);
        updater = new Updater(this);
        rebuildStations();
        refresh();
        askPermissions();
        updater.check(true);
        // not into the music: the radio may already be playing (for example in the car)
        if (savedInstanceState == null && !RadioService.playing && !RadioService.carConnected) playStartSound();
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
        resumed = true;
        scheduleSaver();
        if (updater.hasPending()) updater.install();
        updateWeather();
    }

    @Override
    protected void onPause() {
        resumed = false;
        main.removeCallbacks(saverStart);
        hideSaver();
        super.onPause();
    }

    @Override
    protected void onStop() {
        // Left with Zurück (the app is closed, not just in the background): the radio stops.
        // Home key and screen off keep it playing; recreate() (language, colour) does not count.
        // In the car it goes on as well: the car screen is still using it.
        if (isFinishing() && !isChangingConfigurations() && controller != null && !RadioService.carConnected) {
            controller.pause();
            controller.stop();
        }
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
        GradientDrawable focused = box(fill, TEXT);
        focused.setStroke(dp(2), TEXT);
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
        b.setTextColor(TEXT);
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
        // Wide logo like on the TV: rooster with radio, Freak4all, "Freak Radio" between red lines, version.
        ImageView rooster = new ImageView(this);
        rooster.setImageBitmap(wideLogo());
        rooster.setAdjustViewBounds(true);
        rooster.setScaleType(ImageView.ScaleType.FIT_START);
        rooster.setContentDescription("Freak Radio " + Updater.installedVersion(this));
        head.addView(rooster, new LinearLayout.LayoutParams(-2, dp(72)));   // like the Freak Player logo
        LinearLayout headText = new LinearLayout(this);
        headText.setOrientation(LinearLayout.VERTICAL);
        headText.setPadding(dp(12), 0, 0, 0);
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
        stationView = text("", 19, TEXT, true);
        titleView = text("", 15, TEXT2, false);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        statusView = text("", 13, ACCENT, false);
        infoText.addView(stationView);
        infoText.addView(titleView);
        infoText.addView(statusView);
        info.addView(infoText, new LinearLayout.LayoutParams(0, -2, 1));
        // Temperatur oben rechts in der Karte
        cardTempView = text("", 24, TEXT, true);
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
        playButton.setTextColor(Color.WHITE);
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
        TextView label = text(Lang.t("Sender"), 17, TEXT, true);
        label.setPadding(dp(4), dp(20), 0, dp(8));
        root.addView(label);
        stationList = new LinearLayout(this);
        stationList.setOrientation(LinearLayout.VERTICAL);
        root.addView(stationList);

        TextView hint = text(Lang.t("Lange drücken: Sender bearbeiten, verschieben oder löschen"), 12,
                TEXT2, false);
        hint.setPadding(dp(4), dp(6), 0, 0);
        root.addView(hint);

        TextView ver = text("Version " + Updater.installedVersion(this), 12, TEXT2, false);
        ver.setPadding(dp(4), dp(16), 0, 0);
        root.addView(ver);

        // Unten fest: Einstellungen
        LinearLayout bottom = new LinearLayout(this);
        bottom.setPadding(dp(16), dp(8), dp(16), dp(16));
        Button settings = button(Lang.t("⚙  Einstellungen"), v -> { menuBack = null; settings(); });
        bottom.addView(settings, new LinearLayout.LayoutParams(-1, dp(56)));
        screen.addView(bottom);
        return screen;
    }

    private int logoRes(Station s) {
        if (s.logo.isEmpty()) return themeLogo();
        int id = getResources().getIdentifier(s.logo, "drawable", getPackageName());
        return id == 0 ? themeLogo() : id;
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
            row.addView(logo, new LinearLayout.LayoutParams(dp(52), dp(52)));
            TextView name = text(s.name, 17, TEXT, false);
            row.setTag(name);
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
                String who = artistName(artist);
                titleView.setText(who.isEmpty() || who.equals(current.name) || song.toString().contains(who)
                        ? song : song + "\n" + who);
            } else {
                titleView.setText(active ? "Live" : Lang.t("Bereit"));
            }
        }
        statusView.setText(buffering ? Lang.t("Verbinde …") : (active ? Lang.t("● Läuft") : ""));
        updateSaverContent(current, active, song, artist, art);
        // Waehrend der Wiedergabe Bildschirm anlassen, damit der Schoner laufen kann
        if (active && Store.saverDelay(this) > 0) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        playButton.setText(active ? "■  Stop" : "▶  Play");
        String currentId = current == null ? "" : current.id;
        for (int i = 0; i < stationRows.size() && i < list.size(); i++) {
            boolean on = active && list.get(i).id.equals(currentId);
            stationRows.get(i).setBackground(focusable(on ? ACCENT : CARD));
            Object name = stationRows.get(i).getTag();   // white on the blue bar, otherwise the scheme
            if (name instanceof TextView) ((TextView) name).setTextColor(on ? Color.WHITE : TEXT);
        }
    }

    // ------------------------------------------------------------------ Bildschirmschoner

    private View buildSaver() {
        saverView = new FrameLayout(this);
        saverView.setBackgroundColor(BG);
        saverView.setVisibility(View.GONE);
        saverBox = new LinearLayout(this);
        saverBox.setOrientation(LinearLayout.VERTICAL);
        saverBox.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView saverLogo = new ImageView(this);
        saverLogo.setImageBitmap(wideLogo());
        saverLogo.setAdjustViewBounds(true);
        saverLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams saverLogoLp = new LinearLayout.LayoutParams(-2, dp(58));
        saverLogoLp.bottomMargin = dp(12);
        saverBox.addView(saverLogo, saverLogoLp);
        saverImage = new ImageView(this);
        saverImage.setAdjustViewBounds(true);
        saverImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        saverBox.addView(saverImage, new LinearLayout.LayoutParams(dp(200), dp(200)));
        saverClock = text("", 56, TEXT, true);
        saverClock.setGravity(Gravity.CENTER);
        saverClock.setPadding(0, dp(10), 0, 0);
        saverStation = text("", 18, TEXT, true);
        saverStation.setGravity(Gravity.CENTER);
        saverTrack = text("", 16, TEXT2, false);
        saverTrack.setGravity(Gravity.CENTER);
        saverTrack.setMaxLines(2);
        saverTrack.setEllipsize(TextUtils.TruncateAt.END);
        saverTemp = text("", 18, TEXT, false);
        saverTemp.setGravity(Gravity.CENTER);
        saverBox.addView(saverClock);
        saverBox.addView(saverStation);
        saverBox.addView(saverTrack, new LinearLayout.LayoutParams(dp(280), -2));
        saverBox.addView(saverTemp);
        saverView.addView(saverBox, new FrameLayout.LayoutParams(-2, -2));
        saverHint = text(Lang.t("Taste drücken oder Bildschirm berühren"), 13, TEXT2, false);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hintLp.bottomMargin = dp(32);
        saverView.addView(saverHint, hintLp);
        return saverView;
    }

    private void scheduleSaver() {
        main.removeCallbacks(saverStart);
        int delay = Store.saverDelay(this);
        if (resumed && delay > 0) main.postDelayed(saverStart, delay * 1000L);
    }

    private void showSaver() {
        if (!resumed || saverView.getVisibility() == View.VISIBLE) return;
        refresh();
        saverView.setAlpha(0f);
        saverView.setVisibility(View.VISIBLE);
        saverView.animate().alpha(1f).setDuration(600).start();
        saverHint.setAlpha(1f);
        saverHint.animate().alpha(0f).setStartDelay(4000).setDuration(1000).start();
        saverView.post(() -> moveSaverBox(false));
        main.removeCallbacks(saverTick);
        main.removeCallbacks(saverMove);
        main.post(saverTick);
        main.postDelayed(saverMove, 12000);
    }

    private void hideSaver() {
        if (saverView == null || saverView.getVisibility() != View.VISIBLE) return;
        saverView.animate().cancel();
        saverView.setVisibility(View.GONE);
        main.removeCallbacks(saverTick);
        main.removeCallbacks(saverMove);
    }

    /** Inhalt wandert, damit sich nichts einbrennt. */
    private void moveSaverBox(boolean animate) {
        int w = saverView.getWidth() - saverBox.getWidth();
        int h = saverView.getHeight() - saverBox.getHeight();
        float x = w > 0 ? random.nextInt(w) : 0;
        float y = h > 0 ? random.nextInt(h) : 0;
        if (animate) saverBox.animate().x(x).y(y).setDuration(2500).start();
        else { saverBox.setX(Math.max(w / 2f, 0)); saverBox.setY(Math.max(h / 2f, 0)); }
    }

    private void updateSaverContent(Station current, boolean active, CharSequence song,
                                    CharSequence artist, byte[] art) {
        if (saverView == null) return;
        Bitmap cover = null;
        if (active && art != null) {
            try { cover = BitmapFactory.decodeByteArray(art, 0, art.length); } catch (Exception ignored) { }
        }
        if (cover != null) saverImage.setImageBitmap(cover);
        else if (current != null) saverImage.setImageResource(logoRes(current));
        else saverImage.setImageResource(themeLogo());
        saverStation.setText(current == null ? "Freak Radio" : current.name);
        String track = "";
        if (active && song != null && current != null && !TextUtils.equals(song, current.name)) {
            String who = artistName(artist);
            track = who.isEmpty() || who.equals(current.name) || song.toString().contains(who)
                    ? song.toString() : who + " – " + song;
        }
        saverTrack.setText(track);
        saverTrack.setVisibility(track.isEmpty() ? View.GONE : View.VISIBLE);
        String t = Store.temperature(this);
        saverTemp.setText(t == null ? "" : weatherText(t, false));
        setWeatherIcon(saverTemp, t == null ? 0 : 22);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (saverView != null && saverView.getVisibility() == View.VISIBLE) {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                hideSaver();
                scheduleSaver();
            }
            return true;
        }
        if (ev.getAction() == MotionEvent.ACTION_DOWN) scheduleSaver();
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        int code = ev.getKeyCode();
        boolean media = code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE;
        if (!media && saverView != null && saverView.getVisibility() == View.VISIBLE) {
            if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                hideSaver();
                scheduleSaver();
            }
            return true;
        }
        scheduleSaver();
        return super.dispatchKeyEvent(ev);
    }

    private String saverLabel(int sec) {
        return sec == 0 ? Lang.t("Aus") : Lang.f("%d Sekunden", sec);
    }

    private void chooseSaverDelay() {
        String[] labels = new String[SAVER_DELAYS.length];
        int checked = 0;
        for (int i = 0; i < SAVER_DELAYS.length; i++) {
            labels[i] = saverLabel(SAVER_DELAYS[i]);
            if (SAVER_DELAYS[i] == Store.saverDelay(this)) checked = i;
        }
        menuList(Lang.t("Bildschirmschoner nach"), labels, checked, which -> {
            Store.setSaverDelay(this, SAVER_DELAYS[which]);
            scheduleSaver();
            refresh();
            settings();
        });
    }

    /** Interpret aus "1 °C  ·  Interpret" (oder nur "Interpret"). */
    private static String artistName(CharSequence artist) {
        if (artist == null) return "";
        String[] parts = artist.toString().split("  ·  ");
        String last = parts[parts.length - 1];
        return last.endsWith("°C") ? "" : last;
    }

    // ------------------------------------------------------------------ Wiedergabe

    private void playIndex(int index) {
        if (controller == null) {
            Toast.makeText(this, Lang.t("Player startet noch …"), Toast.LENGTH_SHORT).show();
            return;
        }
        List<Station> list = Store.stations(this);
        if (list.isEmpty()) return;
        index = ((index % list.size()) + list.size()) % list.size();
        List<MediaItem> items = new ArrayList<>();
        for (Station s : list) items.add(new MediaItem.Builder().setMediaId(s.id).setUri(s.url).build());
        Store.setLast(this, list.get(index).id, index);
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
        if (requestCode == REQ_PERMS || requestCode == REQ_CAR_LOCATION) updateWeather();
    }

    @SuppressWarnings("MissingPermission")
    private void updateWeather() {
        String cached = Store.temperature(this);
        if (!Weather.hasPermission(this)) {
            if (cached != null) showTemp(cached);
            else showWeatherHint(Lang.t("🌡 Tippen: Standort für Temperatur freigeben"));
            return;
        }
        if (cached != null) showTemp(cached); else showWeatherHint(Lang.t("🌡 Temperatur wird geladen …"));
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
                                showWeatherHint(Lang.t("🌡 Standort nicht verfügbar"));
                                return;
                            }
                            Store.setLocation(this, l.getLatitude(), l.getLongitude());
                            new Thread(() -> fetchWeather(l.getLatitude(), l.getLongitude())).start();
                        });
                    } catch (Exception e) {
                        showWeatherHint(Lang.t("🌡 Standort nicht verfügbar"));
                    }
                });
            } else {
                main.post(() -> showWeatherHint(Lang.t("🌡 Standort nicht verfügbar")));
            }
        }).start();
    }

    /** Temperatur in der Karte zeigen; Kopfzeile nur fuer Hinweise nutzen. */
    private void showTemp(String t) {
        cardTempView.setText(t == null ? "" : weatherText(t, true));
        setWeatherIcon(cardTempView, t == null ? 0 : 26);
        if (t != null) {
            weatherView.setText("");
            weatherView.setVisibility(View.GONE);
        }
    }

    /** "-9 °C" mit kurzer Beschreibung ("Nebel"); ohne Wettercode wie bisher mit Thermometer. */
    private CharSequence weatherText(String t, boolean twoLines) {
        int code = Store.weatherCode(this);
        String words = code < 0 ? "" : Weather.describe(code, Store.weatherDay(this));
        if (code < 0) return "🌡 " + t;
        if (words.isEmpty()) return t;
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(t);
        b.append(twoLines ? "\n" : "  ·  ");
        int from = b.length();
        b.append(words);
        if (twoLines) b.setSpan(new android.text.style.RelativeSizeSpan(0.55f), from, b.length(), 0);
        b.setSpan(new android.text.style.ForegroundColorSpan(TEXT2), from, b.length(), 0);
        return b;
    }

    /** Selbst gezeichnetes Wettersymbol links neben der Temperatur (0 = keins). */
    private void setWeatherIcon(TextView view, int sizeDp) {
        int code = Store.weatherCode(this);
        if (sizeDp <= 0 || code < 0) {
            view.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
            return;
        }
        android.graphics.drawable.BitmapDrawable icon = new android.graphics.drawable.BitmapDrawable(
                getResources(), Weather.icon(code, Store.weatherDay(this), dp(sizeDp)));
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
        view.setCompoundDrawablePadding(dp(6));
    }

    private void showWeatherHint(String hint) {
        weatherView.setVisibility(View.VISIBLE);
        weatherView.setText(hint);
    }

    private void fetchWeather(double lat, double lon) {
        String t = Weather.fetch(lat, lon);
        int code = Weather.lastCode;
        boolean day = Weather.lastDay;
        main.post(() -> {
            if (t != null) {
                Store.setWeatherCode(this, code, day);
                Store.setTemperature(this, t);
                showTemp(t);
            } else if (Store.temperature(this) == null) {
                String why = Weather.lastError;
                showWeatherHint(Lang.t("🌡 Temperatur nicht verfügbar")
                        + (why != null ? " (" + why + ")" : "") + Lang.t(" – tippen"));
            }
        });
    }

    // ------------------------------------------------------------------ Sender bearbeiten

    private void stationMenu(int index) {
        List<Station> list = Store.stations(this);
        if (index < 0 || index >= list.size()) return;
        String[] items = {"✎  " + Lang.t("Bearbeiten"), "▲  " + Lang.t("Nach oben"),
                "▼  " + Lang.t("Nach unten"), "🗑  " + Lang.t("Löschen")};
        menuBack = null;
        menuList(list.get(index).name, items, -1, which -> {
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
                    Toast.makeText(this, Lang.t("Mindestens ein Sender muss bleiben."),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                confirmDelete(index);
                return;
            } else {
                return;
            }
            Store.saveStations(this, l);
            rebuildStations();
        });
    }

    /** One tap on Löschen is not enough: ask first. */
    private void confirmDelete(int index) {
        List<Station> list = Store.stations(this);
        if (index < 0 || index >= list.size()) return;
        final String id = list.get(index).id;
        String[] items = {"↩  " + Lang.t("Abbrechen"), "🗑  " + Lang.t("Löschen") + "  ·  " + list.get(index).name};
        menuList(Lang.t("Sender wirklich löschen?"), items, -1, which -> {
            if (which != 1) return;
            List<Station> l = new ArrayList<>(Store.stations(this));
            for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(id)) { l.remove(i); break; }
            Store.saveStations(this, l);
            rebuildStations();
        });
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
                .setTitle(old == null ? Lang.t("Sender hinzufügen") : Lang.t("Sender bearbeiten"))
                .setView(box)
                .setPositiveButton(Lang.t("Speichern"), (d, w) -> {
                    String n = name.getText().toString().trim();
                    String u = url.getText().toString().trim();
                    if (!u.startsWith("http://") && !u.startsWith("https://")) {
                        Toast.makeText(this, Lang.t("Bitte eine Adresse mit http:// oder https:// eingeben."),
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
                .setNegativeButton(Lang.t("Abbrechen"), null)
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
            Toast.makeText(this, Lang.t("Dateiauswahl nicht verfügbar."), Toast.LENGTH_LONG).show();
        }
    }

    private void backupLoad() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            startActivityForResult(i, REQ_BACKUP_LOAD);
        } catch (Exception e) {
            Toast.makeText(this, Lang.t("Dateiauswahl nicht verfügbar."), Toast.LENGTH_LONG).show();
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
                Toast.makeText(this, Lang.t("Sicherung gespeichert."), Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, Lang.t("Speichern fehlgeschlagen."), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_BACKUP_LOAD) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                List<Station> list = Store.parse(Weather.readAll(in));
                if (list.isEmpty()) {
                    Toast.makeText(this, Lang.t("Keine Sender in der Datei gefunden."), Toast.LENGTH_LONG).show();
                    return;
                }
                menuBack = null;
                String[] items = {"↩  " + Lang.t("Abbrechen"),
                        "♻  " + Lang.t("Jetzige Senderliste ersetzen") + "  ·  " + list.size() + " " + Lang.t("Sender")};
                menuList(Lang.t("Sicherung wirklich einlesen?"), items, -1, which -> {
                    if (which != 1) return;
                    Store.saveStations(this, list);
                    rebuildStations();
                    Toast.makeText(this, list.size() + Lang.t(" Sender geladen."), Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                Toast.makeText(this, Lang.t("Laden fehlgeschlagen."), Toast.LENGTH_LONG).show();
            }
        }
    }

    /** Settings – same order, symbols and look as Freak Radio on the TV. */
    private void settings() {
        String temp = Store.temperature(this);
        String[] items = {
                "＋  " + Lang.t("Sender hinzufügen"),
                "⏱  " + Lang.t("Bildschirmschoner nach: ") + saverLabel(Store.saverDelay(this)),
                "⛅  " + Lang.t("Temperatur aktualisieren") + (temp == null ? "" : "  ·  " + temp),
                "🚗  " + Lang.t("Temperatur im Auto: ") + (Weather.hasBackground(this) ? Lang.t("fährt mit") : Lang.t("letzter Ort")),
                "🔤  " + Lang.t("Menüs: ") + (compactMenus() ? Lang.t("klein") : Lang.t("normal")),
                "🐓  " + Lang.t("Start-Ton (Kikeriki): ") + (Store.prefs(this).getBoolean("start_sound", true) ? Lang.t("An") : Lang.t("Aus")),
                "💾  " + Lang.t("Sicherung speichern"),
                "♻  " + Lang.t("Sicherung wiederherstellen"),
                "▶  " + Lang.t("Bildschirmschoner jetzt starten"),
                "🌐  Sprache / Language: " + Lang.name(),
                "🎨  " + Lang.t("Farbe: ") + themeName(theme()),
                "⬇  " + Lang.t("Nach Update suchen") + "  ·  " + Updater.installedVersion(this),
                "ⓘ  " + Lang.t("Über Freak Radio")};
        menuList(Lang.t("Freak Radio – Einstellungen"), items, -1, which -> {
            switch (which) {
                case 0: editStation(-1); break;
                case 1: chooseSaverDelay(); break;
                case 2:
                    if (!Weather.hasPermission(this)) askPermissions(); else updateWeather();
                    break;
                case 3: carTemperature(); break;
                case 4:
                    Store.prefs(this).edit().putBoolean("menus_compact", !compactMenus()).apply();
                    settings();
                    break;
                case 5:
                    boolean on = !Store.prefs(this).getBoolean("start_sound", true);
                    Store.prefs(this).edit().putBoolean("start_sound", on).apply();
                    if (on) playStartSound();
                    settings();
                    break;
                case 6: backupSave(); break;
                case 7: backupLoad(); break;
                case 8: main.postDelayed(this::showSaver, 300); break;
                case 9: chooseLanguage(); break;
                case 10: chooseTheme(); break;
                case 11: updater.check(false); break;
                default: about(); break;
            }
        });
    }

    /** In the car the app is not open: Android gives the place then only with "Immer erlauben". */
    private void carTemperature() {
        if (!Weather.hasPermission(this)) { askPermissions(); return; }
        boolean on = Weather.hasBackground(this);
        AlertDialog.Builder box = new AlertDialog.Builder(this)
                .setTitle(Lang.t("Temperatur im Auto"))
                .setMessage(on ? Lang.t("Die Temperatur fährt mit: Sie gilt für den Ort, an dem du gerade bist.")
                        : Lang.t("Im Auto gilt die Temperatur für den Ort, an dem du die App zuletzt am Handy offen hattest.\n\nDamit sie mitfährt, wähle beim Standort „Immer zulassen“. Der Standort wird nur für das Wetter verwendet."));
        if (on || Build.VERSION.SDK_INT < 29) {
            box.setPositiveButton("OK", null).show();
            return;
        }
        box.setPositiveButton(Lang.t("Weiter"), (d, w) -> requestPermissions(
                        new String[] {Manifest.permission.ACCESS_BACKGROUND_LOCATION}, REQ_CAR_LOCATION))
                .setNegativeButton(Lang.t("Abbrechen"), null).show();
    }

    /** Deutsch / English; the screen is rebuilt in the new language. */
    private void chooseLanguage() {
        menuList("Sprache / Language", new String[]{"Deutsch", "English"}, Lang.english ? 1 : 0, which -> {
            if ((which == 1) == Lang.english) { settings(); return; }
            Lang.set(this, which == 1);
            recreate();
        });
    }

    /** Dunkel / Hell; the screen is rebuilt (the radio keeps playing in its service). */
    private void chooseTheme() {
        String[] names = new String[THEMES.length];
        for (int i = 0; i < THEMES.length; i++) names[i] = themeName(THEMES[i]);
        menuList(Lang.t("Farbe"), names, java.util.Arrays.asList(THEMES).indexOf(theme()), which -> {
            if (THEMES[which].equals(theme())) { settings(); return; }
            Store.prefs(this).edit().putString("theme", THEMES[which]).apply();
            recreate();
        });
    }

    private String theme() {
        String t = Store.prefs(this).getString("theme", "dark");
        return "light".equals(t) ? "light" : "dark";
    }

    private boolean light() { return "light".equals(theme()); }

    private static String themeName(String theme) {
        return "light".equals(theme) ? Lang.t("Hell") : Lang.t("Dunkel");
    }

    /** Colours of the chosen scheme (same values as Freak Radio on the TV). */
    private void applyTheme() {
        if (light()) {
            BG = Color.rgb(233, 230, 238); CARD = Color.rgb(250, 249, 252); BORDER = Color.rgb(205, 200, 212);
            TEXT = Color.rgb(25, 28, 36); TEXT2 = Color.rgb(85, 92, 105);
        } else {
            BG = Color.rgb(0x15, 0x17, 0x1C); CARD = Color.rgb(0x1E, 0x20, 0x27); BORDER = Color.rgb(0x3A, 0x3F, 0x4B);
            TEXT = Color.WHITE; TEXT2 = Color.rgb(0xA9, 0xB0, 0xBC);
        }
        Weather.onLight = light();   // weather symbol: clouds get an outline on the light background
    }

    private boolean compactMenus() { return Store.prefs(this).getBoolean("menus_compact", false); }

    /** Tall Freak4all logo with radio: white lettering on Dunkel, dark lettering on Hell. */
    private int themeLogo() { return light() ? R.drawable.freak_radio_logo_light : R.drawable.freak_radio_logo_dark; }

    /** Wide logo of the scheme with the installed version written under "Freak Radio". */
    private Bitmap wideLogo() {
        Bitmap base = BitmapFactory.decodeResource(getResources(),
                light() ? R.drawable.freak_radio_wide_light : R.drawable.freak_radio_wide_dark);
        Bitmap out = base.copy(Bitmap.Config.ARGB_8888, true);
        float scale = out.getWidth() / 640f;   // picture made at 640 x 287, like the Freak Player logo
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));
        paint.setTextSize(46 * scale);
        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
        paint.setColor(light() ? Color.rgb(110, 116, 128) : Color.rgb(201, 205, 211));
        new android.graphics.Canvas(out).drawText(Updater.installedVersion(this), 451 * scale, 258 * scale, paint);
        return out;
    }

    // ---- Kikeriki beim Start (wie am TV): fertiger PCM-Ton, eigener Audio-Thread ----
    private void playStartSound() {
        if (!Store.prefs(this).getBoolean("start_sound", true)) return;
        final android.content.Context app = getApplicationContext();
        Thread audio = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            android.media.AudioTrack track = null;
            try (InputStream in = app.getResources().openRawResource(R.raw.kikeriki_pcm)) {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(400000);
                byte[] chunk = new byte[16384];
                int read;
                while ((read = in.read(chunk)) > 0) bytes.write(chunk, 0, read);
                byte[] pcm = bytes.toByteArray();
                if (pcm.length < 4) return;
                track = new android.media.AudioTrack(
                        new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                        new android.media.AudioFormat.Builder()
                                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(44100)
                                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build(),
                        pcm.length, android.media.AudioTrack.MODE_STATIC,
                        android.media.AudioManager.AUDIO_SESSION_ID_GENERATE);
                track.write(pcm, 0, pcm.length);
                track.setVolume(0.8f);
                track.play();
                Thread.sleep(pcm.length / 2L * 1000L / 44100L + 400);
            } catch (Throwable ignored) {
            } finally {
                if (track != null) { try { track.stop(); } catch (Throwable ignored) { } track.release(); }
            }
        }, "kikeriki");
        audio.setDaemon(true);
        audio.start();
    }

    // ------------------------------------------------------------------ Menüs (wie am TV)

    /** An open menu window, so the same menu shown again can be updated in place. */
    private static final class OpenMenu {
        String title, theme; boolean small; String[][] items; int[] checked;
        java.util.function.IntConsumer[] pick; android.widget.BaseAdapter adapter; android.app.Dialog dialog;
    }
    /** Menu whose entry was just chosen (it may be shown again with new values). */
    private OpenMenu menuHandoff;
    /** Reopens the menu a sub menu was chosen from (null for the first one). */
    private Runnable menuBack;

    /**
     * Menu window like Freak Radio on the TV: rounded card in the scheme's colours, name left,
     * value right, the blue bar fixed in the middle (the entries run under it), whole rows only,
     * Zurück back to the menu before, a switch changes in the open window (nothing jumps).
     */
    private void menuList(String title, String[] items, int checked, java.util.function.IntConsumer pick) {
        OpenMenu same = menuHandoff;
        if (same != null && same.dialog.isShowing() && same.title.equals(title) && same.theme.equals(theme())
                && same.small == compactMenus()
                && same.items[0].length == items.length) {
            menuHandoff = null;
            same.items[0] = items; same.checked[0] = checked; same.pick[0] = pick;
            same.adapter.notifyDataSetChanged();
            return;
        }
        final boolean small = compactMenus();
        final Runnable back = menuBack;
        menuBack = null;
        final String memoryKey = "menu_pos_" + title.replaceAll("[^A-Za-z]", "");
        final String[][] itemsNow = {items};
        final int[] checkedNow = {checked};
        final java.util.function.IntConsumer[] pickNow = {pick};
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(CARD);
        shape.setCornerRadius(dp(22));
        shape.setStroke(dp(2), BORDER);
        card.setBackground(shape);
        card.setPadding(dp(12), dp(12), dp(12), dp(10));
        TextView head = text(title, small ? 16 : 19, TEXT, true);
        head.setPadding(dp(8), 0, dp(8), dp(8));
        card.addView(head);
        View topLine = new View(this);
        topLine.setBackgroundColor(BORDER);
        card.addView(topLine, new LinearLayout.LayoutParams(-1, 1));
        final int rowHeight = dp(small ? 40 : 50);
        final int gap = dp(3);
        final int[] marked = {0};
        final android.widget.ListView list = new android.widget.ListView(this) {
            @Override protected void layoutChildren() {
                super.layoutChildren();
                for (int i = 0; i < getChildCount(); i++)
                    paintMenuRow(getChildAt(i), getFirstVisiblePosition() + i == marked[0]);
            }
        };
        list.setDivider(new android.graphics.drawable.ColorDrawable(0x00000000));
        list.setDividerHeight(gap);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0x00000000));
        list.setVerticalScrollBarEnabled(false);
        list.setPadding(0, dp(6), 0, dp(6));
        list.setClipToPadding(false);
        final android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
            @Override public int getCount() { return itemsNow[0].length; }
            @Override public Object getItem(int position) { return itemsNow[0][position]; }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                String item = itemsNow[0][position];
                String label = item, value = "";
                int split = item.indexOf("  ·  ");
                if (split < 0) split = item.indexOf(": ");
                if (split > 0) {
                    label = item.substring(0, split).trim();
                    value = item.substring(split + (item.startsWith("  ·  ", split) ? 5 : 2)).trim();
                }
                String icon = "";
                int gapAt = label.indexOf("  ");
                if (gapAt > 0 && gapAt <= 3 && !Character.isLetterOrDigit(label.charAt(0))) {
                    icon = label.substring(0, gapAt);
                    label = label.substring(gapAt).trim();
                }
                if (checkedNow[0] >= 0) icon = position == checkedNow[0] ? "✓" : "";
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBaselineAligned(false);
                row.setPadding(dp(12), 0, dp(12), 0);
                // symbol in its own column: emoji are taller and pushed the name above the value
                TextView sign = text(icon, small ? 14 : 17, TEXT, false);
                sign.setGravity(Gravity.CENTER);
                sign.setIncludeFontPadding(false);
                row.addView(sign, new LinearLayout.LayoutParams(dp(small ? 28 : 34), -1));
                TextView name = text(label, small ? 14 : 17, TEXT, false);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setGravity(Gravity.CENTER_VERTICAL);
                name.setIncludeFontPadding(false);
                row.addView(name, new LinearLayout.LayoutParams(0, -1, 1));
                if (!value.isEmpty()) {
                    TextView val = text(value, small ? 13 : 15, TEXT2, false);
                    val.setGravity(Gravity.CENTER_VERTICAL);
                    val.setIncludeFontPadding(false);
                    val.setSingleLine(true);
                    val.setEllipsize(TextUtils.TruncateAt.END);
                    val.setPadding(dp(12), 0, 0, 0);
                    val.setMaxWidth(dp(200));
                    row.addView(val, new LinearLayout.LayoutParams(-2, -1));
                }
                row.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, rowHeight));
                paintMenuRow(row, position == marked[0]);
                return row;
            }
        };
        list.setAdapter(adapter);
        final OpenMenu state = new OpenMenu();
        state.title = title; state.theme = theme(); state.small = small; state.items = itemsNow; state.checked = checkedNow;
        state.pick = pickNow; state.adapter = adapter; state.dialog = dialog;
        final java.util.function.IntConsumer choose = position -> {
            marked[0] = position;
            Store.prefs(this).edit().putInt(memoryKey, position).apply();
            // a menu opened right now from this choice comes back here with Zurück
            menuBack = () -> { menuBack = back; menuList(title, itemsNow[0], checkedNow[0], pickNow[0]); };
            menuHandoff = state;
            try { pickNow[0].accept(position); }
            finally {
                menuBack = null;
                if (menuHandoff == state) { menuHandoff = null; dialog.dismiss(); }
            }
        };
        list.setOnItemClickListener((p, v, position, id) -> choose.accept(position));
        android.util.DisplayMetrics screen = getResources().getDisplayMetrics();
        int pitch = rowHeight + gap;
        int room = Math.round(screen.heightPixels * 0.8f) - dp(small ? 96 : 112);
        int rows = Math.max(1, Math.min(items.length, (room + gap) / pitch));
        if (rows < items.length && rows > 1 && rows % 2 == 0) rows--;
        final int middle = (rows - 1) / 2 * pitch;
        card.addView(list, new LinearLayout.LayoutParams(-1, rows * pitch - gap + dp(12)));
        View bottomLine = new View(this);
        bottomLine.setBackgroundColor(BORDER);
        card.addView(bottomLine, new LinearLayout.LayoutParams(-1, 1));
        TextView hint = text(Lang.t("Tippen: wählen  ·  Zurück: voriges Menü"), small ? 12 : 13, TEXT2, false);
        hint.setPadding(dp(8), dp(8), dp(8), 0);
        card.addView(hint);
        dialog.setContentView(card);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            int width = Math.min(screen.widthPixels - dp(24), dp(560));
            window.setLayout(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
            window.setWindowAnimations(0);
        }
        final boolean[] pressed = {false};
        dialog.setOnKeyListener((d, code, event) -> {
            boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (!down) return true;
                int next = Math.max(0, Math.min(itemsNow[0].length - 1,
                        marked[0] + (code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1)));
                if (next != marked[0]) { marked[0] = next; list.setSelectionFromTop(next, middle); }
                return true;
            }
            boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
            if (!ok && code != KeyEvent.KEYCODE_DPAD_LEFT) return false;
            if (down) { if (event.getRepeatCount() == 0) pressed[0] = true; return true; }
            if (!pressed[0]) return true;
            pressed[0] = false;
            if (ok) choose.accept(marked[0]); else dialog.cancel();
            return true;
        });
        // Zurück: the menu this one was opened from, on the entry it came from
        dialog.setOnCancelListener(c -> { if (back != null) back.run(); });
        dialog.show();
        int remembered = checked >= 0 ? checked : Store.prefs(this).getInt(memoryKey, 0);
        if (remembered < 0 || remembered >= items.length) remembered = 0;
        marked[0] = remembered;
        list.setSelectionFromTop(remembered, middle);
    }

    /** Marked menu row: blue with a frame and white text; the others plain in the scheme. */
    private void paintMenuRow(View view, boolean on) {
        if (!(view instanceof LinearLayout)) return;
        LinearLayout row = (LinearLayout) view;
        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(on ? ACCENT : CARD);
        rowBg.setCornerRadius(dp(12));
        if (on) rowBg.setStroke(dp(2), TEXT);
        row.setBackground(rowBg);
        for (int i = 0; i < row.getChildCount(); i++)
            if (row.getChildAt(i) instanceof TextView)
                ((TextView) row.getChildAt(i)).setTextColor(on ? Color.WHITE : (i <= 1 ? TEXT : TEXT2));
    }

    private void about() {
        new AlertDialog.Builder(this)
                .setTitle(Lang.t("Über Freak Radio"))
                .setMessage("Freak Radio " + Updater.installedVersion(this)
                        + Lang.t("\n\nInternet-Radio für Handy, Android TV und Android Auto – mit Albumcover, Temperatur und eigenen Sendern.")
                        + Lang.t("\n\nIm Auto: Cover mit Temperatur und Uhrzeit, Knöpfe für die Sender und eine Senderliste mit Logos. Bei einem Funkloch verbindet sich das Radio von selbst wieder.")
                        + Lang.t("\n\nWetter: Open-Meteo.com, Reserve met.no (Standort ungefähr, nur für die Temperatur).")
                        + Lang.t("\nCover: Suche bei iTunes und Deezer.")
                        + "\nUpdates: github.com/" + Updater.REPO)
                .setPositiveButton("OK", null)
                .show();
    }
}
