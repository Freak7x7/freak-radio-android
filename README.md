# Freak4all Radio für Android (früher Freak Radio)

Android-Version nach dem Freak-Radio-Dreambox-Plugin. Läuft auf Handy, Android TV und **Android Auto**.

## Funktionen

- Sender: Radio Wien, Radio NÖ und Music Factory. Eigene Sender lassen sich hinzufügen, bearbeiten, verschieben und löschen (Sender lange drücken).
- **Android Auto:** Freak Radio erscheint als Medien-App. Die Medienkarte rechts zeigt Sender, laufenden Titel (falls vom Sender gesendet), Logo und die **aktuelle Temperatur** („Radio Wien · 4 °C“). Die Senderliste wird als Kacheln angezeigt. Weiter/Zurück wechselt den Sender, Play ohne laufende Wiedergabe startet den zuletzt gehörten Sender.
- **Temperatur** am ungefähren aktuellen Standort über [Open-Meteo](https://open-meteo.com) (kostenlos, ohne Konto). Sie wird alle 15 Minuten aktualisiert.
- **Updater:** Beim Start und über „Updates“ prüft die App die [GitHub-Releases](https://github.com/Freak7x7/freak-radio-android/releases), lädt eine neue Version und startet die Installation.
- Sicherung der Senderliste als `Freak_Radio_Backup.json`.

## Android Auto – einmalig einrichten

Die App kommt nicht aus dem Play Store. Deshalb muss Android Auto einmal unbekannte Quellen zulassen:
Android-Auto-Einstellungen → ganz unten 10× auf **Version** tippen → Menü ⋮ → **Entwicklereinstellungen** → **Unbekannte Quellen** einschalten.

## Build

Jeder Push auf `main` baut per GitHub Actions die APK. Ist das Secret `FREAKRADIO_SIGNING_CONFIG` gesetzt, wird sie fest signiert und als Release `v<versionName>` veröffentlicht. Diese Releases sind die Quelle für den Updater. Für ein Update `versionName` und `versionCode` in `app/build.gradle` erhöhen.
