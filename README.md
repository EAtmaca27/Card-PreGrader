# Card-PreGrader
Pregrade your Card

Android-App, die das Centering von Pokémon-Karten mit der Handykamera misst.

- **Foto:** Aufnahme in der höchsten Auflösung, die das Handy anderen Apps anbietet; gemessen wird auf dem Standbild.
- **Live:** Messung im laufenden Kamerabild. Handbewegungen werden anhand der Karte herausgerechnet.
- **Import:** Vorhandene Bilder lassen sich aus der Galerie laden und bei Bedarf drehen.
- Der Stand wird nach jedem Schritt gespeichert und unter „Messungen“ fortgesetzt. Fotos und Ergebnisbilder liegen zusätzlich in der Galerie unter `Pictures/Card PreGrader`.
- Reihenfolge: rechts, links, oben, unten; jeweils erst äußerer, dann innerer Rand.
- Lautstärke + (oder Antippen) speichert die Linie, Lautstärke − geht einen Schritt zurück.

## Aufbau
- `measure/`: Rechnung und Bildverfolgung ohne Android-Abhängigkeit (`./gradlew :measure:test`)
- `app/`: Oberfläche und Kamera (`./gradlew :app:assembleDebug`, Tests auf dem Gerät: `./gradlew :app:connectedDebugAndroidTest`)
