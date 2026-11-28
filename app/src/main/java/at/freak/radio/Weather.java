package at.freak.radio;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** Aktuelle Temperatur am Standort ueber Open-Meteo (kostenlos, ohne API-Schluessel). */
public final class Weather {
    private Weather() { }

    static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Neuester bekannter Standort des Geraets; wird zwischengespeichert. */
    @SuppressWarnings("MissingPermission")
    static double[] location(Context c) {
        if (hasPermission(c)) {
            try {
                LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
                Location best = null;
                String[] providers = Build.VERSION.SDK_INT >= 31
                        ? new String[] {"fused", LocationManager.NETWORK_PROVIDER,
                                LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER}
                        : new String[] {LocationManager.NETWORK_PROVIDER,
                                LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER};
                for (String p : providers) {
                    Location l;
                    try { l = lm.getLastKnownLocation(p); } catch (Exception e) { l = null; }
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                }
                if (best != null) {
                    Store.setLocation(c, best.getLatitude(), best.getLongitude());
                    return new double[] {best.getLatitude(), best.getLongitude()};
                }
            } catch (Exception ignored) { }
        }
        return Store.location(c);
    }

    /** Grund des letzten Fehlschlags, fuer die Anzeige in der App. */
    static volatile String lastError = null;

    /**
     * Netzabfrage, nicht im Haupt-Thread aufrufen. Liefert z. B. "4 °C" oder null.
     * Zuerst Open-Meteo, bei Problemen der norwegische Wetterdienst (met.no).
     */
    static String fetch(double lat, double lon) {
        String t = openMeteo(lat, lon);
        if (t == null) t = metNo(lat, lon);
        if (t != null) lastError = null;
        return t;
    }

    private static String openMeteo(double lat, double lon) {
        try {
            String json = get(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m", lat, lon));
            if (json == null) return null;
            double t = new JSONObject(json).getJSONObject("current").getDouble("temperature_2m");
            return Math.round(t) + " °C";
        } catch (Exception e) {
            lastError = "Open-Meteo: " + e.getClass().getSimpleName();
            return null;
        }
    }

    private static String metNo(double lat, double lon) {
        try {
            String json = get(String.format(Locale.US,
                    "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f",
                    lat, lon));
            if (json == null) return null;
            double t = new JSONObject(json).getJSONObject("properties")
                    .getJSONArray("timeseries").getJSONObject(0)
                    .getJSONObject("data").getJSONObject("instant")
                    .getJSONObject("details").getDouble("air_temperature");
            return Math.round(t) + " °C";
        } catch (Exception e) {
            lastError = "met.no: " + e.getClass().getSimpleName();
            return null;
        }
    }

    private static String get(String url) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(10000);
            con.setReadTimeout(10000);
            // met.no verlangt eine eindeutige Kennung mit Kontakt
            con.setRequestProperty("User-Agent",
                    "FreakRadioAndroid/0.2 github.com/Freak7x7/freak-radio-android");
            con.setRequestProperty("Accept", "application/json");
            int code = con.getResponseCode();
            if (code != 200) {
                lastError = "HTTP " + code;
                return null;
            }
            return readAll(con.getInputStream());
        } catch (java.net.UnknownHostException e) {
            lastError = "kein Internet";
            return null;
        } catch (Exception e) {
            lastError = e.getClass().getSimpleName();
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    static String readAll(InputStream in) throws java.io.IOException {
        try (InputStream is = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
