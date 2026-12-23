package at.freak.radio;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Speichert Senderliste, letzten Sender, Standort und Temperatur. */
public final class Store {
    static final String PREFS = "freak_radio_data";
    static final String KEY_STATIONS = "stations";
    static final String KEY_LAST = "last_station";
    static final String KEY_LAST_ID = "last_station_id";
    static final String KEY_LAT = "lat";
    static final String KEY_LON = "lon";
    static final String KEY_TEMP = "temp_text";
    static final String KEY_TEMP_TIME = "temp_time";

    private Store() { }

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Station> defaults() {
        List<Station> list = new ArrayList<>();
        list.add(new Station("radio_wien", "Radio Wien",
                "https://orf-live.ors-shoutcast.at/wie-q2a", "picon_radio_wien"));
        list.add(new Station("radio_noe", "Radio NÖ",
                "https://orf-live.ors-shoutcast.at/noe-q2a", "picon_radio_noe"));
        list.add(new Station("music_factory", "Music Factory",
                "https://i4.streams.ovh/sc/musicfactory/stream", "picon_music_factory"));
        return list;
    }

    static List<Station> stations(Context c) {
        String raw = prefs(c).getString(KEY_STATIONS, null);
        if (raw == null) return defaults();
        List<Station> list = parse(raw);
        return list.isEmpty() ? defaults() : list;
    }

    static List<Station> parse(String raw) {
        List<Station> list = new ArrayList<>();
        try {
            JSONArray arr;
            String t = raw.trim();
            if (t.startsWith("{")) {
                arr = new JSONObject(t).optJSONArray("stations");
                if (arr == null) arr = new JSONArray();
            } else {
                arr = new JSONArray(t);
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Station s = Station.fromJson(o);
                if (s != null) list.add(s);
            }
        } catch (Exception ignored) { }
        return list;
    }

    static void saveStations(Context c, List<Station> list) {
        prefs(c).edit().putString(KEY_STATIONS, toJson(list).toString()).apply();
    }

    static JSONArray toJson(List<Station> list) {
        JSONArray arr = new JSONArray();
        for (Station s : list) {
            try { arr.put(s.toJson()); } catch (Exception ignored) { }
        }
        return arr;
    }

    static String backupJson(Context c) {
        try {
            JSONObject o = new JSONObject();
            o.put("app", "FreakRadioAndroid");
            o.put("stations", toJson(stations(c)));
            return o.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    static Station find(Context c, String id) {
        if (id == null) return null;
        for (Station s : stations(c)) if (s.id.equals(id)) return s;
        return null;
    }

    /** Platz des zuletzt gehoerten Senders; nach seiner Kennung, damit Verschieben nichts aendert. */
    static int lastIndex(Context c) {
        String id = prefs(c).getString(KEY_LAST_ID, null);
        List<Station> list = stations(c);
        for (int i = 0; id != null && i < list.size(); i++) if (list.get(i).id.equals(id)) return i;
        return prefs(c).getInt(KEY_LAST, 0);
    }

    static void setLast(Context c, String id, int index) {
        prefs(c).edit().putInt(KEY_LAST, index).putString(KEY_LAST_ID, id).apply();
    }

    static void setLocation(Context c, double lat, double lon) {
        SharedPreferences p = prefs(c);
        // Nur bei spuerbarer Aenderung speichern (ca. 1 km), damit der Dienst
        // nicht bei jeder Kleinigkeit das Wetter neu abfragt.
        double oldLat = Double.longBitsToDouble(p.getLong(KEY_LAT, Double.doubleToLongBits(999)));
        double oldLon = Double.longBitsToDouble(p.getLong(KEY_LON, Double.doubleToLongBits(999)));
        if (Math.abs(oldLat - lat) < 0.01 && Math.abs(oldLon - lon) < 0.01) return;
        p.edit().putLong(KEY_LAT, Double.doubleToLongBits(lat))
                .putLong(KEY_LON, Double.doubleToLongBits(lon)).apply();
    }

    /** Liefert {lat, lon} oder null, wenn noch nie ein Standort bekannt war. */
    static double[] location(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.contains(KEY_LAT)) return null;
        return new double[] {
                Double.longBitsToDouble(p.getLong(KEY_LAT, 0)),
                Double.longBitsToDouble(p.getLong(KEY_LON, 0)) };
    }

    static final String KEY_SAVER = "screensaver_delay";

    /** Bildschirmschoner-Verzoegerung in Sekunden, 0 = aus. */
    static int saverDelay(Context c) { return prefs(c).getInt(KEY_SAVER, 60); }

    static void setSaverDelay(Context c, int sec) { prefs(c).edit().putInt(KEY_SAVER, sec).apply(); }

    /** Wettercode (WMO) und Tag/Nacht zur Temperatur; -1 = unbekannt. */
    static void setWeatherCode(Context c, int code, boolean day) {
        prefs(c).edit().putInt("weather_code", code).putBoolean("weather_day", day).apply();
    }

    static int weatherCode(Context c) { return prefs(c).getInt("weather_code", -1); }

    static boolean weatherDay(Context c) { return prefs(c).getBoolean("weather_day", true); }

    static void setTemperature(Context c, String text) {
        prefs(c).edit().putString(KEY_TEMP, text)
                .putLong(KEY_TEMP_TIME, System.currentTimeMillis()).apply();
    }

    /** Zuletzt bekannte Temperatur, wenn juenger als 2 Stunden. */
    static String temperature(Context c) {
        SharedPreferences p = prefs(c);
        long age = System.currentTimeMillis() - p.getLong(KEY_TEMP_TIME, 0);
        if (age > 2 * 60 * 60 * 1000L) return null;
        return p.getString(KEY_TEMP, null);
    }
}
