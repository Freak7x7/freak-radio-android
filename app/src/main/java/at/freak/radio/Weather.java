package at.freak.radio;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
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

    /** Standort auch ohne offene App (im Auto): "Immer erlauben" ab Android 10. */
    static boolean hasBackground(Context c) {
        return hasPermission(c) && (Build.VERSION.SDK_INT < 29
                || c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                == PackageManager.PERMISSION_GRANTED);
    }

    /** Im Auto: frischen Standort holen, wenn der letzte aelter als 10 Minuten ist (nicht im Haupt-Thread). */
    @SuppressWarnings("MissingPermission")
    private static Location fresh(Context c, LocationManager lm, Location last) {
        if (Build.VERSION.SDK_INT < 30 || !hasBackground(c)) return last;
        if (last != null && System.currentTimeMillis() - last.getTime() < 10 * 60 * 1000L) return last;
        try {
            String provider = Build.VERSION.SDK_INT >= 31 && lm.hasProvider("fused")
                    ? "fused" : LocationManager.NETWORK_PROVIDER;
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            Location[] got = {null};
            lm.getCurrentLocation(provider, null, Runnable::run, l -> { got[0] = l; done.countDown(); });
            done.await(15, java.util.concurrent.TimeUnit.SECONDS);
            return got[0] == null ? last : got[0];
        } catch (Exception e) {
            return last;
        }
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
                if (RadioService.carConnected) best = fresh(c, lm, best);
                if (best != null) {
                    Store.setLocation(c, best.getLatitude(), best.getLongitude());
                    return new double[] {best.getLatitude(), best.getLongitude()};
                }
            } catch (Exception ignored) { }
        }
        return Store.location(c);
    }

    /** Wettercode (WMO) und Tag/Nacht der letzten erfolgreichen Abfrage; -1 = unbekannt. */
    static volatile int lastCode = -1;
    static volatile boolean lastDay = true;

    /** Grund des letzten Fehlschlags, fuer die Anzeige in der App. */
    static volatile String lastError = null;

    /**
     * Netzabfrage, nicht im Haupt-Thread aufrufen. Liefert z. B. "4 °C" oder null.
     * Zuerst Open-Meteo, bei Problemen der norwegische Wetterdienst (met.no).
     */
    static String fetch(double lat, double lon) {
        String t = openMeteo(lat, lon);
        if (t == null) { lastCode = -1; t = metNo(lat, lon); }
        if (t != null) lastError = null;
        return t;
    }

    private static String openMeteo(double lat, double lon) {
        try {
            String json = get(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,weather_code,is_day", lat, lon));
            if (json == null) return null;
            JSONObject current = new JSONObject(json).getJSONObject("current");
            double t = current.getDouble("temperature_2m");
            lastCode = current.optInt("weather_code", -1);
            lastDay = current.optInt("is_day", 1) == 1;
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

    /** Short German description of the WMO weather code. */
    static String describe(int code, boolean day) {
        switch (code) {
            case 0: return day ? Lang.t("Sonnig") : Lang.t("Klar");
            case 1: return day ? Lang.t("Heiter") : Lang.t("Fast klar");
            case 2: return Lang.t("Teils bewölkt");
            case 3: return Lang.t("Bewölkt");
            case 45: case 48: return Lang.t("Nebel");
            case 51: case 53: case 55: return Lang.t("Nieselregen");
            case 56: case 57: return Lang.t("Gefrierender Niesel");
            case 61: return Lang.t("Leichter Regen");
            case 63: return Lang.t("Regen");
            case 65: return Lang.t("Starker Regen");
            case 66: case 67: return Lang.t("Glatteisregen");
            case 71: return Lang.t("Leichter Schneefall");
            case 73: return Lang.t("Schneefall");
            case 75: return Lang.t("Starker Schneefall");
            case 77: return Lang.t("Schneegriesel");
            case 80: case 81: return Lang.t("Regenschauer");
            case 82: return Lang.t("Starke Regenschauer");
            case 85: case 86: return Lang.t("Schneeschauer");
            case 95: return Lang.t("Gewitter");
            case 96: case 99: return Lang.t("Gewitter mit Hagel");
            default: return "";
        }
    }

    /** Weather icon drawn by the app (emoji show as empty boxes on Fire TV). WMO weather codes. */
    static Bitmap icon(int code, boolean day, int size) {
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        float u = size / 24f;
        boolean clear = code == 0, partly = code == 1 || code == 2, fog = code == 45 || code == 48;
        boolean rain = (code >= 51 && code <= 67) || (code >= 80 && code <= 82);
        boolean snow = (code >= 71 && code <= 77) || code == 85 || code == 86;
        boolean storm = code >= 95;
        if (clear) { if (day) sun(c, u, 12, 12, 5f); else moon(c, u, 12, 12, 7f); return bitmap; }
        if (fog) {
            // Cloud with fog bands below it: the usual fog symbol.
            cloud(c, u, 8.5f, 0xFFECEFF1);
            Paint line = paint(0xFF90A4AE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(1.8f * u);
            line.setStrokeCap(Paint.Cap.ROUND);
            c.drawLine(5 * u, 16.5f * u, 19 * u, 16.5f * u, line);
            c.drawLine(7.5f * u, 19.5f * u, 21 * u, 19.5f * u, line);
            c.drawLine(4 * u, 22.5f * u, 15 * u, 22.5f * u, line);
            return bitmap;
        }
        if (partly) { if (day) sun(c, u, 8.5f, 8f, 3.6f); else moon(c, u, 8.5f, 8f, 5f); }
        boolean low = rain || snow || storm;
        cloud(c, u, low ? 9.5f : 12.5f, rain || storm ? 0xFFB0BEC5 : 0xFFECEFF1);
        if (rain) {
            Paint drop = paint(0xFF4FC3F7);
            drop.setStyle(Paint.Style.STROKE);
            drop.setStrokeWidth(2f * u);
            drop.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 3; i++) c.drawLine((8 + i * 4) * u, 17 * u, (6.8f + i * 4) * u, 21.5f * u, drop);
        }
        if (snow) {
            Paint flake = paint(0xFFFFFFFF);
            for (int i = 0; i < 3; i++) c.drawCircle((8 + i * 4) * u, (i % 2 == 0 ? 18.5f : 21f) * u, 1.4f * u, flake);
        }
        if (storm) {
            Path bolt = new Path();
            bolt.moveTo(12.5f * u, 15 * u); bolt.lineTo(9.5f * u, 19.5f * u); bolt.lineTo(12 * u, 19.5f * u);
            bolt.lineTo(10.5f * u, 23.5f * u); bolt.lineTo(15 * u, 18 * u); bolt.lineTo(12.5f * u, 18 * u);
            bolt.lineTo(14 * u, 15 * u); bolt.close();
            c.drawPath(bolt, paint(0xFFFFD54F));
        }
        return bitmap;
    }

    private static Paint paint(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        return p;
    }

    private static void sun(Canvas c, float u, float x, float y, float r) {
        Paint ray = paint(0xFFFFC107);
        ray.setStyle(Paint.Style.STROKE);
        ray.setStrokeWidth(1.8f * u);
        ray.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            float inner = (r + 1.6f) * u, outer = (r + 3.6f) * u;
            c.drawLine(x * u + (float) Math.cos(a) * inner, y * u + (float) Math.sin(a) * inner,
                    x * u + (float) Math.cos(a) * outer, y * u + (float) Math.sin(a) * outer, ray);
        }
        c.drawCircle(x * u, y * u, r * u, paint(0xFFFFC107));
    }

    private static void moon(Canvas c, float u, float x, float y, float r) {
        Path moon = new Path();
        moon.addCircle(x * u, y * u, r * u, Path.Direction.CW);
        Path bite = new Path();
        bite.addCircle((x + r * 0.55f) * u, (y - r * 0.35f) * u, r * 0.85f * u, Path.Direction.CW);
        moon.op(bite, Path.Op.DIFFERENCE);
        c.drawPath(moon, paint(0xFFFFE082));
    }

    /** Light colour scheme: white clouds get a grey outline so they stay visible. */
    static volatile boolean onLight;

    private static void cloud(Canvas c, float u, float base, int color) {
        if (onLight) {
            Paint edge = paint(0xFF78909C);
            float g = 0.7f;
            c.drawRoundRect(new RectF((4 - g) * u, (base - 1 - g) * u, (21 + g) * u, (base + 4.5f + g) * u), 3.4f * u, 3.4f * u, edge);
            c.drawCircle(9 * u, (base - 0.5f) * u, (4f + g) * u, edge);
            c.drawCircle(14.5f * u, (base - 2.2f) * u, (5.2f + g) * u, edge);
        }
        Paint p = paint(color);
        c.drawRoundRect(new RectF(4 * u, (base - 1) * u, 21 * u, (base + 4.5f) * u), 2.8f * u, 2.8f * u, p);
        c.drawCircle(9 * u, (base - 0.5f) * u, 4f * u, p);
        c.drawCircle(14.5f * u, (base - 2.2f) * u, 5.2f * u, p);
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
            lastError = Lang.t("kein Internet");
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
