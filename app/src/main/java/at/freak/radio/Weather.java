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

    /** Netzabfrage, nicht im Haupt-Thread aufrufen. Liefert z. B. "4 °C" oder null. */
    static String fetch(double lat, double lon) {
        HttpURLConnection con = null;
        try {
            String url = String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f"
                            + "&current=temperature_2m&timezone=auto", lat, lon);
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(10000);
            con.setReadTimeout(10000);
            con.setRequestProperty("User-Agent", "FreakRadioAndroid");
            if (con.getResponseCode() != 200) return null;
            JSONObject o = new JSONObject(readAll(con.getInputStream()));
            double t = o.getJSONObject("current").getDouble("temperature_2m");
            return Math.round(t) + " °C";
        } catch (Exception e) {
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
