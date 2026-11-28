package at.freak.radio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

/** Sucht das Albumcover zum laufenden Titel ueber die iTunes-Suche (ohne Konto). */
final class Cover {
    private Cover() { }

    /** Zerlegt "Interpret - Titel"; liefert null, wenn kein Lied erkennbar ist. */
    static String[] split(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        int i = t.indexOf(" - ");
        if (i <= 0 || i >= t.length() - 3) return null;
        String artist = t.substring(0, i).trim();
        String title = t.substring(i + 3).trim();
        if (artist.isEmpty() || title.isEmpty()) return null;
        return new String[] {artist, title};
    }

    /** Netzabfrage, nicht im Haupt-Thread. Liefert Bilddaten (JPEG) oder null. */
    static byte[] find(String artist, String title) {
        try {
            String term = URLEncoder.encode(artist + " " + title, "UTF-8");
            String json = get("https://itunes.apple.com/search?media=music&entity=song&limit=5&country=AT&term=" + term);
            if (json == null) return null;
            JSONArray results = new JSONObject(json).optJSONArray("results");
            if (results == null) return null;
            String want = firstWord(artist);
            for (int i = 0; i < results.length(); i++) {
                JSONObject r = results.getJSONObject(i);
                String a = r.optString("artistName", "").toLowerCase(Locale.ROOT);
                // Nur nehmen, wenn der Interpret ungefaehr passt (keine falschen Cover)
                if (!want.isEmpty() && !a.contains(want)) continue;
                String art = r.optString("artworkUrl100", "");
                if (art.isEmpty()) continue;
                art = art.replace("100x100bb", "600x600bb");
                return download(art);
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static String firstWord(String s) {
        String t = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ").trim();
        for (String w : t.split("\\s+")) if (w.length() >= 3) return w;
        return t.split("\\s+")[0];
    }

    private static String get(String url) {
        byte[] b = download(url);
        try {
            return b == null ? null : new String(b, "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] download(String url) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(8000);
            con.setReadTimeout(10000);
            con.setRequestProperty("User-Agent", "FreakRadioAndroid");
            if (con.getResponseCode() != 200) return null;
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 2_000_000) return null;
                }
                return out.toByteArray();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }
}
