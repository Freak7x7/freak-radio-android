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

/** Sucht das Albumcover zum laufenden Titel ueber die iTunes- und Deezer-Suche (ohne Konto). */
final class Cover {
    private Cover() { }

    /** Bei der letzten Suche gab es einen Netzfehler: "nichts gefunden" gilt dann nicht. */
    static volatile boolean netError;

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
        title = denoise(title);
        List<String> words = artistWords(artist);
        String a = clean(artist), t = clean(title);
        if (t.isEmpty()) t = title;
        // 1. Interpret + Titel, 2. nur Titel (z. B. Remix eines bekannten Lieds), 3. Deezer
        byte[] img = search(a + " " + t, words, norm(t));
        if (img == null) img = search(t, words, norm(t));
        if (img == null) img = deezerArtistTitle(a + " " + t, words, norm(t));
        // "Let Me Be - H2Beats Remix": vorne der Titel, hinten nur der Remixer
        java.util.regex.Matcher remix = java.util.regex.Pattern
                .compile("(?i)^(.{2,40}?)\\s+(remix|mix|edit|rework|bootleg|flip|vip)$").matcher(title.trim());
        if (img == null && remix.matches()) img = titleOnly(artist + " (" + remix.group(1) + " Remix)");
        return img;
    }

    /** Sendertext ohne " - " (z. B. "DIAZZA Back To You [Original Mix]" oder nur ein Titel). */
    static byte[] findFree(String raw) {
        String q = denoise(raw == null ? "" : raw);
        String plain = clean(q);
        if (plain.length() < 4 || plain.split("\\s+").length < 2) return null;
        String all = norm(plain);
        // 1. Interpret und Titel stecken beide im Text
        JSONArray data = deezer(plain);
        String best = null;
        int bestCovered = 0;
        for (int i = 0; data != null && i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            JSONObject art = item == null ? null : item.optJSONObject("artist");
            JSONObject album = item == null ? null : item.optJSONObject("album");
            if (art == null || album == null) continue;
            String a = norm(art.optString("name")), t = norm(clean(item.optString("title")));
            if (a.length() < 2 || t.length() < 2 || !all.contains(a) || !all.contains(t)) continue;
            int covered = a.length() + t.length();
            if (covered * 10 < all.length() * 7 || covered <= bestCovered) continue;
            String image = album.optString("cover_big", "");
            if (image.isEmpty()) continue;
            best = image;
            bestCovered = covered;
        }
        if (best != null) return download(best);
        // 2. nur ein Titel
        return titleOnly(q);
    }

    /** Woerter, die Sender an den Titel haengen (Genre, Video, Jahr). */
    private static final String NOISE = "emotional|deep|house|melodic|techno|progressive|tech|afro|organic|chill|chillout"
            + "|lofi|lo-fi|ambient|edm|dance|trance|electronic|mix|set|aftermovie|official|video|audio|lyrics?"
            + "|visuali[sz]er|hd|4k|music|playlist|vibes|summer|winter|hits?|new|best|full|version";
    private static final String GENERIC = "original|radio|edit|extended|remix|club|single|album|remastered|remaster"
            + "|live|feat|ft|" + NOISE;

    /** "Everybody Leaves a Mark Emotional Deep House 2026" → "Everybody Leaves a Mark". */
    static String denoise(String text) {
        String out = text.replaceAll("(?i)\\s*[\\(\\[](\\s*(" + NOISE + "|(19|20)\\d\\d)\\s*)+[\\)\\]]", " ");
        out = out.replaceAll("[|•]+.*$", " ").replaceAll("\\s+", " ").trim();
        java.util.regex.Matcher tail = java.util.regex.Pattern
                .compile("(?i)((\\s+(" + NOISE + "|(19|20)\\d\\d))+)$").matcher(out);
        if (tail.find()) {
            String cut = tail.group(1).trim();
            boolean year = cut.matches("(?s).*\\b(19|20)\\d\\d\\b.*");
            String rest = out.substring(0, tail.start()).trim();
            if ((year || cut.split("\\s+").length >= 2) && rest.length() >= 2) out = rest;
        }
        return out;
    }

    /** Nur ein Titel: genau gleicher Titel; Wörter in Klammern müssen passen, sonst klar bekanntestes Original. */
    private static byte[] titleOnly(String track) {
        String want = norm(clean(track));
        if (want.length() < 4) return null;
        List<String> extras = new ArrayList<>();
        java.util.regex.Matcher bracket = java.util.regex.Pattern.compile("[\\(\\[]([^\\)\\]]+)[\\)\\]]").matcher(track);
        while (bracket.find())
            for (String w : bracket.group(1).split("[\\s&,/+]+"))
                if (w.length() > 2 && !w.toLowerCase(Locale.ROOT).matches(GENERIC)) extras.add(norm(w));
        if (!extras.isEmpty()) {
            JSONArray data = deezer(track.replaceAll("[\\(\\)\\[\\]&]", " ").replaceAll("\\s+", " ").trim());
            for (int i = 0; data != null && i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                JSONObject art = item == null ? null : item.optJSONObject("artist");
                JSONObject album = item == null ? null : item.optJSONObject("album");
                if (art == null || album == null || !norm(clean(item.optString("title"))).equals(want)) continue;
                String around = norm(item.optString("title") + " " + art.optString("name") + " " + album.optString("title"));
                boolean all = true;
                for (String w : extras) if (!around.contains(w)) all = false;
                String image = album.optString("cover_big", "");
                if (all && !image.isEmpty()) return download(image);
            }
        }
        // Original: ein Interpret muss deutlich bekannter sein als der naechste (Deezer-Rang)
        JSONArray data = deezer(clean(track));
        java.util.Map<String, Integer> rank = new java.util.HashMap<>();
        java.util.Map<String, String> image = new java.util.HashMap<>();
        for (int i = 0; data != null && i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            JSONObject art = item == null ? null : item.optJSONObject("artist");
            JSONObject album = item == null ? null : item.optJSONObject("album");
            if (art == null || album == null || !norm(clean(item.optString("title"))).equals(want)) continue;
            String cover = album.optString("cover_big", "");
            if (cover.isEmpty()) continue;
            String who = norm(art.optString("name"));
            int r = Math.max(1, item.optInt("rank", 1));
            Integer old = rank.get(who);
            if (old == null || r > old) { rank.put(who, r); image.put(who, cover); }
        }
        String top = null;
        int first = 0, second = 0;
        for (java.util.Map.Entry<String, Integer> e : rank.entrySet()) {
            if (e.getValue() > first) { second = first; first = e.getValue(); top = e.getKey(); }
            else if (e.getValue() > second) second = e.getValue();
        }
        if (top == null || first < second * 2) return null;
        return download(image.get(top));
    }

    /** Deezer: Interpret-Wort muss passen und der Titel muss gleich anfangen. */
    private static byte[] deezerArtistTitle(String query, List<String> words, String wantTitle) {
        JSONArray data = deezer(query);
        for (int i = 0; data != null && i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            JSONObject art = item == null ? null : item.optJSONObject("artist");
            JSONObject album = item == null ? null : item.optJSONObject("album");
            if (art == null || album == null) continue;
            String ra = art.optString("name", "").toLowerCase(Locale.ROOT);
            boolean match = words.isEmpty();
            for (String w : words) if (ra.contains(w)) { match = true; break; }
            if (!match || !norm(clean(item.optString("title"))).startsWith(wantTitle)) continue;
            String image = album.optString("cover_big", "");
            if (!image.isEmpty()) return download(image);
        }
        return null;
    }

    private static JSONArray deezer(String query) {
        try {
            String json = get("https://api.deezer.com/search?limit=25&q=" + URLEncoder.encode(query, "UTF-8"));
            return json == null ? null : new JSONObject(json).optJSONArray("data");
        } catch (Exception e) {
            return null;
        }
    }

    private static String norm(String value) {
        String plain = java.text.Normalizer.normalize(value == null ? "" : value, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        return plain.replaceAll("[^a-z0-9]", "");
    }

    private static byte[] search(String query, List<String> words, String wantTitle) {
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
                // Auch der Titel muss passen, sonst kommt ein anderes Album desselben Interpreten
                String track = norm(clean(r.optString("trackName", "")));
                if (!wantTitle.isEmpty() && !track.startsWith(wantTitle)
                        && (track.length() < 4 || !wantTitle.startsWith(track))) continue;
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
            netError = true;
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }
}
