# Apps for Rokid Glasses RV101

Four separate apps for the Rokid Glasses RV101 (monochrome green display). Camera,
Horizon and Guitar Muster have Russian and English text on the glasses (menu item «Язык / Language», Russian by
default); Navigation is in Russian only.

| App | What it does | Installs on | Download |
|---|---|---|---|
| 📷 [**Camera**](app/README.md) | photo and video with smooth zoom, controlled by the ring | glasses | [ZoomCamera.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/ZoomCamera.apk) |
| ✈️ [**Horizon**](horizon/README.md) | artificial horizon from the glasses' own sensors | glasses | [Horizon.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/Horizon.apk) |
| 🧭 [**Navigation**](navglasses/README.md) (test version) | turns and a map from OsmAnd on the phone | glasses **and** phone | [Navigation-GLASSES.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/Navigation-GLASSES.apk)<br>[Navigation-PHONE.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/Navigation-PHONE.apk) |
| 🎸 [**Guitar Muster**](guitar/README.md) (test version) | tuner, chords, strumming, tabs, transcription by ear | glasses | [GuitarMuster.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/GuitarMuster.apk) |

The download links never change: they always give the newest published version.
Now published: Camera 2.11.1, Horizon 1.8, Navigation 0.7.12 (phone app 0.6.12), Guitar Muster 0.3.

## 📷 Camera

<img src="docs/images/camera.png" width="220" align="right" alt="Camera frame on the glasses display">

«ZOOM Камера RU»: photo and video with smooth 1×–4× digital zoom. The display shows a light frame
around what goes into the file, so nothing blocks the view. Photo shapes from 16:9 to 1:1, a
choice of video shapes, resolution and frame rate.

**[Download and guide](app/README.md)**

<br clear="right">

## ✈️ Horizon

<img src="docs/images/horizon.png" width="220" align="right" alt="Artificial horizon on the glasses display">

«Горизонт»: pitch, roll, slip ball, turn rate and G load, drawn like a glass-cockpit attitude
indicator in four styles: round, Boeing, Airbus or Garmin. Works on its own, without the phone. A demo, **not for flying by**.

**[Download and guide](horizon/README.md)**

<br clear="right">

## 🧭 Navigation

<img src="docs/images/navigation-3d.png" width="220" align="right" alt="Navigation map on the glasses display">

«Навигация»: the next turn, distance and a 3D map on the glasses while OsmAnd navigates on the
phone. Destinations by voice, walking, cycling, driving, and public transport. Needs **two** APKs,
one on the glasses and one on the phone, plus [OsmAnd](https://osmand.net/).

This is a **test version**: it changes often.

**[Download and guide](navglasses/README.md)**

<br clear="right">

## 🎸 Guitar Muster

Tuner for 19 tunings and custom ones, chord fingerings for the chosen tuning, strumming with a metronome,
running tabs that wait for the right note, and transcription of a melody into a tab. This is a **test version**.

**[Download and guide](guitar/README.md)**

## Installing

**On the glasses.** In the Hi Rokid phone app: **Home → Tools → Glasses app management → Install new app** → pick the
downloaded APK. A newer version installs over the old one, settings stay.

**On the phone** (only `Navigation-PHONE.apk`): open the file on the Android phone and allow
installing from this source when asked.

## For developers

| Folder | Contents |
|---|---|
| `app` | Camera |
| `horizon` | Horizon |
| `guitar` | Guitar Muster |
| `navglasses`, `navphone`, `navshared` | Navigation: glasses app, phone app, code used by both |
| `downloads` | the published APKs |
| `inputtest` | small test app that shows what the temple, button and ring send |
| `docs` | [navigation internals](docs/NAVIGATION.md), [firmware and input notes](docs/HANDOFF.md) |
| `tools` | scripts for the Baku map data, APK checks and rendering tests |

What changed in each version: [CHANGELOG.md](CHANGELOG.md).

- **Command line:** JDK 17 + Android SDK 35, then `./gradlew test assembleDebug`.
- **Android Studio:** open the project, *Build → Build APK(s)*.
- **GitHub Actions:** every push builds all APKs (artifact `rokid-zoom-ru-apk`).
- The code has **no lambdas or method references**, because some builds are made without Gradle
  (aapt → javac `--release 8` → dx → zipalign → apksigner).
- All APKs are signed with the shared test key `keystore/debug.keystore`, which is public. Its
  signature does not prove who built an APK: download only from the links above.

## License and credits

- Code: MIT, see [LICENSE](LICENSE). The camera is an extended fork of
  [Rokid ZOOM IN CAMERA](https://github.com/ksuzukigh/rokid-zoom-in-camera) © 2026 Keiichi Suzuki.
- Map and public transport data in Navigation: ©
  [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL.
- Public transport timetables in Navigation (any city it covers): [Transitous](https://transitous.org),
  see its [data sources](https://transitous.org/sources/); the bridge asks it once per transit search.
- Not affiliated with Rokid or OsmAnd.
