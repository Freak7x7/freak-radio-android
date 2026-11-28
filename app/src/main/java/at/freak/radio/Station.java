package at.freak.radio;

import org.json.JSONException;
import org.json.JSONObject;

/** Ein Radiosender: Name, Stream-Adresse und optionales Logo (Drawable-Name). */
public final class Station {
    public final String id;
    public final String name;
    public final String url;
    public final String logo;

    public Station(String id, String name, String url, String logo) {
        this.id = id;
        this.name = name;
        this.url = url;
        this.logo = logo == null ? "" : logo;
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("url", url);
        o.put("logo", logo);
        return o;
    }

    static Station fromJson(JSONObject o) {
        String url = o.optString("url", "").trim();
        if (url.isEmpty()) return null;
        String name = o.optString("name", "").trim();
        if (name.isEmpty()) name = url;
        String id = o.optString("id", "");
        if (id.isEmpty()) id = "s" + Math.abs(url.hashCode());
        return new Station(id, name, url, o.optString("logo", ""));
    }
}
