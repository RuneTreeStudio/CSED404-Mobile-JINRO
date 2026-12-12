# Project Plan

Créer une application Android pour enregistrer l'état d'un feu piéton manuellement (Feu Rouge / Feu Vert), avec un pavé tactile de 0 à 9, enregistrement d'un timestamp au début de la saisie d'un nombre, boutons de correction (retour arrière et annulation/clear), boutons Feu Rouge et Feu Vert enregistrant la géolocalisation (latitude/longitude), l'orientation du téléphone (boussole), le datetime (du début de saisie ou de l'appui sur le bouton si pas de saisie), et la valeur du compteur. Une deuxième vue liste les points enregistrés, et une vue carte (OpenStreetMap) permet de visualiser les feux enregistrés. Basé sur le croquis fourni.

## Project Brief

# Project Brief: Pedestrian Traffic Light Logger (MVP)

## Features

1. **Traffic Light Data Entry Screen**
   - Numeric keypad (0-9) for entering pedestrian traffic light counter values.
   - Automatic timestamp recording at the exact start of number input.
   - Correction controls including backspace and clear/cancel buttons.
   - Action buttons for **Feu Rouge** (Red Light) and **Feu Vert** (Green Light) to commit the record.

2. **Automated Sensor & Location Capture**
   - Captures device geolocation (latitude and longitude) and phone orientation (compass heading) upon pressing Red or Green light submission.
   - Records the precise datetime (start of number entry or button tap time if no number was entered) alongside the counter value.

3. **Recorded Points List View**
   - A dedicated list view displaying all previously recorded traffic light entries, showing their state, counter value, timestamp, and location coordinates.

4. **OpenStreetMap Visualization**
   - An interactive map view powered by OpenStreetMap to visually inspect and explore all recorded traffic light locations geographically.

---

## High-Level Technical Stack

- **Language:** Kotlin
- **UI Framework:** Jetpack Compose
- **Navigation:** Jetpack Navigation 3 (state-driven)
- **Adaptive Layouts:** Compose Material Adaptive library (`androidx.compose.material3.adaptive`)
- **Concurrency:** Kotlin Coroutines & Flow
- **Location & Sensors:** Android Location Services & SensorManager (for compass orientation)
- **Mapping:** osmdroid (OpenStreetMap library for Android)
- **Persistence Layer:** Room Database (local storage required to persist recorded points for list and map views)

## Implementation Steps
**Total Duration:** 27m 18s

### Task_1_SetupDatabaseAndSensors: Set up Room database (entities, DAO, database) and location/sensor services for capturing GPS location and compass orientation.
- **Status:** COMPLETED
- **Updates:** Room database, entities, DAO, LocationService, and CompassService successfully implemented and verified with assembleDebug.
- **Acceptance Criteria:**
  - Room database entities and DAO configured
  - Location and sensor helper services implemented
  - Project builds successfully
- **Duration:** 13m 18s

### Task_2_TrafficLightDataEntryScreen: Implement Jetpack Compose UI for traffic light data entry with numeric keypad, timestamp, backspace, clear, and red/green submission buttons saving to Room DB.
- **Status:** COMPLETED
- **Updates:** TrafficLightViewModel and TrafficLightScreen successfully implemented with keypad, timestamp tracking on first digit, backspace, clear, location & compass capture, and Room DB persistence. Verified with assembleDebug.
- **Acceptance Criteria:**
  - Data entry screen UI implemented with Jetpack Compose
  - Keypad, timestamp, and red/green capture working
  - Data successfully saved to Room DB
- **Duration:** 2m 26s

### Task_3_ListViewAndMapVisualization: Implement Recorded Points List View and OpenStreetMap (osmdroid) map view screen to display saved traffic light points.
- **Status:** COMPLETED
- **Updates:** TrafficLightListScreen, TrafficLightMapScreen (osmdroid), and bottom navigation successfully implemented and verified with assembleDebug.
- **Acceptance Criteria:**
  - List view displaying recorded traffic light points
  - osmdroid map view rendering red and green traffic lights
  - Navigation between screens working
- **Duration:** 3m 38s

### Task_4_RunAndVerify: Final verification step: run the app, verify stability (no crashes), confirm alignment with user requirements, report critical UI issues, and generate app icon/assets.
- **Status:** COMPLETED
- **Updates:** Critic agent successfully verified app stability, keypad entry, timestamp logging, red/green button persistence with GPS & compass, list view, and osmdroid map view with zero crashes.
- **Acceptance Criteria:**
  - build pass
  - app does not crash
  - make sure all existing tests pass
  - critic_agent verifies application stability and UI alignment
- **Duration:** 7m 56s

