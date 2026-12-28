# Navigation on the glasses

Two apps work together:

| Module | App | ID | Runs on |
|---|---|---|---|
| `navglasses` | «Навигация» 0.7.12 | `kz.rokid.nav` | Rokid RV101 glasses |
| `navphone` | «Мост навигации» 0.6.12 | `kz.rokid.navbridge` | Android phone |
| `navshared` | protocol, maneuver texts, formatting | (source set of both) | — |

The glasses have no GPS and no magnetometer, so routing and position come from the phone.

## Data path

```
OsmAnd (phone) --AIDL--> Nav bridge (phone, foreground service) <--Bluetooth RFCOMM-- Navigation (glasses, connects)
                              ^ phone GPS speed
```

- **OsmAnd AIDL.** The bridge binds `net.osmand.aidl.OsmandAidlServiceV2` (OsmAnd+ first, then
  free OsmAnd) and calls `registerForNavigationUpdates` and `registerForVoiceRouterMessages`.
  There are no generated stubs: every OsmAnd parameter class serialises as one Bundle, so the
  calls are written by hand with `Parcel` in `OsmAndLink`. Transaction numbers are method
  positions in `IOsmAndAidlInterface.aidl` (navigateSearch 42, registerForNavigationUpdates 65,
  registerForVoiceRouterMessages 71; same in OsmAnd 5.0–5.5 and master).
- **Access.** OsmAnd only answers apps the user allowed: OsmAnd → Menu → Plugins → «Мост
  навигации» → enable, with the «Navigation» permission group. Until then the bridge shows
  "нет доступа" and retries every 5 s.
- **Fields.** `ADirectionInfo` gives distance to the next turn, turn type, roundabout exit.
  Newer OsmAnd builds also send street name, remaining distance and time; older ones do not,
  so remaining time falls back to the `route_new_calc` / `route_recalc` voice command.
  The phrase OsmAnd speaks (`played`) is shown as a small line in Walk mode.
- **Destination search.** `navigateSearch` needs OsmAnd's map screen open and a non-zero search
  location, so the bridge brings OsmAnd to the front first and passes the phone's last fix.
- **Bluetooth.** The phone bridge listens on RFCOMM UUID `6b1f3a52-9d0e-4c41-8f7e-2a5c0d7e9b11`
  (secure and insecure listeners). The glasses connect to it: every bonded device of major
  class PHONE (or every bonded device if none is marked as a phone), insecure socket first,
  retry every 4 s. The opposite direction (glasses as server) never connected on RV101.
- **Protocol.** One UTF-8 line per message, `key=value` fields separated by TAB, first field
  `t=nav|hello|go`. Keys are in `NavKeys`. The phone sends `nav` on every OsmAnd update and every
  2 s. Arrival time is computed on the phone because the glasses clock runs on Beijing time.

## Map (0.2, tiles and areas 0.3)

- **Data (0.3).** The bridge keeps OSM data in 1 km tiles (`MapFetcher`, files
  `files/tiles/t_<a>_<b>.txt`). Missing tiles come from Overpass (`overpass-api.de`, fallback
  `overpass.kumi.systems`; `way[highway]` + `way[building]`, `out tags geom`), one query per
  2x2 tile block, with retries and a 20 s backoff on 429/504. Shapes are simplified
  (Douglas-Peucker, 1.5 m streets / 0.8 m buildings) and stored in integer meters relative to
  the tile centre, with the OSM way id so ways crossing tiles are not duplicated. The region
  sent to the glasses is still a 400 m cell ± 600 m, assembled from tiles. Tiles fetched on
  the go expire after 30 days; tiles in a saved area never expire. The 0.2 cell cache
  (`files/map`) is deleted on first start.
- **Offline areas (0.3).** `AreaStore` (prefs `areas`, JSON) keeps named areas: centre,
  radius 2/5/10/15 km, tile count, complete flag. `AreaDownloader` geocodes a place name with
  Nominatim (or uses the phone position), then fetches the missing tiles with a 1.5 s pause
  between queries (Overpass etiquette). A stopped download stays in the list as «не докачан»
  and can be resumed. Deleting an area removes only tiles no other area uses. The route line
  (OSRM) still needs the network; OsmAnd itself routes offline from its own maps.
- **Wire.** `mb` (id, origin la/lo) → one `mf` per feature (`k` = s street / p path / b
  building, `l` label, `h` height, `p` = "x,y x,y …") → `me`. `rt` carries the route line with
  its own origin. `nav` adds the phone position (`la`/`lo`, micro-degrees) and `crs` course.
- **Route line.** `routing.openstreetmap.de/routed-foot|routed-car` (OSRM) from the phone to
  OsmAnd's `destinationLocation` (from `getAppInfo`). OsmAnd gives no route geometry, so the
  line can differ from OsmAnd's route at forks.
- **Rendering** (`MapRenderer`): top view 1.8 px/m walking, 0.7 px/m driving, me at the
  bottom; forward view = pinhole camera 18 m (walk) / 40 m (drive) above the ground,
  near plane 4 m, buildings extruded to OSM height or 9 m.

## Mode, 3D view and heading (0.5)

- **Mode.** The bridge reads OsmAnd's active profile every ~4 s (`getPreference`, AIDL code
  FIRST_CALL_TRANSACTION + 94, pref `application_mode`) and sends it as `om` in `nav`. With
  «Режим: как в OsmAnd» the glasses use the drive layout for car / truck / motorcycle / bus
  profiles, walk for the rest, and keep the last one for the «default» (browse map) profile.
- **3D view.** Camera pitched down by the tilt (30/45/60°), looking at a ground point ahead of
  the user from distance R = FOCAL / (0.9 · zoom px/m); the user mark sits 55 px above the
  bottom. Clipping is done on camera depth.
- **Heading** (`HeadingFusion`): head yaw from the glasses game rotation vector (the glasses
  have no magnetometer) plus an offset that ties it to north. The offset comes from:
  - the GPS course while moving ≥ 3 km/h with a steady head, when two fixes in a row agree
    within 30°; this wins for at least a minute;
  - otherwise the phone compass (rotation vector, key `az` in `nav`), sent only while the
    phone screen is on. It gives the first alignment only (again only by menu
    «Выровнять по телефону»): pulling it continuously dragged the map to the phone direction.
  Temple gestures freeze the heading for 1 s.
- **Head pitch** (`PitchCamera`, 0.6): with «Наклон 3D: по голове» looking up flattens the 3D
  camera (farther ahead), looking down steepens it. Neutral follows the head over ~30 s, 4°
  dead zone; tilt 20–80° around 45°. No effect in the top view.
  The offset is kept until GPS course or the menu changes it. Without one: last GPS course, then north up
  with the hint «север вверху: пройдитесь или возьмите телефон».
- **Shared route** (0.6.4). For a route started from the glasses the bridge hands its OSRM
  line to OsmAnd as a GPX track (`navigateGpx`), so phone and glasses follow one path; off the
  line for 30 s → a new line for both. Offline, OsmAnd routes itself (below). Menu switch
  «Маршрут голосом: общий с OsmAnd / строит OsmAnd».
- **Route line.** OsmAnd's API exposes no route geometry. The bridge fetches an OSRM line with
  OsmAnd's profile (alternatives, the one closest to OsmAnd's distance left) and marks it as
  agreeing only while its remaining length is within ±15 % (≥ ±150 m) of OsmAnd's. Since 0.6.4 OsmAnd's next turn must also be the line's first
  turn (side and distance). A line that disagrees is not drawn; the destination flag always is. «Весь маршрут» (menu, and 7 s
  after a new destination) shows the whole route north up with start and destination.
- **Menu.** «‹ К карте» first (Back also closes the menu); «Закрыть навигацию» last, needs a
  second OK, and never stops the route in OsmAnd. Map region and route line are kept for the
  process, so returning to the app shows them at once.

## Voice route (0.4, reworked in 0.5.x)

Glasses menu → «Маршрут голосом». The glasses ask «Куда?», the phone looks the place up, the
glasses list up to three places (nearest first, with city and distance), then ask «Пешком, на
машине или на транспорте?». Every step also works with the temple or ring (swipe = choose,
tap = yes, Back = stop); after two misheard answers the dialog stops listening and waits for a
tap. A route never starts without a place shown on the glasses and chosen by voice or tap.

- **Capture (glasses).** The RV101 audio HAL cannot start a mono capture (AGM graph open
  failed -19, zeros delivered). `VoiceInput` tries formats in order and keeps the first that
  gives non-zero samples within ~300 ms: MIC with channel mask 0x6000fc (8 channels, as the
  stock assistant), index mask 0xff, VOICE_RECOGNITION, 4 ch, stereo, mono. Channel 0 is the
  main mic (ch0/1 loudest, ch2–5 other mics, ch6/7 playback reference); only ch0 is sent and
  used for speech detection. VAD: noise floor = quietest 20 ms frame in the first 300 ms,
  threshold max(150, min(3 × noise, 900)), end after 1 s of silence, max 10 s. The glasses'
  own `SpeechRecognizer` is not used (it may be the stock assistant, which acts on the words).
- **Recognition (phone).** Audio goes over Bluetooth as base64 chunks (`as` / `ad` / `ae`) into
  a pipe on its own writer thread, and into the phone recognizer via
  `RecognizerIntent.EXTRA_AUDIO_SOURCE` (Android 13+), with partial results on. The Google
  recognizer (`com.google.android.tts`) delivers the final text in a *partial* callback and an
  empty `onResults`, so the last non-blank partial or segment text is used. One session per
  phrase; stale callbacks and timeouts are ignored; answer `asr`.
- **Microphone permission.** Android grants a foreground service the microphone only when it
  entered the foreground while the app was visible. When the bridge started by itself, it
  flashes the invisible `MicTrampoline` activity (allowed by «Поверх других приложений») on
  glasses connect or voice request, then re-enters the foreground as location|microphone.
- **Prompts.** The glasses have no TTS engine. They send `say`; the phone synthesizes the text
  (`SpeechOut`, cached), returns PCM16 in `sa`, and the glasses play it as navigation guidance.
  The mic opens 0.5 s after the prompt; an answer that echoes the prompt or names more than
  one mode is ignored; a tap within 1.2 s of a new choice is ignored.
- **Places** (`PlaceFinder`). Number words become digits (`AddressWords`). Aktau-style
  «N микрорайон, дом H» first looks for OSM addresses of district N within 25 km (Overpass); if
  house H is missing, the two numerically closest houses and the district centre are offered
  with «Дома H нет на карте». Then Nominatim within ~15 km, ~150 km, then anywhere, with a few
  spellings. Places beyond 50 km need an explicit «да». OsmAnd's own blind search is offered
  only when the phone has no network.
- **Start.** `go` with la/lo/nm and p. Walk and car call OsmAnd `navigate` (AIDL code
  FIRST_CALL_TRANSACTION + 31) after bringing OsmAnd to the front; the bridge watches
  `getAppInfo` for the new destination (up to ~24 s) and answers `gr`. OsmAnd's API accepts
  only car, bicycle and pedestrian, so «транспорт» opens Google Maps transit on the phone.
- **Logs.** Both apps log the voice path under the tag `NavVoice`.

### Houses missing in OSM (bridge 0.5.17)
OSM lacks many Aktau house numbers. If the exact house is not found there, the bridge asks
the Android Geocoder on the phone (Google data, no key). Its house comes first, labelled
«Google» with its distance; the user confirms it as usual. The 2GIS API (0.5.17–0.5.18) was
removed in 0.5.19: it needs a registered key, which the user does not want.

### Trip from another start (bridge 0.5.23)
«от X до Y» in the voice route: X = start (searched near the phone), Y searched around X. The
bridge sets OsmAnd's position to X (AIDL setLocation, FCT+89, `SetLocationParams` = Parcelable
`location` (ALocation bundle) + `timeToNotUseOtherGPS`), the route and the shared line are built
from X, then the position runs along the line (~3× real speed) for OsmAnd and the glasses. Ends
on a new plain route, transit, or the phone button. OsmAnd's own simulation is followed when its
position is > 2 km from the GPS. OsmAnd's route start cannot be read via AIDL.

### Public transport (Navigation 0.7.0 + bridge 0.6.0)
- Source: OSM route relations (`type=route`, route = bus/trolleybus/tram/subway/light_rail/
  minibus/share_taxi/train) in 0.5° cells around start and destination, one Overpass request
  per cell plus 0.1° margin (read timeout 150 s; Baku ~4.7 MB), parsed by `navshared/TransitOsm`,
  stored as gzipped tab-separated text in `files/transit/transit_<lat>_<lon>.txt.gz` (67 KB)
  (ref, mode, to, interval, ordered stop coordinates and names; platforms preferred over stop
  positions). Baku in OSM (12-2026): ~419 bus and 14 subway relations.
- No timetables: Baku publishes none and Google Maps dropped Baku bus data in 2022. The AYNA
  map API has stops and shapes but no licence, so it is not used.
- Planner (`navshared/TransitPlanner`): direct trips, then one change (≤ 300 m between
  stops, +2 min), walk ≤ 900 m (retry 1.5 km if nothing) to and from the line,
  estimated speeds bus 5 / minibus 6 / metro 10 m/s, wait half the OSM interval or 7 (bus) /
  3 (metro) min; only options faster than walking; one per line.
- Trip (`navshared/TransitTrip`): WALK1 → WAIT (within 35 m of the stop) → RIDE (moved 80 m along
  the stop line) → WALK2 (exit stop reached) → DONE (30 m from the destination; ends after 1 min).
- Messages: `to` (phone → glasses: labels `ol0..`, count, note, request), `tg` (glasses → phone:
  index `ix`, -1 = Google Maps), `nav` keys `t1`/`t2` for the two lines.

## Auto-start

The checkbox «Запускать мост сам» (default on) enables auto-start; «Остановить» stops the
bridge only until the next boot, update or glasses connect. Glasses named «Glasses…» or
«Rokid…» trigger it even when their Bluetooth class is audio.

`BootReceiver` starts the service on `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED` and
`ACL_CONNECTED` (non-audio, non-phone devices), if the user started the bridge once and did
not press Stop. Android allows a background foreground-service start after boot; for the
Bluetooth case the app must be exempt from battery optimisation.

## Glasses controls

| Input | Action |
|---|---|
| Wheel press / temple tap | open menu; in the menu change the selected setting |
| Wheel turn | move in menu; outside the menu zoom the map (forward = closer) |
| Back | close menu |

Menu: Режим / Карта (сверху · вперёд · выкл) / Улицы / Номера домов / Закрыть навигацию. Double tap is never used (system exit on Rokid).

`navglasses` targets SDK 30 on purpose: legacy `BLUETOOTH` permissions need no runtime dialog
on the HUD.

## Next steps

- Voice destination from the glasses (`t=go` is already handled by the bridge; Android blocks
  starting OsmAnd from the background, so the phone may need to be unlocked).
- Favourite places list on the glasses.
- Google Maps notification parsing as a second source.
