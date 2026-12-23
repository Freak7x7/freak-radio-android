package at.freak.radio;

import android.content.Context;

import java.util.HashMap;
import java.util.Map;

/**
 * App language: German (default) or English, chosen in the settings.
 * Texts are written in German in the code; Lang.t() returns the English text when English is on.
 */
final class Lang {
    private static final String PREFS = "freak_language";
    static volatile boolean english;
    private static final Map<String, String> EN = new HashMap<>();

    private Lang() { }

    static void init(Context context) {
        english = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("english", false);
    }

    static void set(Context context, boolean on) {
        english = on;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("english", on).apply();
    }

    /** "Deutsch" or "English" – for the settings row. */
    static String name() { return english ? "English" : "Deutsch"; }

    static String t(String german) {
        if (!english || german == null) return german;
        String en = EN.get(german);
        return en == null ? german : en;
    }

    /** Text with placeholders (%s, %d) in both languages. */
    static String f(String german, Object... args) { return String.format(t(german), args); }

    private static void e(String de, String en) { EN.put(de, en); }

    static {
        e("Sender", "Stations");
        e("Lange drücken: Sender bearbeiten, verschieben oder löschen", "Long press: edit, move or delete station");
        e("⚙  Einstellungen", "⚙  Settings");
        e("Bereit", "Ready");
        e("Verbinde …", "Connecting …");
        e("● Läuft", "● Playing");
        e("Taste drücken oder Bildschirm berühren", "Press a key or touch the screen");
        e("Aus", "Off");
        e("%d Sekunden", "%d seconds");
        e("Bildschirmschoner nach: ", "Screensaver after: ");
        e("Sender wirklich löschen?", "Really delete the station?");
        e("Sicherung wirklich einlesen?", "Really restore the backup?");
        e("Jetzige Senderliste ersetzen", "Replace the current list");
        e("Temperatur im Auto: ", "Temperature in the car: ");
        e("Temperatur im Auto", "Temperature in the car");
        e("fährt mit", "moves along");
        e("letzter Ort", "last place");
        e("Die Temperatur fährt mit: Sie gilt für den Ort, an dem du gerade bist.", "The temperature moves along: it is for the place where you are.");
        e("Im Auto gilt die Temperatur für den Ort, an dem du die App zuletzt am Handy offen hattest.\n\nDamit sie mitfährt, wähle beim Standort „Immer zulassen“. Der Standort wird nur für das Wetter verwendet.", "In the car the temperature is for the place where you last had the app open on the phone.\n\nTo make it move along, choose “Allow all the time” for the location. The location is only used for the weather.");
        e("Abbrechen", "Cancel");
        e("Player startet noch …", "Player is still starting …");
        e("🌡 Tippen: Standort für Temperatur freigeben", "🌡 Tap: allow location for temperature");
        e("🌡 Temperatur wird geladen …", "🌡 Loading temperature …");
        e("🌡 Standort nicht verfügbar", "🌡 Location not available");
        e("🌡 Temperatur nicht verfügbar", "🌡 Temperature not available");
        e(" – tippen", " – tap");
        e("Bearbeiten", "Edit");
        e("Nach oben", "Move up");
        e("Nach unten", "Move down");
        e("Löschen", "Delete");
        e("Mindestens ein Sender muss bleiben.", "At least one station must remain.");
        e("Sender hinzufügen", "Add station");
        e("Sender bearbeiten", "Edit station");
        e("Speichern", "Save");
        e("Bitte eine Adresse mit http:// oder https:// eingeben.", "Please enter an address starting with http:// or https://.");
        e("Dateiauswahl nicht verfügbar.", "File picker not available.");
        e("Sicherung gespeichert.", "Backup saved.");
        e("Speichern fehlgeschlagen.", "Saving failed.");
        e("Keine Sender in der Datei gefunden.", "No stations found in the file.");
        e(" Sender geladen.", " stations loaded.");
        e("Laden fehlgeschlagen.", "Loading failed.");
        e("＋  Sender hinzufügen", "＋  Add station");
        e("⟳  Nach Updates suchen", "⟳  Check for updates");
        e("🌡  Temperatur aktualisieren", "🌡  Refresh temperature");
        e("🖥  Bildschirmschoner: ", "🖥  Screensaver: ");
        e("🖥  Bildschirmschoner starten", "🖥  Start screensaver");
        e("💾  Sicherung speichern", "💾  Save backup");
        e("📂  Sicherung laden", "📂  Load backup");
        e("ⓘ  Über Freak Radio", "ⓘ  About Freak Radio");
        e("Einstellungen", "Settings");
        e("Schließen", "Close");
        e("Sender hinzufügen", "Add station");
        e("Temperatur aktualisieren", "Update temperature");
        e("Menüs: ", "Menus: ");
        e("klein", "small");
        e("normal", "normal");
        e("Start-Ton (Kikeriki): ", "Start sound (cock-a-doodle-doo): ");
        e("An", "On");
        e("Sicherung speichern", "Save backup");
        e("Sicherung wiederherstellen", "Restore backup");
        e("Bildschirmschoner jetzt starten", "Start screensaver now");
        e("Nach Update suchen", "Check for updates");
        e("Über Freak Radio", "About Freak Radio");
        e("Farbe: ", "Colours: ");
        e("Farbe", "Colours");
        e("Dunkel", "Dark");
        e("Hell", "Light");
        e("Freak Radio – Einstellungen", "Freak Radio – Settings");
        e("Bildschirmschoner nach", "Screensaver after");
        e("Tippen: wählen  ·  Zurück: voriges Menü", "Tap: choose  ·  Back: previous menu");
        e("Bearbeiten", "Edit");
        e("Nach oben", "Move up");
        e("Nach unten", "Move down");
        e("Löschen", "Delete");
        e("Über Freak Radio", "About Freak Radio");
        e("\n\nAndroid-Version nach dem Freak-Radio-Dreambox-Plugin.", "\n\nAndroid version of the Freak Radio Dreambox plugin.");
        e("\n\nAndroid Auto: Sender, Titel, Logo und Temperatur in der Medienkarte.", "\n\nAndroid Auto: station, title, logo and temperature in the media card.");
        e("\nTemperatur: Open-Meteo.com (Standort ungefähr).", "\nTemperature: Open-Meteo.com (approximate location).");
        e("Suche nach Updates …", "Checking for updates …");
        e("Noch keine Version auf GitHub veröffentlicht.", "No version published on GitHub yet.");
        e("GitHub antwortet nicht (Fehler ", "GitHub is not responding (error ");
        e("Die neueste Version enthält keine APK.", "The latest version contains no APK.");
        e("Keine Verbindung zu GitHub.", "No connection to GitHub.");
        e(" ist aktuell.", " is up to date.");
        e("Installiert: ", "Installed: ");
        e("\nNeu: ", "\nNew: ");
        e("Update verfügbar", "Update available");
        e("Jetzt installieren", "Install now");
        e("Später", "Later");
        e("Lade Update …", "Downloading update …");
        e("Download fehlgeschlagen.", "Download failed.");
        e("Installation erlauben", "Allow installation");
        e("Bitte im nächsten Fenster „Aus dieser Quelle zulassen“ ", "In the next window please turn on “Allow from this source” ");
        e("einschalten und dann zurück zu Freak Radio gehen.", "and then return to Freak Radio.");
        e("Weiter", "Continue");
        e("Sonnig", "Sunny");
        e("Klar", "Clear");
        e("Heiter", "Mostly sunny");
        e("Fast klar", "Mostly clear");
        e("Teils bewölkt", "Partly cloudy");
        e("Bewölkt", "Cloudy");
        e("Nebel", "Fog");
        e("Nieselregen", "Drizzle");
        e("Gefrierender Niesel", "Freezing drizzle");
        e("Leichter Regen", "Light rain");
        e("Regen", "Rain");
        e("Starker Regen", "Heavy rain");
        e("Glatteisregen", "Freezing rain");
        e("Leichter Schneefall", "Light snow");
        e("Schneefall", "Snow");
        e("Starker Schneefall", "Heavy snow");
        e("Schneegriesel", "Snow grains");
        e("Regenschauer", "Rain showers");
        e("Starke Regenschauer", "Heavy rain showers");
        e("Schneeschauer", "Snow showers");
        e("Gewitter", "Thunderstorm");
        e("Gewitter mit Hagel", "Thunderstorm with hail");
        e("kein Internet", "no internet");
    }
}
