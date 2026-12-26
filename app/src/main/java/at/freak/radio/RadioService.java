package at.freak.radio;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Metadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.metadata.icy.IcyInfo;
import androidx.media3.session.CommandButton;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaConstants;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionCommands;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Wiedergabedienst. Als MediaLibraryService ist er gleichzeitig die Schnittstelle
 * fuer Android Auto: Senderliste, Medienkarte rechts (Sender, Titel, Logo,
 * Temperatur) sowie Play/Stop und Sender vor/zurueck.
 */
public class RadioService extends MediaLibraryService {
    static final String ROOT_ID = "root";
    private static final long WEATHER_INTERVAL_MS = 15 * 60 * 1000L;

    private ExoPlayer player;
    private MediaLibrarySession session;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    // eigener Faden: eine langsame Cover-Suche haelt Wetter und Auto-Erkennung nicht auf
    private final ExecutorService coverIo = Executors.newSingleThreadExecutor();
    /** Fuer die App am Handy: Auto verbunden, Radio laeuft gerade. */
    static volatile boolean carConnected, playing;
    private final Map<String, byte[]> artworkCache = new HashMap<>();
    private String temperature;
    private int retries;
    // Laufendes Lied (aus den ICY-Daten des Senders) und sein Cover
    private volatile String songRaw;
    private String songArtist, songTitle, songStationId;
    private byte[] cover;
    private final Map<String, byte[]> coverCache = new HashMap<>();

    /** Neu verbinden nach einem Fehler; Stop oder Pause bricht es ab. */
    private final Runnable reconnect = new Runnable() {
        @Override public void run() {
            if (player == null || !player.getPlayWhenReady() || player.getMediaItemCount() == 0
                    || player.getPlaybackState() != Player.STATE_IDLE) return;
            player.prepare();
        }
    };

    private final Runnable weatherTask = new Runnable() {
        @Override public void run() {
            refreshWeather();
            main.postDelayed(this, WEATHER_INTERVAL_MS);
        }
    };

    // Android Auto verbunden? Nur dann kommen Temperatur und Uhrzeit ins Cover (0.3.7).
    private static final String CAR_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED";
    private boolean inCar;
    private boolean carReceiverOn;
    // Senderknoepfe neben Play/Weiter im Auto (0.3.8)
    private static final String CMD_STATION = "at.freak.radio.STATION_";
    private static final int MAX_CAR_BUTTONS = 6;

    private final BroadcastReceiver carReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { checkCar(); }
    };

    private final Runnable clockTask = new Runnable() {
        @Override public void run() {
            if (!inCar) return;
            if (player != null && player.getPlayWhenReady()) applyCurrent();
            scheduleClock();
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (prefs, key) -> {
                if (Store.KEY_LAT.equals(key)) {
                    main.removeCallbacks(weatherTask);
                    main.post(weatherTask);
                }
                if (Store.KEY_STATIONS.equals(key)) {
                    main.post(this::syncStations);
                    main.post(this::updateCarButtons);
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        Lang.init(this);
        temperature = Store.temperature(this);

        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this)
                        .setLoadErrorHandlingPolicy(new Reconnect()))
                .setAudioAttributes(attrs, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        player.setRepeatMode(Player.REPEAT_MODE_ALL);
        // Beendet der Sender die Verbindung, nicht zum naechsten Sender springen (siehe unten)
        player.setPauseAtEndOfMediaItems(true);
        player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(@Nullable MediaItem item, int reason) {
                if (item != null) Store.setLast(RadioService.this, item.mediaId, player.getCurrentMediaItemIndex());
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) clearSong();
                // Streifen auf den neuen Sender, vom alten wieder weg
                if (inCar) main.post(RadioService.this::applyMetadata);
            }

            @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
                playing = play && player.getPlaybackState() != Player.STATE_IDLE;
                if (!play) main.removeCallbacks(reconnect);
                if (!play && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    // Der Sender hat die Verbindung beendet: denselben Sender neu verbinden
                    player.stop();
                    player.seekToDefaultPosition(player.getCurrentMediaItemIndex());
                    player.prepare();
                    player.play();
                    return;
                }
                if (play && inCar) main.post(RadioService.this::applyCurrent);
            }

            @Override public void onMetadata(@NonNull Metadata metadata) {
                for (int i = 0; i < metadata.length(); i++) {
                    Metadata.Entry e = metadata.get(i);
                    if (e instanceof IcyInfo) onSong(((IcyInfo) e).title);
                }
            }

            @Override public void onPlaybackStateChanged(int state) {
                playing = player.getPlayWhenReady() && state != Player.STATE_IDLE;
                if (state == Player.STATE_READY) retries = 0;
            }

            @Override public void onPlayerError(@NonNull PlaybackException error) {
                // Funkloch: weiter versuchen, bis der Empfang wieder da ist. Adresse falsch
                // oder kein Radio-Format: nach drei Versuchen aufhoeren.
                boolean network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                        || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                        || error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT
                        || error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                        || error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW;
                retries++;
                main.removeCallbacks(reconnect);
                if (network || retries <= 3) main.postDelayed(reconnect, Math.min(3000L * retries, 15000L));
            }
        });

        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaLibrarySession.Builder(this, player, new Callback())
                .setSessionActivity(pi)
                .build();

        Store.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener);
        main.post(weatherTask);

        try {
            ContextCompat.registerReceiver(this, carReceiver, new IntentFilter(CAR_UPDATED),
                    ContextCompat.RECEIVER_EXPORTED);
            carReceiverOn = true;
        } catch (Exception ignored) { }
        checkCar();
    }

    @Nullable
    @Override
    public MediaLibrarySession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        // App swiped away: the radio stops too (0.3.6). With the Home key it keeps playing.
        // In the car it goes on: the car screen is still using it (0.3.9).
        if (inCar) return;
        if (player != null) {
            player.setPlayWhenReady(false);
            player.stop();
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        Store.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener);
        if (carReceiverOn) {
            unregisterReceiver(carReceiver);
            carReceiverOn = false;
        }
        io.shutdownNow();
        coverIo.shutdownNow();
        carConnected = false;
        playing = false;
        if (session != null) {
            session.release();
            session = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- Android Auto

    /** Fragt Android Auto, ob das Handy gerade mit einem Auto verbunden ist. */
    private void checkCar() {
        if (io.isShutdown()) return;
        io.execute(() -> {
            int state = 0;
            try (Cursor c = getContentResolver().query(
                    Uri.parse("content://androidx.car.app.connection"),
                    new String[] {"CarConnectionState"}, null, null, null)) {
                if (c != null && c.moveToNext()) {
                    int col = c.getColumnIndex("CarConnectionState");
                    if (col >= 0) state = c.getInt(col);
                }
            } catch (Exception ignored) { }
            final boolean now = state != 0;
            main.post(() -> {
                if (now == inCar) return;
                inCar = now;
                carConnected = now;
                main.removeCallbacks(clockTask);
                if (now) {
                    scheduleClock();
                    main.removeCallbacks(weatherTask);
                    main.post(weatherTask);
                }
                applyMetadata();
                updateCarButtons();
            });
        });
    }

    /** Ein Knopf je Sender, nur solange ein Auto verbunden ist. */
    private void updateCarButtons() {
        if (session == null) return;
        ImmutableList.Builder<CommandButton> buttons = ImmutableList.builder();
        if (inCar) {
            List<Station> st = Store.stations(this);
            for (int i = 0; i < st.size() && i < MAX_CAR_BUTTONS; i++) {
                buttons.add(new CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                        .setCustomIconResId(carIcon(st.get(i), i))
                        .setDisplayName(st.get(i).name)
                        .setSessionCommand(new SessionCommand(CMD_STATION + i, Bundle.EMPTY))
                        .build());
            }
        }
        session.setMediaButtonPreferences(buttons.build());
    }

    /** Wellen und Name als Taste (0.3.11) fuer die eigenen Sender, sonst die Nummer in der Liste. */
    private static int carIcon(Station s, int index) {
        switch (s.id) {
            case "radio_wien": return R.drawable.ic_car_name_wien;
            case "radio_noe": return R.drawable.ic_car_name_noe;
            case "music_factory": return R.drawable.ic_car_name_mf;
            default:
        }
        switch (index) {
            case 0: return R.drawable.ic_car_1;
            case 1: return R.drawable.ic_car_2;
            case 2: return R.drawable.ic_car_3;
            case 3: return R.drawable.ic_car_4;
            case 4: return R.drawable.ic_car_5;
            default: return R.drawable.ic_car_6;
        }
    }

    private void playStation(int index) {
        List<Station> st = Store.stations(this);
        if (player == null || index < 0 || index >= st.size()) return;
        String id = st.get(index).id;
        MediaItem now = player.getCurrentMediaItem();
        boolean same = now != null && id.equals(now.mediaId);
        if (!same || player.getPlaybackState() == Player.STATE_IDLE) {
            int at = -1;
            for (int i = 0; i < player.getMediaItemCount(); i++) {
                if (id.equals(player.getMediaItemAt(i).mediaId)) { at = i; break; }
            }
            if (at >= 0) player.seekToDefaultPosition(at);
            else player.setMediaItems(allItems(), index, C.TIME_UNSET);
            retries = 0;
            player.prepare();
        }
        player.play();
    }

    /** Senderliste in der App geaendert: Liste im Player angleichen, der laufende Sender spielt weiter. */
    private void syncStations() {
        if (player == null || player.getMediaItemCount() == 0) return;
        List<MediaItem> fresh = allItems();
        MediaItem now = player.getCurrentMediaItem();
        int at = now == null ? -1 : indexOf(now.mediaId);
        if (at < 0) {   // laufender Sender geloescht
            player.pause();
            player.stop();
            player.setMediaItems(fresh, 0, C.TIME_UNSET);
            return;
        }
        boolean sameUrl = now.localConfiguration != null && fresh.get(at).localConfiguration != null
                && now.localConfiguration.uri.equals(fresh.get(at).localConfiguration.uri);
        if (!sameUrl) {   // neue Adresse: neu verbinden
            player.setMediaItems(fresh, at, C.TIME_UNSET);
            return;
        }
        int index = player.getCurrentMediaItemIndex();
        if (index + 1 < player.getMediaItemCount()) player.removeMediaItems(index + 1, player.getMediaItemCount());
        if (index > 0) player.removeMediaItems(0, index);
        player.addMediaItems(1, fresh.subList(at + 1, fresh.size()));
        player.addMediaItems(0, fresh.subList(0, at));
        Store.setLast(this, now.mediaId, at);
        applyCurrent();   // Name kann neu sein
    }

    /** Verbindungsfehler: der Player bleibt dran, statt nach drei Versuchen aufzugeben. */
    private static final class Reconnect extends DefaultLoadErrorHandlingPolicy {
        Reconnect() { super(Integer.MAX_VALUE); }

        @Override public long getRetryDelayMsFor(@NonNull LoadErrorInfo info) {
            if (info.exception instanceof HttpDataSource.InvalidResponseCodeException) {
                int code = ((HttpDataSource.InvalidResponseCodeException) info.exception).responseCode;
                if (code >= 400 && code < 500 && info.errorCount > 3) return C.TIME_UNSET;   // Adresse falsch
            }
            return super.getRetryDelayMsFor(info);
        }
    }

    private void scheduleClock() {
        main.removeCallbacks(clockTask);
        main.postDelayed(clockTask, 60_000L - System.currentTimeMillis() % 60_000L + 100L);
    }

    /** Eine Spalte am Bildrand ohne Kanten (einfarbig oder Farbverlauf) und ohne Durchsichtiges. */
    private static boolean calmEdge(Bitmap b, int x) {
        int before = b.getPixel(x, 0);
        for (int y = 0; y < b.getHeight(); y++) {
            int now = b.getPixel(x, y);
            if (Color.alpha(now) != 255 || Math.abs(Color.red(now) - Color.red(before)) > 10
                    || Math.abs(Color.green(now) - Color.green(before)) > 10
                    || Math.abs(Color.blue(now) - Color.blue(before)) > 10) return false;
            before = now;
        }
        return true;
    }

    /**
     * Cover (fuellt das Bild) oder Senderlogo (ganz unter der Schrift), oben Temperatur und Uhrzeit.
     * In der geteilten Ansicht schneidet Android Auto links und rechts je rund 11 % ab, links oben liegt
     * das App-Symbol und ab etwa der Mitte Titel und Tasten. Frei ist nur x 86-554, y 75-300 (von 640).
     */
    @Nullable
    private byte[] carImage(@Nullable byte[] source, boolean fill) {
        if (source == null) return null;
        try {
            Bitmap src = BitmapFactory.decodeByteArray(source, 0, source.length);
            if (src == null) return null;
            final int n = 640, head = 170, pad = 86;
            Bitmap out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            int corner = src.getPixel(Math.min(2, src.getWidth() - 1), Math.min(2, src.getHeight() - 1));
            c.drawColor(!fill && Color.alpha(corner) == 255 ? corner : Color.rgb(10, 22, 40));
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            int areaH = fill ? n : n - head;
            float sx = (float) n / src.getWidth(), sy = (float) areaH / src.getHeight();
            float k = fill ? Math.max(sx, sy) : Math.min(sx, sy);
            int w = Math.round(src.getWidth() * k), h = Math.round(src.getHeight() * k);
            int left = (n - w) / 2, top = n - areaH + (areaH - h) / 2;
            int lastX = src.getWidth() - 1, inset = Math.min(2, lastX);
            if (!fill && left > 0 && calmEdge(src, inset) && calmEdge(src, lastX - inset)) {
                // Farbverlauf im Senderbild: der Rand laeuft links und rechts weiter, keine Streifen
                c.drawBitmap(src, new Rect(inset, 0, inset + 1, src.getHeight()), new Rect(0, top, left + 1, top + h), p);
                c.drawBitmap(src, new Rect(lastX - inset, 0, lastX - inset + 1, src.getHeight()),
                        new Rect(left + w - 1, top, n, top + h), p);
            }
            c.drawBitmap(src, null, new Rect(left, top, left + w, top + h), p);

            // oben dunkel, nach unten weich auslaufend
            p.setColor(Color.BLACK);
            p.setShader(new LinearGradient(0, 160, 0, 250, Color.argb(205, 0, 0, 0), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP));
            c.drawRect(0, 0, n, 250, p);
            p.setShader(null);
            String clock = new SimpleDateFormat("HH:mm", Locale.GERMANY).format(new Date());
            String temp = temperature == null ? "" : temperature.replace(' ', '\u200a');   // schmaler Abstand vor °C
            p.setColor(Color.WHITE);
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            p.setTextSize(104);
            float need = p.measureText(temp) + p.measureText(clock) + 36, room = n - 2 * pad;
            if (need > room) p.setTextSize(104 * room / need);
            float y = 118 - (p.ascent() + p.descent()) / 2f;   // unter dem App-Symbol, ueber dem Titel
            if (temp.isEmpty()) {
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText(clock, n / 2f, y, p);
            } else {
                c.drawText(temp, pad, y, p);
                p.setTextAlign(Paint.Align.RIGHT);
                c.drawText(clock, n - pad, y, p);
            }
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            out.compress(Bitmap.CompressFormat.JPEG, 90, o);
            src.recycle();
            out.recycle();
            return o.toByteArray();
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- Temperatur

    private void refreshWeather() {
        io.execute(() -> {
            double[] loc = Weather.location(this);
            String t = loc == null ? null : Weather.fetch(loc[0], loc[1]);
            int code = Weather.lastCode;
            boolean day = Weather.lastDay;
            main.post(() -> {
                if (t != null) {
                    Store.setWeatherCode(this, code, day);
                    Store.setTemperature(this, t);   // immer: sonst gilt sie nach 2 Stunden als alt
                }
                // Ohne Internet: ein Wert, der aelter als 2 Stunden ist, verschwindet
                String now = Store.temperature(this);
                if (java.util.Objects.equals(now, temperature)) return;
                temperature = now;
                applyMetadata();
            });
        });
    }

    /** Aktualisiert die Anzeige (Untertitel mit Temperatur) ohne Unterbrechung. */
    private void applyMetadata() {
        if (player == null) return;
        for (int i = 0; i < player.getMediaItemCount(); i++) applyAt(i);
    }

    /** Nur der laufende Sender: jede Minute fuer die Uhrzeit im Auto. */
    private void applyCurrent() {
        if (player != null && player.getMediaItemCount() > 0) applyAt(player.getCurrentMediaItemIndex());
    }

    private void applyAt(int i) {
        MediaItem old = player.getMediaItemAt(i);
        Station s = Store.find(this, old.mediaId);
        if (s == null || old.localConfiguration == null
                || !Uri.parse(s.url).equals(old.localConfiguration.uri)) return;
        player.replaceMediaItem(i, item(s, inCar && i == player.getCurrentMediaItemIndex()));
    }

    // ---------------------------------------------------------------- Cover

    private void clearSong() {
        if (songRaw == null && cover == null) return;
        songRaw = songArtist = songTitle = songStationId = null;
        cover = null;
        applyMetadata();
    }

    private void onSong(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty() || raw.equals(songRaw)) return;
        MediaItem current = player.getCurrentMediaItem();
        songRaw = raw;
        songStationId = current == null ? null : current.mediaId;
        String[] parts = Cover.split(raw);
        songArtist = parts == null ? null : parts[0];
        songTitle = parts == null ? raw.trim() : parts[1];
        cover = null;
        applyMetadata();
        final String key = raw;
        if (coverCache.containsKey(key)) {
            cover = coverCache.get(key);
            applyMetadata();
            return;
        }
        searchCover(key, parts, 0);
    }

    private void searchCover(String key, @Nullable String[] parts, int attempt) {
        if (coverIo.isShutdown()) return;
        coverIo.execute(() -> {
            if (!key.equals(songRaw)) return;   // inzwischen laeuft schon ein anderes Lied
            // Ohne " - " (nur Titel oder "Interpret Titel") sucht Cover.findFree.
            Cover.netError = false;
            byte[] img = parts == null ? Cover.findFree(key) : Cover.find(parts[0], parts[1]);
            boolean failed = img == null && Cover.netError;
            main.post(() -> {
                if (failed) {   // kein Netz: spaeter noch einmal, nicht als "kein Cover" merken
                    if (attempt < 3) main.postDelayed(() -> searchCover(key, parts, attempt + 1), 20000);
                    return;
                }
                if (coverCache.size() > 30) coverCache.clear();
                coverCache.put(key, img);
                if (!key.equals(songRaw) || img == null) return;
                cover = img;
                applyMetadata();
            });
        });
    }

    // ---------------------------------------------------------------- Medien

    private boolean isSongStation(Station s) {
        return songRaw != null && s.id.equals(songStationId);
    }

    private String subtitle(Station s) {
        String first = isSongStation(s) && songArtist != null ? songArtist : s.name;
        // Temperatur vorne, damit sie in Android Auto nie abgeschnitten wird
        return temperature == null ? first : temperature + "  ·  " + first;
    }

    MediaItem item(Station s) {
        return item(s, false);
    }

    /** car: Temperatur und Uhrzeit stehen gross im Bild statt klein vor dem Interpreten. */
    private MediaItem item(Station s, boolean car) {
        String logo = s.logo.isEmpty() ? "radio_rooster" : s.logo;
        boolean song = isSongStation(s);
        String title = song ? songTitle : s.name;
        boolean hasCover = song && cover != null;
        byte[] carArt = !car ? null : carImage(hasCover ? cover : artwork(logo), hasCover);
        String sub = carArt == null ? subtitle(s) : song && songArtist != null ? songArtist : s.name;
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .setTitle(title)
                .setDisplayTitle(title)
                .setAlbumTitle(s.name)
                .setArtist(sub)
                .setSubtitle(sub)
                .setStation(s.name)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION);
        if (carArt != null) {
            md.setArtworkData(carArt, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
        } else if (hasCover) {
            // Albumcover zum Lied (ohne Logo-Adresse, damit Android Auto das Cover nimmt).
            // Keine Temperatur im Bild – sie steht im Untertitel.
            md.setArtworkData(cover, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
        } else {
            md.setArtworkUri(Uri.parse("android.resource://" + getPackageName()
                    + "/drawable/" + logo));
            byte[] art = artwork(logo);
            if (art != null) md.setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
        }

        MediaItem.Builder b = new MediaItem.Builder()
                .setMediaId(s.id)
                .setUri(s.url)
                .setMediaMetadata(md.build());
        String lower = s.url.toLowerCase();
        if (lower.contains(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8);
        return b.build();
    }

    private byte[] artwork(String name) {
        if (artworkCache.containsKey(name)) return artworkCache.get(name);
        byte[] data = null;
        int id = getResources().getIdentifier(name, "drawable", getPackageName());
        if (id != 0) {
            try (InputStream in = getResources().openRawResource(id)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                data = out.toByteArray();
            } catch (Exception ignored) { }
        }
        artworkCache.put(name, data);
        return data;
    }

    private List<MediaItem> allItems() {
        List<MediaItem> list = new ArrayList<>();
        for (Station s : Store.stations(this)) list.add(item(s));
        return list;
    }

    private int indexOf(String mediaId) {
        List<Station> st = Store.stations(this);
        for (int i = 0; i < st.size(); i++) if (st.get(i).id.equals(mediaId)) return i;
        return -1;
    }

    private MediaSession.MediaItemsWithStartPosition stationsFrom(int index) {
        List<MediaItem> items = allItems();
        if (index < 0 || index >= items.size()) index = 0;
        return new MediaSession.MediaItemsWithStartPosition(items, index, C.TIME_UNSET);
    }

    private class Callback implements MediaLibrarySession.Callback {
        @NonNull
        @Override
        public MediaSession.ConnectionResult onConnect(@NonNull MediaSession s,
                @NonNull MediaSession.ControllerInfo controller) {
            SessionCommands.Builder commands =
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon();
            for (int i = 0; i < MAX_CAR_BUTTONS; i++) {
                commands.add(new SessionCommand(CMD_STATION + i, Bundle.EMPTY));
            }
            return new MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                    .setAvailableSessionCommands(commands.build())
                    .build();
        }

        @NonNull
        @Override
        public ListenableFuture<SessionResult> onCustomCommand(@NonNull MediaSession s,
                @NonNull MediaSession.ControllerInfo controller, @NonNull SessionCommand command,
                @NonNull Bundle args) {
            if (command.customAction.startsWith(CMD_STATION)) {
                try {
                    playStation(Integer.parseInt(command.customAction.substring(CMD_STATION.length())));
                    return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
                } catch (NumberFormatException ignored) { }
            }
            return Futures.immediateFuture(new SessionResult(SessionError.ERROR_NOT_SUPPORTED));
        }

        @NonNull
        @Override
        public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(
                @NonNull MediaLibrarySession s, @NonNull MediaSession.ControllerInfo browser,
                @Nullable LibraryParams params) {
            Bundle extras = new Bundle();
            // Sender in Android Auto als Kacheln mit Logo anzeigen
            extras.putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM);
            MediaItem root = new MediaItem.Builder()
                    .setMediaId(ROOT_ID)
                    .setMediaMetadata(new MediaMetadata.Builder()
                            .setTitle("Freak Radio")
                            .setIsBrowsable(true)
                            .setIsPlayable(false)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                            .setExtras(extras)
                            .build())
                    .build();
            LibraryParams out = new LibraryParams.Builder().setExtras(extras).build();
            return Futures.immediateFuture(LibraryResult.ofItem(root, out));
        }

        @NonNull
        @Override
        public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(
                @NonNull MediaLibrarySession s, @NonNull MediaSession.ControllerInfo browser,
                @NonNull String parentId, int page, int pageSize, @Nullable LibraryParams params) {
            if (!ROOT_ID.equals(parentId)) {
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE));
            }
            return Futures.immediateFuture(
                    LibraryResult.ofItemList(ImmutableList.copyOf(allItems()), params));
        }

        @NonNull
        @Override
        public ListenableFuture<LibraryResult<MediaItem>> onGetItem(
                @NonNull MediaLibrarySession s, @NonNull MediaSession.ControllerInfo browser,
                @NonNull String mediaId) {
            Station st = Store.find(RadioService.this, mediaId);
            if (st == null) {
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE));
            }
            return Futures.immediateFuture(LibraryResult.ofItem(item(st), null));
        }

        @NonNull
        @Override
        public ListenableFuture<List<MediaItem>> onAddMediaItems(
                @NonNull MediaSession s, @NonNull MediaSession.ControllerInfo controller,
                @NonNull List<MediaItem> mediaItems) {
            List<MediaItem> out = new ArrayList<>();
            for (MediaItem m : mediaItems) {
                Station st = Store.find(RadioService.this, m.mediaId);
                if (st != null) out.add(item(st));
                else if (m.localConfiguration != null) out.add(m);
            }
            return Futures.immediateFuture(out);
        }

        @NonNull
        @Override
        public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(
                @NonNull MediaSession s, @NonNull MediaSession.ControllerInfo controller,
                @NonNull List<MediaItem> mediaItems, int startIndex, long startPositionMs) {
            // Ein einzelner Sender (z. B. Tipp in Android Auto): ganze Senderliste
            // laden, damit "Weiter/Zurueck" zwischen den Sendern wechselt.
            if (mediaItems.size() == 1) {
                int idx = indexOf(mediaItems.get(0).mediaId);
                if (idx >= 0) return Futures.immediateFuture(stationsFrom(idx));
            }
            List<MediaItem> out = new ArrayList<>();
            for (MediaItem m : mediaItems) {
                Station st = Store.find(RadioService.this, m.mediaId);
                if (st != null) out.add(item(st));
                else if (m.localConfiguration != null) out.add(m);
            }
            if (out.isEmpty()) return Futures.immediateFuture(stationsFrom(Store.lastIndex(RadioService.this)));
            int idx = startIndex == C.INDEX_UNSET ? 0 : Math.min(Math.max(startIndex, 0), out.size() - 1);
            return Futures.immediateFuture(
                    new MediaSession.MediaItemsWithStartPosition(out, idx, C.TIME_UNSET));
        }

        @NonNull
        @Override
        public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
                @NonNull MediaSession s, @NonNull MediaSession.ControllerInfo controller) {
            // Play-Taste in Android Auto ohne laufende Wiedergabe: letzten Sender starten.
            return Futures.immediateFuture(stationsFrom(Store.lastIndex(RadioService.this)));
        }
    }
}
