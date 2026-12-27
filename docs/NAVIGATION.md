# Navigation on the glasses

Two apps work together:

| Module | App | ID | Runs on |
|---|---|---|---|
| `navglasses` | «Навигация» 0.1 | `kz.rokid.nav` | Rokid RV101 glasses |
| `navphone` | «Мост навигации» 0.1 | `kz.rokid.navbridge` | Android phone |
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
- **Heading** (`HeadingFusion`): head yaw from the glasses game rotation vector plus an offset
  learned from the GPS course while moving ≥ 3 km/h with a steady head; dropped after 10 min
  (gyro drift). Falls back to the last GPS course, then north up with a hint.

## Voice route (0.4)

Glasses menu → «Маршрут голосом». The glasses ask «Куда?», the phone looks the place up, the
glasses list up to three places (nearest first) plus «Искать в OsmAnd», then ask «Пешком, на
машине или на транспорте?». Every step also works with the ring (wheel = choose, press = yes,
Back = stop); after two misheard answers the dialog stops listening and waits for the ring.

- **Speech.** The glasses microphone is always used. If the glasses have an Android
  `SpeechRecognizer`, it runs there. Otherwise the glasses record 16 kHz mono PCM (simple
  energy VAD, max 10 s), stream it as base64 chunks (`as` / `ad` / `ae`), and the phone feeds
  it to its own recognizer through `RecognizerIntent.EXTRA_AUDIO_SOURCE` (Android 13+), answering
  with `asr`. The phone needs the microphone permission and a foreground service of type
  microphone, which Android only grants when the service (re)starts while the bridge screen
  is visible, so the bridge re-enters the foreground on every visit to its screen.
  An all-zero recording is reported as «Микрофон занят» (stock Hi Rokid assistant).
- **Prompts** go through the glasses `TextToSpeech` if a Russian voice exists; otherwise a beep.
  Listening starts after the prompt ends.
- **Places.** `find` → Nominatim, first inside ±0.2° of the phone, then anywhere → `pl`.
- **Start.** `go` with la/lo/nm (or q for OsmAnd's own search) and p. Walk and car call
  OsmAnd `navigate` (AIDL code FIRST_CALL_TRANSACTION + 31) after bringing OsmAnd to the front;
  OsmAnd handles it only while its map screen exists, and a background app may open OsmAnd only
  with «Поверх других приложений». The bridge then watches `getAppInfo` for the new destination
  (up to ~24 s) and answers `gr`. OsmAnd's API accepts only car, bicycle and pedestrian, so
  «транспорт» opens Google Maps transit directions on the phone instead.

## Auto-start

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
