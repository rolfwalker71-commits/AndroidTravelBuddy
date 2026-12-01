# TravelBuddy für Android

Reiseplanung für Familie und Mitreisende – die Android-Version der iOS-App TravelBuddy, gebaut mit Kotlin,
Jetpack Compose und Material 3 im «Ticket»-Design (Papier, Tinte, Zinnoberrot; Barlow und IBM Plex Mono).
Die App ist ein Client des TravelBuddy-Servers (gleiche API wie Web und iOS).

## Funktionen

- **Heute** während einer Reise: «Als Nächstes» mit Countdown-Ring, Tagesband, Einträge mit Tagesrolle
  (Check-in, Aufenthalt, Check-out …), morgen, Aufgaben, Fristen, Vorschläge, Kassensaldo.
- **Reisen**: nach Phase gruppiert (Unterwegs, Demnächst, Vergangen), Suche, Reise anlegen/bearbeiten/löschen,
  Plan mit Verlauf und Tagen, Kalenderexport (ICS), Mitreisende mit Gäste-Links.
- **Ereignisse** (13 Typen aus dem gemeinsamen Katalog): Ticket-Karte mit den wichtigen Angaben, Karte mit Orten,
  Route, Buchungsdaten mit Herkunft, Dokumente, Kommentare, Bilder, Vorschläge bestätigen/zusammenführen,
  katalog­gesteuertes Formular mit Flughafen- und Ortssuche, Zeitzonen, Passagieren und Preis.
- **Dokumente**: Upload (Datei, Foto, Kamera) mit Auswertung durch den Server, PDF-Ansicht, offline verfügbar,
  Prüfliste für Vorschläge, Teilen-Menü von Android («Teilen → TravelBuddy»).
- **Kasse**: Salden, Ausgleichsvorschläge, Ausgaben in Fremdwährung mit Kurs, Aufteilung gleich/Anteile/exakt,
  Rückzahlungen.
- **Karte**: MapLibre mit OpenFreeMap-Vektorkarten (ohne Schlüssel), Typ-Markern, Route und Tagesfilter.
- **Konto**: Mitteilungsarten, Geräte, Passwort, Hilfe, Version, App-Update aus den GitHub-Releases.
- **Widgets** (Als Nächstes, Reise, Heute, Reisekasse) und eine **laufende Mitteilung** während der Reise.
- Offline lesbar (letzter Stand), Datum `dd.mm.yyyy`, Zeit `hh:mm`, Zahlen de-CH.

## Installation

APK aus dem neuesten [Release](https://github.com/rolfwalker71-commits/AndroidTravelBuddy/releases/latest)
herunterladen und öffnen. Danach aktualisiert sich die App über **Konto → App-Update**.

## Entwicklung

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew assembleDebug                         # Debug-APK (Server-Vorgabe http://10.0.2.2:7780 für den Emulator)
sh scripts/release.sh 2026120102 "Was ist neu"  # signierte APK, Tag, GitHub-Release mit APK und icon.png
```

Architektur und Konventionen: [`CLAUDE.md`](CLAUDE.md).
