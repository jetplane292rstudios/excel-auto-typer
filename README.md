# Excel Auto Typer

An Android app (Kotlin, Jetpack Compose, Material 3, MVVM) that reads an `.xlsx` spreadsheet and **types its cells, one character at a time, into whatever text field currently has focus** in any other app. A USB keyboard connected over OTG drives it with global hotkeys.

* No clipboard. No paste. Each character is inserted individually.
* No root. Typing is done by an Android **AccessibilityService**.
* No manifest permissions. The workbook is opened through the system file picker.

> Intended for sideloading. Google Play restricts non-accessibility uses of the Accessibility API.

---

## How it works

| Key (USB keyboard) | Action |
|---|---|
| **CTRL + 1** | Types the cell at the current row/column (default `B<start row>`). Stays on that cell. |
| **TAB** | Lets the TAB reach the target app (focus moves to the next field), waits the configured delay, moves to the next column (B → C → D …) and types that cell. |
| **CTRL + 2** | Moves to the next row, returns to the starting column, and types that cell. |

Example, starting row 10, column B:

```
CTRL+1  -> types B10
TAB     -> types C10
TAB     -> types D10
CTRL+2  -> types B11
TAB     -> types C11 ...
```

Typing speed uses the usual 1 word = 5 characters rule (75 WPM ≈ 160 ms per character), with a small random jitter so the rhythm feels natural. Speed and delay can be changed while the service is running.

### Reading the spreadsheet

* `.xlsx` only (first visible worksheet). A built-in streaming XML reader is used instead of Apache POI: it starts instantly, adds no heavy dependencies, and keeps memory low on very large sheets.
* Empty cells are ignored (nothing is typed; TAB still advances so your form fields stay aligned).
* Shared strings, inline strings, booleans, formula results, numbers and dates are supported. Dates and times are rendered using the cell's own number format (e.g. `15/03/2023`).

---

## Build

### Android Studio
1. Open the `ExcelAutoTyper` folder in Android Studio (Ladybug or newer, JDK 17+).
2. Let Gradle sync (Android Studio will fetch the Gradle 8.13 distribution declared in `gradle/wrapper/gradle-wrapper.properties`).
3. Run the `app` configuration, or **Build ▸ Build APK(s)**.

### Command line
This archive does not include `gradle-wrapper.jar` (a binary file). Generate it once with any Gradle 8.13+ install:

```bash
gradle wrapper --gradle-version 8.13
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

### GitHub Actions
`.github/workflows/android.yml` builds a debug APK on **every push** (and on pull requests / manual runs) and uploads it as the artifact **`excel-auto-typer-debug-apk`**. Open the workflow run and download it from *Artifacts*. The workflow installs Gradle 8.13 itself, so it works with or without a committed wrapper.

### Versions
Android Gradle Plugin 8.13.2 · Gradle 8.13 · Kotlin 2.1.21 · Compose BOM 2024.12.01 · `minSdk 26` · `compileSdk/targetSdk 36` (Android 16).

---

## Setup on the phone

1. Install the APK.
2. Open **Excel Auto Typer** and tap **Open Accessibility settings**. Enable *Excel Auto Typer*.
   * Android 13+ blocks accessibility for sideloaded apps until you allow it: **Settings ▸ Apps ▸ Excel Auto Typer ▸ ⋮ ▸ Allow restricted settings**, then enable the service.
3. Connect a USB keyboard through an OTG adapter.
4. Tap **Select XLSX file**, choose the workbook.
5. Set **Starting row** (default 2), **Starting column** (default B), **Speed** (default 75 WPM) and **Delay after TAB** (default 500 ms).
6. Tap **Start Service**.
7. Switch to the target app, click the first field, press **CTRL+1**.

Settings and the last workbook are remembered (Jetpack DataStore).

---

## Error handling

| Situation | What you see |
|---|---|
| No XLSX selected | "No XLSX file selected" |
| Invalid row / column / speed / delay | Field error + message on Start |
| Accessibility disabled | Banner with a shortcut to settings; Start is refused with a message |
| Unsupported file (.xls, encrypted, corrupt) | "Unsupported file: …" |
| End of sheet | Message + toast; the position does not move |
| End of row (TAB past the last filled cell) | Message + toast; press CTRL+2 |
| Empty cell | "Cell B12 is empty — nothing typed" |
| USB keyboard disconnected | Status turns amber, message + toast |
| No focused field / field rejects input | Message + toast; refocus and press CTRL+1 to retry the cell |

Important messages are also shown as toasts, because the app itself is in the background while you type.

---

## Limitations (please read)

* **Android does not allow a non-keyboard app to inject real key events without root.** The service therefore inserts each character with the Accessibility `ACTION_SET_TEXT` action (new text = existing text with one more character at the cursor, then the cursor is moved). This is real character-by-character typing and never touches the clipboard, but the target app sees *text changes*, not physical key presses.
* Fields that don't expose `ACTION_SET_TEXT` (some games, remote-desktop views, canvas-based editors, certain WebView editors) cannot be typed into. Password fields are refused on purpose.
* In a single-line field a newline inside a cell is dropped by the field.
* While a cell is being typed, extra hotkeys are ignored and TAB is swallowed, so focus can't move mid-cell.
* Only the first visible worksheet is read.
* The USB-keyboard indicator is a heuristic (any non-virtual alphabetic keyboard). Hotkeys still work if it misreports.

---

## Project layout

```
app/src/main/java/com/exceltyper/autotyper/
  MainActivity.kt, ExcelAutoTyperApp.kt, AppContainer.kt
  data/     SettingsRepository.kt           DataStore persistence
  excel/    XlsxSheet.kt, CellFormatter.kt, ColumnUtils.kt
  input/    KeyboardMonitor.kt              USB keyboard connect/disconnect
  typing/   TypingSession.kt, Models.kt     hotkey state machine + typing loop
  service/  TyperAccessibilityService.kt    global key events + text insertion
  ui/       MainScreen.kt, MainViewModel.kt, theme/
```

Unit tests (`./gradlew testDebugUnitTest`) cover column maths and cell formatting.
