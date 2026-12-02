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
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(buildUi(), new FrameLayout.LayoutParams(-1, -1));
        frame.addView(buildSaver(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);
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
        headText.addView(text("Freak4all Radio", 24, Color.WHITE, true));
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
        TextView label = text(Lang.t("Sender"), 17, Color.WHITE, true);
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
        Button settings = button(Lang.t("⚙  Einstellungen"), v -> settings());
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
            row.addView(logo, new LinearLayout.LayoutParams(dp(52), dp(52)));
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
        }
    }

    // ------------------------------------------------------------------ Bildschirmschoner

    private View buildSaver() {
        saverView = new FrameLayout(this);
        saverView.setBackgroundColor(Color.BLACK);
        saverView.setVisibility(View.GONE);
        saverBox = new LinearLayout(this);
        saverBox.setOrientation(LinearLayout.VERTICAL);
        saverBox.setGravity(Gravity.CENTER_HORIZONTAL);
        saverImage = new ImageView(this);
        saverImage.setAdjustViewBounds(true);
        saverImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        saverBox.addView(saverImage, new LinearLayout.LayoutParams(dp(200), dp(200)));
        saverClock = text("", 56, Color.WHITE, true);
        saverClock.setGravity(Gravity.CENTER);
        saverClock.setPadding(0, dp(10), 0, 0);
        saverStation = text("", 18, TEXT2, true);
        saverStation.setGravity(Gravity.CENTER);
        saverTrack = text("", 16, TEXT2, false);
        saverTrack.setGravity(Gravity.CENTER);
        saverTrack.setMaxLines(2);
        saverTrack.setEllipsize(TextUtils.TruncateAt.END);
        saverTemp = text("", 18, TEXT2, false);
        saverTemp.setGravity(Gravity.CENTER);
        saverBox.addView(saverClock);
        saverBox.addView(saverStation);
        saverBox.addView(saverTrack, new LinearLayout.LayoutParams(dp(280), -2));
        saverBox.addView(saverTemp);
        saverView.addView(saverBox, new FrameLayout.LayoutParams(-2, -2));
        saverHint = text(Lang.t("Taste drücken oder Bildschirm berühren"), 13, Color.GRAY, false);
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
        else saverImage.setImageResource(R.drawable.radio_rooster);
        saverStation.setText(current == null ? "Freak4all Radio" : current.name);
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
        new AlertDialog.Builder(this)
                .setTitle("Bildschirmschoner nach:")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    Store.setSaverDelay(this, SAVER_DELAYS[which]);
                    d.dismiss();
                    scheduleSaver();
                    refresh();
                })
                .setNegativeButton(Lang.t("Abbrechen"), null)
                .show();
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
        String[] items = {Lang.t("Bearbeiten"), Lang.t("Nach oben"), Lang.t("Nach unten"), Lang.t("Löschen")};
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
                            Toast.makeText(this, Lang.t("Mindestens ein Sender muss bleiben."),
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
                Store.saveStations(this, list);
                rebuildStations();
                Toast.makeText(this, list.size() + Lang.t(" Sender geladen."), Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, Lang.t("Laden fehlgeschlagen."), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void settings() {
        String[] items = {
                Lang.t("＋  Sender hinzufügen"),
                Lang.t("⟳  Nach Updates suchen"),
                Lang.t("🌡  Temperatur aktualisieren"),
                Lang.t("🖥  Bildschirmschoner: ") + saverLabel(Store.saverDelay(this)),
                Lang.t("🖥  Bildschirmschoner starten"),
                Lang.t("💾  Sicherung speichern"),
                Lang.t("📂  Sicherung laden"),
                Lang.t("ⓘ  Über Freak4all Radio"),
                "🌐  Sprache / Language: " + Lang.name()};
        new AlertDialog.Builder(this)
                .setTitle("Einstellungen")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: editStation(-1); break;
                        case 1: updater.check(false); break;
                        case 2:
                            if (!Weather.hasPermission(this)) askPermissions(); else updateWeather();
                            break;
                        case 3: chooseSaverDelay(); break;
                        case 4: main.postDelayed(this::showSaver, 300); break;
                        case 5: backupSave(); break;
                        case 6: backupLoad(); break;
                        case 7: about(); break;
                        default: chooseLanguage(); break;
                    }
                })
                .setNegativeButton(Lang.t("Schließen"), null)
                .show();
    }

    /** Deutsch / English; the screen is rebuilt in the new language. */
    private void chooseLanguage() {
        new AlertDialog.Builder(this)
                .setTitle("Sprache / Language")
                .setSingleChoiceItems(new String[]{"Deutsch", "English"}, Lang.english ? 1 : 0, (d, which) -> {
                    d.dismiss();
                    if ((which == 1) == Lang.english) return;
                    Lang.set(this, which == 1);
                    recreate();
                })
                .setNegativeButton(Lang.t("Abbrechen"), null)
                .show();
    }

    private void about() {
        new AlertDialog.Builder(this)
                .setTitle("Über Freak4all Radio")
                .setMessage("Freak4all Radio " + Updater.installedVersion(this)
                        + Lang.t("\n\nAndroid-Version nach dem Freak-Radio-Dreambox-Plugin.")
                        + Lang.t("\n\nAndroid Auto: Sender, Titel, Logo und Temperatur in der Medienkarte.")
                        + Lang.t("\nTemperatur: Open-Meteo.com (Standort ungefähr).")
                        + "\nUpdates: github.com/" + Updater.REPO)
                .setPositiveButton("OK", null)
                .show();
    }
}
