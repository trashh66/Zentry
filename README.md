<p align="center"><img src="docs/zentry-icon.png" alt="Zentry" width="160"></p>

Zentry is a driving app for Android that knows where the cameras and police are.

It warns you before speed, red-light and average-speed cameras, shows police and hazards reported by other drivers, and gets you there with turn-by-turn directions worked out on your phone. Zoe, its built-in voice, tells you what's coming.

It's free, there's no account to make, and once your maps are downloaded, routes work without a signal.

## What you get

- Camera alerts. About 123,000 speed, red-light, bus-lane and average-speed cameras worldwide, with a spoken warning, an arrow showing which way each one faces, and a beep if you're over the limit.
- Live alerts from other drivers. Police, mobile cameras, crashes, hazards and closures reported on Waze, through the free wzsabre app.
- Directions that work offline. Pick the states or provinces you drive in and Zentry downloads their roads, then plans routes on the phone, with speed limits, a fun-roads option, and ways to avoid cameras, police or highways.
- Petrol stops on the way, and a heat map of where police usually are.
- Kilometres or miles, picked for the countries you drive in.
- Zoe, a British voice that works offline. Have her silent, on alerts only, or on alerts and directions. Censor Zoe keeps her language clean, and it's on to start with.
- What's playing in your music app, over the map, if you turn it on.
- Five looks: Vice, Dark, Light, Scanner and Code Rain.
- A floating alert over other navigation apps.

## Will it work on my phone?

Zentry needs Android 8.0 or newer on a 64-bit phone. To check yours, go to Settings > About phone and look at the Android version.

| Works | Doesn't work |
|---|---|
| **Android 8.0 or newer** on a 64-bit phone, which is almost every phone made since 2018 | **Android 7 or older** |
| | **32-bit-only phones**, such as some low-cost Android Go models |

## Set it up

Takes about ten minutes, plus the time your maps take to download.

### 1. Install Zentry

Zentry isn't on the Play Store, so you install it yourself.

1. On your phone, open this address:
   `https://github.com/trashh66/Zentry/releases/latest/download/Zentry.apk`
2. Open the file once it's downloaded. If Android says your browser isn't allowed to install apps, tap Settings, turn on Allow from this source, then go back.
3. Tap Install. If Play Protect says it doesn't recognise the app, tap More details > Install anyway. It hasn't seen Zentry before because it isn't from the Play Store.

### 2. Choose where you drive

1. Open Zentry. It asks where you drive: pick your country, then each state or province you drive in, and tap Download.
2. Allow location and notifications when Android asks.

The road maps download and build in the background, and the notification shows how they're going. A state takes from a few minutes to a couple of hours depending on its size, so Wi-Fi and a charger help. The map works straight away, and routes start as soon as the first one is ready. You can add more later in Settings > Maps & traffic.

### 3. Get the camera database

On the home screen, tap Get next to "Get the speed camera database (2 MB)".

### 4. Turn on live alerts (optional)

Install wzsabre from [wzsabre.rocks](https://wzsabre.rocks/) and open it once. Settings > Live Waze alerts shows whether Zentry can see it.

## Updates

Settings > App > Check for update installs the newest version over the old one. Your maps, places and settings stay.

## If something isn't working

Routes are slow, or say they're using online roads. Your maps are still downloading. The notification, or Settings > Maps & traffic, shows how far along they are.

A map didn't download. Open Settings > Maps & traffic and select Try again. If it says there isn't enough free storage, clear some space first: building a map needs about twice its download size while it works.

No live alerts. Check wzsabre is installed and has been opened once, then look at Settings > Live Waze alerts.

Zoe is quiet. Check Settings > Voice & alerts isn't set to Nothing, and that your media volume is up.

The music doesn't show on the map. In Settings > Music, turn on Show what's playing, then select Turn on notification access. Android only shares what's playing with apps that have it.

Android won't install an update. You probably have a copy you built yourself, which is signed differently. Uninstall it first, then install from the address in step 1. This deletes its maps and settings.

## Your privacy

- Zentry has no account, no ads and no tracking.
- Your location, routes, saved places and heat map stay on your phone.
- It goes online for map pictures (OpenFreeMap), place search (OpenStreetMap's Nominatim and Photon), road map downloads (Geofabrik and BBBike), roads outside your downloaded areas (Overpass), the camera database (wzsabre.rocks) and updates (GitHub).
- The microphone permission is only for the music bars: Android files reading the phone's sound output under it. Zentry never records you. Voice search uses your phone's own speech recognition.

## For developers

### Building

You need JDK 17 or newer and the Android SDK. Or open the folder in Android Studio and use Build > Build APK(s).

```
echo "sdk.dir=/path/to/Android/sdk" > local.properties
./gradlew assembleRelease testReleaseUnitTest
```

Builds you make are signed with your own debug key, so Android won't install one over the version from Releases, or the other way round.

### Project layout

Everything is in `app`, in one package (`com.roadalert`), with plain Android Views. [DEVELOPING.md](DEVELOPING.md) goes through it file by file, and covers releasing a version.

## Credits

- Map and road data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, under the ODbL. Map tiles by [OpenFreeMap](https://openfreemap.org/). Road map downloads from [Geofabrik](https://download.geofabrik.de/) and [BBBike](https://extract.bbbike.org/).
- State and province borders from [Natural Earth](https://www.naturalearthdata.com/) (public domain).
- Camera data: "World cameras by @schuster", via [wzsabre.rocks](https://wzsabre.rocks/). Live alerts from Waze, through wzsabre.
- Zoe's voice is the Piper project's "Alba" model (University of Edinburgh, CC BY 4.0), run with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0).
- Maps drawn with [MapLibre](https://maplibre.org/) (BSD). Compression by [XZ for Java](https://tukaani.org/xz/java.html) (public domain).

Alerts are a guide only. Obey the posted limits and road rules, and never use your phone by hand while driving.

Zentry isn't affiliated with Waze, Google or wzsabre.

## Licence

Zentry is free software, released under the [GNU General Public License v3.0](LICENSE). You can use, change and share it. If you share a changed version, you have to release your source code under the same licence.
