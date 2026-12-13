# Developing Zentry

How the code fits together, how to build it, and the rules it follows. `README.md` is the overview for users.

## Build

- Kotlin 2.1.21, Android Gradle Plugin 8.11.1, Java 17.
- compileSdk 35, targetSdk 34, minSdk 26 (Android 8.0). arm64-v8a only.
- Dependencies: MapLibre `android-sdk-opengl` (the OpenGL build on purpose: it works on more GPU drivers than the Vulkan default), `org.tukaani:xz`, and sherpa-onnx as a local AAR in `app/libs`.
- The UI is built in code (no XML layouts), with the helpers in `Ui.kt` so every theme stays consistent.

```bash
echo "sdk.dir=/path/to/Android/sdk" > local.properties
./gradlew -q assembleRelease testReleaseUnitTest -Dorg.gradle.vfs.watch=false
"$ANDROID_HOME"/build-tools/35.0.0/aapt2 dump badging app/build/outputs/apk/release/app-release.apk | head -1
```

Check the exit code and that `aapt2` shows the new versionName after every build.

**Signing.** Release builds are signed with the key in `signing/roadalert.jks`, its passwords in `signing/signing.properties` (`storePassword`, `keyAlias`, `keyPassword`). Neither file is in this repo. Without either the build uses the debug key (with the key but not the passwords it stops), and the APK can't update an install signed with the release key. The release key must never change: phones would have to uninstall and lose their data.

## Releasing a version

1. In `app/build.gradle.kts`, increase `versionCode` by 1 and set `versionName`.
2. Set `Nav.UA` in `Nav.kt` to `"Zentry/<version> (Android; +https://github.com/trashh66/Zentry)"`. OpenStreetMap's services require a real, identifying User-Agent.
3. Build and run the tests (with the release key in place); check the exit code and the versionName.
4. `tools/publish-release.sh app/build/outputs/apk/release/app-release.apk <versionCode> <versionName>` writes `release/Zentry.apk`, its `.sha256` and `notes.md` (which must contain `versionCode: <n>`: the app reads it).
5. Create a GitHub release tagged `v<version>` with `notes.md` as its description and the APK and `.sha256` as assets. The app's updater (`AppUpdate.kt`) reads the latest release.

**Or let GitHub do steps 3 to 5.** After steps 1 and 2, commit and push, then push a tag: `git tag v<version> && git push origin v<version>`. `.github/workflows/release.yml` checks the tag matches `versionName` and `Nav.UA`, runs the tests, builds the APK with the release key, checks its signature, and creates the release. It needs four repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 signing/roadalert.jks` (on a Mac: `base64 -i signing/roadalert.jks`) |
| `STORE_PASSWORD` | `storePassword` from `signing/signing.properties` |
| `KEY_ALIAS` | `keyAlias` |
| `KEY_PASSWORD` | `keyPassword` |

Without them the workflow stops rather than publish an APK that can't update existing installs. `.github/workflows/build.yml` runs the tests and a debug build on every push and pull request; it needs no secrets. Both only run in `trashh66/Zentry`.

## Architecture, file by file

### Screens and app shell
| File | What it does |
|---|---|
| `MapActivity.kt` (~3000 lines) | The whole main UI on one MapLibre map. There are four screens (`enum Screen { BROWSE, SEARCH, PLAN, NAV }`), switched by `setScreen()`. It holds the map layers (cameras, alerts, petrol, route, "me"), the menu, the browse sheet, search, route planning UI, the nav trip bar and turn banner, the zoom pad, the petrol button, the police-report button, the music pill and the full music player. |
| `SettingsActivity.kt` | Settings: theme, map, units, **Your vehicle** (arrow or car picture, facing, size, glow, with a preview), road maps per region, live traffic key (NSW only), range rings, alerts and voice (voice choice, Alba's volume, music while speaking), **Music** (on/off, notification access, real or gentle bars, Bluetooth bars delay), Waze plugin, heat map, overlay, camera types, reports, logs. |
| `LogsActivity.kt` | Menu > Crash & error logs: view, share, copy and clear. |
| `SabreReturnActivity` (in `Sabre.kt`/`WzSabre.kt`) | Receives the result when the wzsabre plugin hands control back. |
| `Ui.kt` | Themes (Vice, Dark, Light, Scanner, Code) and the `Zen` palette, plus view helpers: neon panels, glass fills, gradients, `EditText.zenInput()` (cyan cursor, vertically centred text), and status/nav bar colouring (`themeBars`). |
| `Look.kt` | Picks the map style JSON for the theme. |
| `Hud.kt` | `MeArrow`: the "you" marker: the theme's arrow or the user's car picture (`filesDir/vehicle.png`, turned so the front points up, sized in dp), with an optional glow. `signature()` tells the map when to redraw it. |

**What each screen shows:**
- **BROWSE**:
  - the map;
  - a collapsible "Where to?" sheet with saved and recent places and petrol chips;
  - on the right, top to bottom: recentre, the zoom +/− pad, petrol and police report;
  - the music pill (if music is on and something played in the last 10 minutes) just above the Where to? sheet.
- **SEARCH**: the search box. Type-ahead suggestions come from saved and recent places plus Photon after 350 ms and 3 or more characters. Pressing Enter runs a full Nominatim search.
- **PLAN**:
  - up to three route choices;
  - route option chips (Fun route, Avoid cameras, Avoid police, Avoid highways);
  - "Go now".

  The police/alert list is hidden here.
- **NAV**:
  - the turn banner and trip bar (end, ETA, distance; the old overview button was replaced by a spacer);
  - the map follows you with speed-based zoom, plus the user's +/− offset (`zoomShift`);
  - the music pill sits just above the trip bar.

**Where you sit on the screen.** While the map follows you (navigation, and browsing with the sheet folded or in driving mode), your icon sits 70% of the way down the screen (`CAR_AT`, `carPadding()`), so most of the map shows the road ahead. With the Where to? sheet open, you're centred in the visible part.

**Direction when stopped.** The map and your icon keep the last GPS direction of travel when you stop (`travelled`, `lastTravel`). The phone's compass is only used before the first GPS heading, because a car mount throws it off.

**Alerts at the top.** At most 3 (`MAX_ALERTS`), police first, then the rest by distance. Hidden while planning.

**Driving mode (BROWSE only).** Above 10 km/h with no trip, the browse sheet hides and a small search button (`driveBar`) appears where the nav X would be; the music pill goes to the very bottom, under that button. Driving mode ends after 120 s below 3 km/h. See `updateDrivingMode()`.

**Music pill and player** (`buildMusicPill`, `buildMusicPlayer`, `placeMusic`, `renderMusic`). The pill shows art, song and artist (scrolling when long, faded edges), back, play/pause, skip, a progress line and faint equaliser bars. Tapping the art opens the player app. Tapping the pill opens the full player (big art, draggable progress, big buttons, no bars) only below 5 km/h; it folds away after 3 s above 10 km/h. `placeMusic()` moves the one pill view between three spots in `bottomCol` and only when the spot changes.

**Browse sheet.** Swipe down to fold it to just "Where to?", swipe up or tap the handle to open it (`setSheetOpen`). The zoom pad hides while the sheet is open (`showZoom()`).

**Screen.** `FLAG_KEEP_SCREEN_ON` is set in MapActivity, Settings and Logs, so the screen stays on whenever Zentry is in front.

### Background
| File | What it does |
|---|---|
| `DriveService.kt` | A foreground service of type location. It owns GPS, matches alerts ahead of you, and speaks them (Alba or system TTS) with the custom lines. It shows the overlay when another app is in front and publishes `DriveState` for the screens. When GPS has had no fix for 10 s it also takes Wi-Fi/mobile location, but only to put you on the map (no alerts, directions or re-routes from it). Speaking asks other audio to turn down (or pause, per Settings) as soon as a line starts being made; `sentence` makes sure only the newest line lets the music back up; `Music.voiceSpeaking` holds the bars still. |
| `HeatService.kt` + `HeatDb.kt` + `Sweep.kt` | An optional background sweep over the regions you drive in (`Maps.sweepArea`) that asks wzsabre for alerts square by square (`SweepPlan` splits busy squares), saving every alert to SQLite for the heat map. The grid is fixed worldwide, counted from NSW's corner; `Nsw` is a rough outline used for NSW. |
| `MapUpdateService` (`MapUpdate.kt`) | Downloads road maps for the queued regions (`MapDownloads`): a Geofabrik extract where one matches the region, else a BBBike rectangle extract; converts it with `MakeRoads` (adding the official NSW speed zones for NSW) and puts it in place with `Maps.put`. |
| `BootReceiver` | Restarts what is needed after the phone boots. |

### Alerts and data
| File | What it does |
|---|---|
| `Data.kt` | `CameraDb`: downloads and stores the WzSabre ExCam camera feed (`https://wzsabre.rocks/cameras`). |
| `Core.kt` | `Geo` maths (distance, bearing and so on), and camera categories decoded from the ExCam `flg` bit mask. |
| `Sabre.kt`, `WzSabre.kt` | The crowd-alert plugin bridge. `CrowdKind` covers police, mobile camera, crash, hazard and closure. It handles alert parsing, the reporter's heading, and confirmation and expiry. |
| `Police.kt` | Police alerts on your side versus the opposite side or cross street (`Side`), and the user's own spotted reports. |
| `Traffic.kt` | Live Traffic NSW hazards (`api.transport.nsw.gov.au/v1/live/hazards/`, with header `Authorization: apikey <key>`) plus Waze incidents. `Period` handles roadworks that apply only at certain times. Only on when NSW is one of your regions (`Maps.inNsw`), with the user's own key from Settings. Failed lookups back off (no signal). |
| `SpeedZones.kt` | Official TfNSW Speed Zones and School Zones open data (CC BY 4.0), baked into the NSW road map when it is downloaded. Elsewhere limits come from OpenStreetMap `maxspeed` tags. |
| `Limits.kt` | Finds the road you're on and its limit (`LimitNow`, with notes such as "School zone"). |
| `Lines.kt` | The custom spoken lines (police, mobile cameras, pit stop, fun route), picked at random. `Lines.censored` (Settings: Censor Zoe) swaps in plain versions. |
| `Music.kt` | Music on the map. `MusicListener` (the notification-access switch Android requires), `Music` (follows the playing app's media session: song, art, play/pause, skip, seek, Bluetooth output check), `Spectrum` (Visualizer on the phone's output mix, needs RECORD_AUDIO, no microphone use), `BandAnalyzer` (16 log bands 35 Hz–12 kHz, auto gain with headroom, bass lift and hit "punch") and `LevelQueue` (draws the bars late for Bluetooth). The pill and full player are built in `MapActivity` (`buildMusicPill`, `buildMusicPlayer`, `placeMusic`); the bars view is `MusicBars` in `Ui.kt`. |
| `Places.kt` | Saved places (home, work, favourites) and recent places. |
| `Fuel.kt` | Petrol stations and `FuelGlyph`. Map stations are **grey**; the station you're heading to is a tile in the **theme's accent colours** (`Zen.hot`) in a white reticle (`FuelGlyph.target(tile, colors, glyph)`, layer `fuel-target`). The refill button uses the same theme colours. |
| `Data.kt` (`Prefs`, `Units`) | Every setting, and kilometres/miles formatting (`Units`; `Units.now` for code with no Context). Newer ones: `albaVolume` (10–100, 50 = Alba's own level), `musicWhileSpeaking` (duck/pause), `musicOn` (off by default), `musicBars` (real/gentle), `barsDelayMs` (250), `meIcon` (arrow/car), `meGlow`, `carFacing` (0/90/180/270), `carSize` (dp, 56). |

### Routing
| File | What it does |
|---|---|
| `Roads.kt` | `RoadPack`: one road file (0.1° tiles, memory-mapped from app storage). `RoadSet`: every region's file as one; nearby areas spanning a border load into one graph, with points joined by their coordinates (`placeId`) and roads both files hold kept once (`wayKey`). |
| `Maps.kt`, `Regions.kt` | `Maps`: the road maps on the phone (`roads/maps.txt`), which regions each stands for, and opening them as a `RoadSet`. `RegionCatalog`: the countries and states/provinces that can be picked, with outlines, from `assets/regions.txt` (made by `tools/make_regions.py` from Natural Earth). |
| `RegionsActivity.kt` | "Where do you drive?": the first-run screen (it must be answered) and Settings > Maps > Add a state or province. Picking regions also picks kilometres or miles (`Units.chooseFor`). |
| `MakeRoads.kt`, `Pbf.kt`, `Scratch.kt` | Converts an OSM `.osm.pbf` file into the road pack format (pure Kotlin; also used in tests). Lists that grow with the region (node ids, points, way records, tile entries) live in memory-mapped scratch files beside the output (`BigLongs`, `BigInts`, `ByteSink`), sorted in 32 MB pieces and merged (`externalSort`), so even Texas (24 million points) converts in under 300 MB of memory. It needs free storage of about twice the `.osm.pbf` (checked before downloading). |
| `Route.kt` | `RoadGraph` (compact directed graph, costs in seconds) and `Router` (Dijkstra/A*). It also has the avoid options, the fun route and alternatives, `Reroute` (fast re-routing from where you are) and `Overpass` (roads outside your downloaded regions, with several mirror servers). |
| `Nav.kt` | Planning entry point plus geocoding. `search` uses Nominatim for the full search. `suggest` uses Photon for type-ahead, because Nominatim's policy forbids autocomplete. Also holds `UA`. |
| `Guidance.kt` | Turns a route into `Maneuver`s ("Turn right onto …"). |
| `Trip.kt` | Live trip state: progress along the route, off-route detection, re-route triggering, and the petrol stop (`Trip.stop`). See "Off-route logic" below. |

**Off-route logic** (`offRouteLimit(speedMps, joined)`, top level in `Trip.kt`):
- Under 2.5 m/s (about 9 km/h) it returns null, meaning never off-route, because GPS drifts while you're stopped.
- At the start of a trip, before you have first come within 25 m of the route (`joined`), the limit is 100 m. This allows for car parks and driveways that the road map doesn't have. Re-routes count as already joined.
- After that, the limit is 20 m + 0.5 × speed (m/s), capped at 40 m. While moving faster than 4 m/s, parts of the route going the other way are ignored when finding where you are.
- Re-routes below about 25 km/h are shown on screen but not spoken.

### Voice
| File | What it does |
|---|---|
| `Voice.kt` | `Alba`: the sherpa-onnx offline TTS with the Piper "alba" voice. A worker thread owns the `AudioTrack`, and a newer line cuts off an older one (the `turn` counter). Falls back to Android TTS. `boost()` applies the volume slider: up to 2x, with peaks rounded off above 0.8 instead of clipped. |

**Important:** sherpa-onnx's JNI looks up a Java method `invoke([F)Ljava/lang/Integer;` on the callback object. Kotlin 2 compiles lambdas with invokedynamic, so they have no such method, and passing one crashed the app natively. The callback is therefore the named class `Alba.Sink : (FloatArray) -> Int`. **Don't turn it back into a lambda.** `AlbaSinkTest` guards this.

### Permissions (manifest)
Location (fine and coarse), foreground service (location, data sync), notifications, overlay, boot, battery optimisation, internet, plus for music: `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS` (the Visualizer on the phone's output; the microphone is never opened) and the `MusicListener` notification listener service (Android's gate for reading media sessions). Music permissions are only asked for when the user turns music on.

### Logs and diagnostics (`Logs.kt`)
- `ZentryApp` starts the logger before anything else.
- Every crash writes its own `filesDir/logs/crash-<yyyyMMdd-HHmmss>.txt`. It holds the stack trace and the tail of the error log.
- Errors and warnings go to `filesDir/logs/errors.txt`, which rolls to `errors-old.txt` at 400 KB.
- At start, `lastExit()` logs why the previous run ended, using `ApplicationExitInfo`. For a native crash on API 31 and later, it reads the tombstone protobuf and logs a "native crash detail:" summary: signal, fault address, abort message and up to 24 frames of the crashing thread (the `Tombstone` object).
- Users share these files from Menu > Crash & error logs. Ask for them when something crashes.

## Regions and road maps

- The user picks a country and its states/provinces (`RegionsActivity`). Each region gets its own road file, `filesDir/roads/<region id>.bin`, listed in `roads/maps.txt` (`file|regions|source|madeAt`).
- Downloads run in `MapUpdateService`, one region after another, and survive restarts (the queue is in the `mapupdate` preferences). Geofabrik is used where its index has a file for the region (matched by ISO 3166-2 code, or a single-region country by its country code); otherwise BBBike makes an extract of the region's bounding box (`email=nobody`, area in km²), which can take a while to prepare.
- Region outlines are grown about 3 km so border roads are in both files. When routing near a border, both files load into one graph.
- NSW-only extras (official limits and school zones, Live Traffic NSW and its API key field) are hidden unless NSW is one of the user's regions.
- `tools/make_regions.py` rebuilds `assets/regions.txt` from Natural Earth's admin-1 file (needs `shapely`). Big countries list states; countries with many small units use Natural Earth's region groups.

## External services

| Service | Used for | Notes |
|---|---|---|
| wzsabre.rocks (camera feed + plugin app) | Cameras, crowd alerts, heat sweep | The plugin is installed separately |
| Geofabrik, BBBike | Region road maps | Downloaded on the phone |
| OpenFreeMap | Map tiles | |
| Nominatim (openstreetmap.org) | Full place search | No autocomplete allowed; send a real UA |
| Photon (photon.komoot.io) | Type-ahead suggestions | Debounce 350 ms, at least 3 characters |
| Overpass (several mirrors) | Roads outside the downloaded regions | Tried in turn |
| GitHub Releases | App updates | |
| Live Traffic NSW API, TfNSW open data | NSW incidents, NSW speed and school zones | NSW only; the user's own key |
| Music apps | Now playing and controls | On the phone only, through Android media sessions |

## Tests

`./gradlew testReleaseUnitTest -Dorg.gradle.vfs.watch=false` runs about 120 JVM tests. Road tests use a real NSW road file in `app/src/test/data/nsw.pack` (`TestRoads`).

Android classes such as `Looper` or `Color` can't load in these tests. Keep testable logic in pure Kotlin or at the top level of a file.

## Rules

- No emojis in the app: icons are drawn vectors. No other brands' logos or artwork.
- Plain, friendly wording ("Where to?", "Couldn't get suggestions").
- Optional features stay off by default and ask for permissions only when turned on.
- `Alba.Sink` must stay a named class: sherpa-onnx's JNI looks up `invoke([F)Ljava/lang/Integer;` on the callback, which a Kotlin lambda doesn't have (`AlbaSinkTest` guards this).
- No API keys in the repo or the APK: users enter their own.
- Don't fetch Waze data directly; live alerts come only through the wzsabre plugin.
- Comments are one-line headings above functions and classes; nothing inside function bodies.
