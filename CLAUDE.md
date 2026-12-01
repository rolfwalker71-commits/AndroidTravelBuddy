# CLAUDE.md

AndroidTravelBuddy ist die native Android-App (Kotlin, Jetpack Compose, Material 3, minSdk 28, compileSdk 37.1, targetSdk 36) zur Reiseplanung. Sie ist der möglichst 1:1-Nachbau der iOS-App `../../iOS/TravelBuddy/ios` (SwiftUI) mit denselben Bildschirmen, Texten und Regeln, als Client des TravelBuddy-Servers (`../../iOS/TravelBuddy/server`, API-Vertrag `../../iOS/TravelBuddy/docs/CONTRACT.md`, Design `docs/DESIGN.md`). Repo `rolfwalker71-commits/AndroidTravelBuddy`. Aufbau analog `../AndroidNutrisight`.

## Befehle

Gradle ohne Android Studio. Java 21 (Temurin), Android-SDK unter `~/Library/Android/sdk` (`local.properties`).

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew assembleDebug                          # Debug-APK
sh scripts/build-apk.sh 2026120102               # signierte Release-APK nach ../AndroidTravelBuddy-<Version>-<Build>.apk
sh scripts/release.sh 2026120102 "Was ist neu"   # bauen, committen, taggen, pushen, GitHub-Release mit APK + icon.png
```

## Architektur

Paket `ch.rolfwalker.travelbuddy`, ein Modul.

- `core/`: reine Logik, 1:1 aus dem iOS-Kit portiert. `Models.kt` (alle API-Formen, kotlinx.serialization, nachsichtig: `TBJson`), `Json.kt` (JsonElement-Helfer `.str/.int/.bool/.arr/.obj/.isBlankValue` = iOS `JSONValue`), `TBDate.kt` (`TBDate`, `TripClock`, `AppClock`, `CountdownText`, `Format`; Zeitpunkte als epoch ms, Zonen `java.time.ZoneId`), `Money.kt` (`Money`, `Currency`, `SplitCalculator`, `BalancePhrase`; Beträge `Long` in Minor Units), `Catalog.kt` (Ereignis-Katalog aus `assets/event-types.json` bzw. `/v1/meta/event-types`), `Logic.kt` (`TripTimeline`, `TripListLogic`, `DayRules`, `TodayPlanner`, `EventFacts`, `VersionLine`, `PasswordPolicy`, `NotificationPrefs`, `AppDestination` Deep Links), `EventDraft.kt`, `ExpenseDraft.kt` (Formularzustände, unveränderlich, ändern per Kopie).
- `api/ApiClient.kt`: OkHttp-Client für `/v1` (Bearer, Fehlerumschlag → `ApiError`, `userMessage`, `writeMessage`, `isOffline`), alle Endpunkte. `ServerURL`, `MediaPath`.
- `data/`: `AppModel` (Sitzung, Login, Token in SharedPreferences, erzeugt `TravelStore`), `TravelStore` (Compose-State: Katalog, Reisen, Details, Heute, Inbox; offline über `OfflineStore`), `LedgerModel` (Reisekasse), `OfflineStore` (JSON-Cache + Dokumentdateien), `Prefs`/`EventImagePrefs` (Geräteeinstellungen), `SummarySync` (Widget-Cache `/v1/summary`).
- `ui/`: `theme/Theme.kt` (Material 3 Farbschema aus den Ticket-Tokens, `TB.colors` für Papier/Tinte/Zinnober/Typfarben, `TBType.text/title/mono/label`, Schriften Barlow, Barlow Semi Condensed, IBM Plex Mono), `components/` (`Components.kt` TBLabel, TypeBadge, StatusChip, TBChip, OriginDot, StateMessage, InlineMessage, OfflineBanner, PlainCard, TicketCard, Perforation, FactGrid, CountdownRing, DayBand, DayDots, TravelerAvatar, BalanceBar, StatTile, InfoRow; `Images.kt` RemoteImage (Bild mit Token), TripCover, IllustrationCard/IllustrationImage (SVG aus `assets/illustrations`), HelpCard; `Scaffolds.kt` TBScreen, Refreshable, ScreenColumn, FormDialog, ConfirmDialog, ErrorDialog, FormSection, LocalSnackbar; `Fields.kt` TBTextField, DateField, TimeField, ChoiceField, CurrencyField, ZoneField, SwitchRow; `Maps.kt` OsmMap (MapLibre, OpenFreeMap-Vektorkarten), MapPoints, PlaceResolver (Android Geocoder), MapsLauncher), `Router.kt` (Tabs Heute/Reisen/Kasse/Konto mit eigenen Stapeln, `Route`, `Router.push/pop/open`), `AppRoot.kt` (Login/Main, `LocalStore`, `DeepLinkInbox`, `RouteView`), `LoginScreen.kt`.
- `features/<bereich>/`: Bildschirme je Bereich (trips, events, maps, today, ledger, documents, account).

## Konventionen

- UI-Sprache nur Deutsch (Schweizer Schreibweise, nie «ß»), Texte wörtlich aus iOS übernehmen. Anzeige Datum `dd.MM.yyyy` (`TBDate.display/longDay/shortDay`), Zeit `HH:mm`, Zahlen de-CH (`Money.formatted`). API/Speicher bleiben ISO.
- Material-3-Komponenten (TopAppBar, Card, ListItem, Buttons, Dialoge, NavigationBar), gefärbt mit den Ticket-Tokens. Farben nur über `TB.colors`/`MaterialTheme.colorScheme`.
- Schreibende Aktionen: Fehler mit `e.writeMessage` zeigen. Lesende fallen offline auf den Cache zurück (`OfflineBanner`).
- Unterschiede zu iOS: Karten MapLibre mit OpenFreeMap (Vektorstil, ohne Schlüssel) statt MapKit; keine Push-Mitteilungen (Server kennt nur APNs) → stattdessen laufende Benachrichtigung während der Reise; Widgets mit Glance; Teilen-Menü über Android-Share-Intent.
- Version: `versionName` = `VERSION` des iOS-Repos (0.1.0), `versionCode` `yyyymmddNN` in `app/build.gradle.kts`.
- Signierung: `travelbuddy-release.jks` + `keystore.properties` lokal, in `.gitignore`.
- Code-Kommentare und Commit-Messages Englisch.
