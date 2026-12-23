# Freak Radio für Android

Internet-Radio für Handy, Android TV und **Android Auto** – mit Albumcover, Temperatur und eigenen Sendern. Entstanden nach dem Freak-Radio-Plugin für die Dreambox.

## Funktionen

- **Sender:** Radio Wien, Radio NÖ und Music Factory sind dabei. Eigene Sender lassen sich hinzufügen, bearbeiten, verschieben und löschen (Sender lange drücken).
- **Albumcover:** Zum laufenden Lied sucht die App das passende Cover, wenn der Sender den Titel mitschickt. Sonst steht dort das Senderlogo.
- **Android Auto:** Unten im Cover stehen groß Temperatur und Uhrzeit. Neben ⏮ ⏭ gibt es Knöpfe für die Sender, über den Pfeil links oben die Senderliste mit Logos.
- **Funkloch:** Reißt die Verbindung ab, verbindet sich das Radio von selbst wieder und bleibt beim gewählten Sender.
- **Temperatur:** Wetter am ungefähren Standort, alle 15 Minuten neu. Auf Wunsch fährt sie im Auto mit (Einstellungen → 🚗 Temperatur im Auto).
- **Bildschirmschoner** mit Uhr, Cover, Titel und Temperatur.
- **Sicherung** der Senderliste als `Freak_Radio_Backup.json`.
- **Aussehen und Sprache:** Dunkel oder Hell, Deutsch oder Englisch.
- **Updates:** Beim Start und in den Einstellungen sucht die App nach einer neuen Version und installiert sie.

## Android Auto – einmalig einrichten

Die App kommt nicht aus dem Play Store. Deshalb muss Android Auto einmal unbekannte Quellen zulassen:
Android-Auto-Einstellungen → ganz unten 10× auf **Version** tippen → Menü ⋮ → **Entwicklereinstellungen** → **Unbekannte Quellen** einschalten.

## Standort und Dienste

Der ungefähre Standort wird nur für die Temperatur verwendet und dafür an [Open-Meteo](https://open-meteo.com) geschickt, bei Problemen an den norwegischen Wetterdienst [met.no](https://www.met.no). Für die Cover sucht die App mit Interpret und Titel bei iTunes und Deezer. Ein Konto ist für nichts davon nötig.

## Bauen

Jeder Push auf `main` baut per GitHub Actions die APK. Ist das Secret `FREAKRADIO_SIGNING_CONFIG` gesetzt, wird sie fest signiert und als Release `v<versionName>` veröffentlicht; daraus holt der Updater neue Versionen. Vorher `versionName` und `versionCode` in `app/build.gradle` erhöhen.
