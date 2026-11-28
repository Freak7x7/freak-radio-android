package at.freak.radio;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Metadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.extractor.metadata.icy.IcyInfo;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaConstants;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionError;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
    private final Map<String, byte[]> artworkCache = new HashMap<>();
    private String temperature;
    private int retries;
    // Laufendes Lied (aus den ICY-Daten des Senders) und sein Cover
    private String songRaw, songArtist, songTitle, songStationId;
    private byte[] cover;
    private final Map<String, byte[]> coverCache = new HashMap<>();
    private final Map<String, byte[]> badgeCache = new HashMap<>();

    private final Runnable weatherTask = new Runnable() {
        @Override public void run() {
            refreshWeather();
            main.postDelayed(this, WEATHER_INTERVAL_MS);
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (prefs, key) -> {
                if (Store.KEY_LAT.equals(key)) {
                    main.removeCallbacks(weatherTask);
                    main.post(weatherTask);
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        temperature = Store.temperature(this);

        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(attrs, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        player.setRepeatMode(Player.REPEAT_MODE_ALL);
        player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(@Nullable MediaItem item, int reason) {
                Store.setLastIndex(RadioService.this, player.getCurrentMediaItemIndex());
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) clearSong();
            }

            @Override public void onMetadata(@NonNull Metadata metadata) {
                for (int i = 0; i < metadata.length(); i++) {
                    Metadata.Entry e = metadata.get(i);
                    if (e instanceof IcyInfo) onSong(((IcyInfo) e).title);
                }
            }

            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) retries = 0;
            }

            @Override public void onPlayerError(@NonNull PlaybackException error) {
                // Funkloch o. ae.: bis zu 3x nach kurzer Pause neu verbinden.
                if (retries++ < 3) {
                    main.postDelayed(() -> {
                        if (player.getMediaItemCount() > 0) {
                            player.prepare();
                            player.play();
                        }
                    }, 3000L * retries);
                }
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
    }

    @Nullable
    @Override
    public MediaLibrarySession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        if (player == null || !player.getPlayWhenReady() || player.getMediaItemCount() == 0) {
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        Store.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener);
        io.shutdownNow();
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

    // ---------------------------------------------------------------- Temperatur

    private void refreshWeather() {
        io.execute(() -> {
            double[] loc = Weather.location(this);
            String t = loc == null ? null : Weather.fetch(loc[0], loc[1]);
            main.post(() -> {
                if (t == null || t.equals(temperature)) return;
                temperature = t;
                Store.setTemperature(this, t);
                applyMetadata();
            });
        });
    }

    /** Aktualisiert die Anzeige (Untertitel mit Temperatur) ohne Unterbrechung. */
    private void applyMetadata() {
        if (player == null) return;
        for (int i = 0; i < player.getMediaItemCount(); i++) {
            MediaItem old = player.getMediaItemAt(i);
            Station s = Store.find(this, old.mediaId);
            if (s == null || old.localConfiguration == null
                    || !Uri.parse(s.url).equals(old.localConfiguration.uri)) continue;
            player.replaceMediaItem(i, item(s));
        }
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
        if (parts == null) return;
        final String key = raw;
        if (coverCache.containsKey(key)) {
            cover = coverCache.get(key);
            applyMetadata();
            return;
        }
        io.execute(() -> {
            byte[] img = Cover.find(parts[0], parts[1]);
            main.post(() -> {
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
        String logo = s.logo.isEmpty() ? "radio_rooster" : s.logo;
        boolean song = isSongStation(s);
        String title = song ? songTitle : s.name;
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .setTitle(title)
                .setDisplayTitle(title)
                .setAlbumTitle(s.name)
                .setArtist(subtitle(s))
                .setSubtitle(subtitle(s))
                .setStation(s.name)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION);
        if (song && cover != null) {
            // Albumcover zum Lied (ohne Logo-Adresse, damit Android Auto das Cover nimmt)
            md.setArtworkData(withTemperature("cover:" + songRaw, cover),
                    MediaMetadata.PICTURE_TYPE_FRONT_COVER);
        } else if (temperature != null && artwork(logo) != null) {
            // Senderlogo mit Temperatur oben rechts
            md.setArtworkData(withTemperature("logo:" + logo, artwork(logo)),
                    MediaMetadata.PICTURE_TYPE_FRONT_COVER);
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

    /** Schreibt die Temperatur oben rechts ins Bild: weisse Schrift, dunkler Rand, kein Kasten. */
    private byte[] withTemperature(String key, byte[] src) {
        if (temperature == null || src == null) return src;
        String cacheKey = key + "|" + temperature;
        byte[] hit = badgeCache.get(cacheKey);
        if (hit != null) return hit;
        try {
            Bitmap in = BitmapFactory.decodeByteArray(src, 0, src.length);
            if (in == null) return src;
            int size = 512;
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawColor(Color.BLACK);
            // Bild einpassen (quadratisch zuschneiden)
            int w = in.getWidth(), h = in.getHeight(), side = Math.min(w, h);
            Rect from = new Rect((w - side) / 2, (h - side) / 2, (w + side) / 2, (h + side) / 2);
            c.drawBitmap(in, from, new Rect(0, 0, size, size),
                    new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));

            float textSize = size * 0.13f;
            float x = size * 0.95f, y = size * 0.05f + textSize;
            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setTypeface(Typeface.DEFAULT_BOLD);
            stroke.setTextSize(textSize);
            stroke.setTextAlign(Paint.Align.RIGHT);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(size * 0.014f);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(Color.argb(200, 0, 0, 0));
            Paint fill = new Paint(stroke);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Color.WHITE);
            fill.setShadowLayer(size * 0.012f, 0, size * 0.004f, Color.argb(160, 0, 0, 0));
            c.drawText(temperature, x, y, stroke);
            c.drawText(temperature, x, y, fill);

            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            out.compress(Bitmap.CompressFormat.JPEG, 90, bos);
            in.recycle();
            out.recycle();
            byte[] data = bos.toByteArray();
            if (badgeCache.size() > 40) badgeCache.clear();
            badgeCache.put(cacheKey, data);
            return data;
        } catch (Exception e) {
            return src;
        }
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
