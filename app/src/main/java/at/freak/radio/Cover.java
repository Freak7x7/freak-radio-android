package at.freak.radio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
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

    /** Entfernt Zusaetze wie "(Club Mix)", "[Radio Edit]", "feat. X". */
    static String clean(String s) {
        String t = s.replaceAll("\\([^)]*\\)|\\[[^]]*\\]", " ");
        t = t.replaceAll("(?i)\\s+(feat\\.?|ft\\.?|featuring|vs\\.?|x|&)\\s+.*$", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    /** Alle Woerter (ab 3 Buchstaben) aller beteiligten Interpreten. */
    private static List<String> artistWords(String artist) {
        List<String> out = new ArrayList<>();
        String t = artist.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ");
        for (String w : t.split("\\s+")) {
            if (w.length() >= 3 && !w.equals("feat") && !w.equals("featuring") && !w.equals("the")) out.add(w);
        }
        return out;
    }

    /** Netzabfrage, nicht im Haupt-Thread. Liefert Bilddaten (JPEG) oder null. */
    static byte[] find(String artist, String title) {
        List<String> words = artistWords(artist);
        String a = clean(artist), t = clean(title);
        if (t.isEmpty()) t = title;
        // 1. Interpret + Titel, 2. nur Titel (z. B. Remix eines bekannten Lieds)
        byte[] img = search(a + " " + t, words);
        if (img == null) img = search(t, words);
        return img;
    }

    private static byte[] search(String query, List<String> words) {
        try {
            String term = URLEncoder.encode(query, "UTF-8");
            String json = get("https://itunes.apple.com/search?media=music&entity=song&limit=10&country=AT&term=" + term);
            if (json == null) return null;
            JSONArray results = new JSONObject(json).optJSONArray("results");
            if (results == null) return null;
            for (int i = 0; i < results.length(); i++) {
                JSONObject r = results.getJSONObject(i);
                String ra = r.optString("artistName", "").toLowerCase(Locale.ROOT);
                // Nur nehmen, wenn mindestens ein Interpreten-Wort passt (keine falschen Cover)
                boolean match = words.isEmpty();
                for (String w : words) if (ra.contains(w)) { match = true; break; }
                if (!match) continue;
                String art = r.optString("artworkUrl100", "");
                if (art.isEmpty()) continue;
                return download(art.replace("100x100bb", "600x600bb"));
            }
        } catch (Exception ignored) { }
        return null;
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
