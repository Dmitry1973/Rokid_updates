# Changelog

## Navigation 0.7.19 + Nav bridge 0.6.22 (2026-12-29)
- Overview («Весь маршрут»): the detail tiles already on the phone along the line are added to the
  main roads (streets and paths first, buildings if room, up to 2,000 features), so the whole way
  has small streets, also when the map servers are busy or fail.
- Map: a stale tile is shown at once and refreshed on a background thread, one at a time, only when
  a server is free; a busy server no longer holds up the map around you.
- Glasses voice: a capture that finished opening after its phrase was cancelled sends nothing (it
  left an empty phrase open on the phone until the next one), and a new capture waits for the old
  one to release the microphone (the new one heard near silence).
- Places: with a city in the phrase («шум актау»), the distance shown is from you, not from the
  city centre.

## Nav bridge 0.6.21 (2026-12-29; glasses stay 0.7.18)
- Map: an Overpass answer with a "remark" (query timed out or out of memory; elements partial or
  none) is no longer stored as a tile. The cell counts as missing and is retried, so it can't stay
  «desert» for 30 days.
- Map: an empty tile is checked again after a day. Tiles stored before 0.6.21 (not in saved areas)
  are checked again once when next used; the old tile stays if the server can't answer.
- Overview: more than 2,500 roads drops whole small classes (residential, then tertiary, then
  secondary) instead of cutting the list in OSM id order, which left newer districts empty.

## Nav bridge 0.6.20 (2026-12-29; glasses stay 0.7.18)
- Voice: a new recognizer starts only 0.7 s after the previous one was destroyed (a start right
  after «моё местоположение» got error 11, server disconnected). The old one is cancelled first.
- Voice: when the recognition service drops (11, busy, client, server), the phrase is recognized
  once more by a fresh recognizer from the recorded audio, before any error reaches the glasses.
- Voice: errors read as plain Russian («Распознавание оборвалось, скажите ещё раз»), no raw codes.
- Voice: the end of a phrase no longer drops audio still queued for the recognizer.

## Navigation 0.7.18 + Nav bridge 0.6.19 (2026-12-29)
- Timetable options: the trip time no longer has the wait taken off it (MOTIS duration starts
  when you leave, so «ждать 37 мин · 62 мин» was really a 94-minute trip).
- Bridge: a route typed while the glasses app is not connected waits for it (up to 10 min)
  with «очки не подключены…» on the screen, instead of OsmAnd's blind search from here.
- Bridge: without network, place searches in and around Baku use a shipped list of 2,337
  named places from OpenStreetMap (airport, stations, hotels, sights, malls, parks, hospitals;
  res/raw/baku_places.bin, made by tools/baku-data/places.py).

## Navigation 0.7.17 + Nav bridge 0.6.18 (2026-12-29)
- Glasses: a voice or typed route no longer stores its mode as the fixed setting. A fixed mode
  stored that way by older builds goes back to «как в OsmAnd» once; a mode chosen in the menu is kept.
  Fixes «НА МАШИНЕ» staying after a car preview while OsmAnd walks.
- Bridge: for an airport query the international airport comes first (small airfields after it),
  and Latin spellings are tried after the Cyrillic forms. Fixes «баку аэропорт» offering
  «Qala Aerodromu» before GYD.

## Navigation 0.7.16 + Nav bridge 0.6.17 (2026-12-28)

- The glasses layout takes a typed or spoken mode only once that route is really built; a
  preview (far start) no longer leaves «НА МАШИНЕ» for his next route in OsmAnd.
- Search: city detection in two-word queries takes cities and towns only, one Nominatim request
  a second; the start's city («от баку аэропорт …») goes on with the destination search, and
  Latin forms are paired with the Latin city name («ibis baku»).
- Overview roads: the bridge resends the roads it already has for the same route instead of
  downloading again; the glasses never let an empty set replace good roads of the same route.
- Transitous: trips leaving more than 90 min from now are dropped while sooner ones exist;
  otherwise shown with «ждать …» and the travel time without the wait.
- Preview track: hidden in OsmAnd (hideGpx) before removal; OsmAnd's importGpx often fails to
  mark its file as API-imported, so removeGpx alone can't delete it.
- Rollback pair: vc 95 / 96.

## Navigation 0.7.15 + Nav bridge 0.6.16 (2026-12-28)

- Search: when both ends of a query look like a town («ibis baku»), the bigger one wins (city or
  town over a village); a search around a chosen start uses a wider first box; Latin spellings
  survive the variant limit and are tried in the wide pass; «е»/«я» → «a» form («генджлик молл»
  → «ganjlik mall»).
- A house in a microdistrict: only places of that microdistrict are offered; no look-alikes; a
  busy server says so instead of offering other districts.
- A pressed mode is bound to its own route's place; closing a preview drops it.
- A route typed while the bridge is still connecting to the glasses is kept and sent once they
  connect. After an update the bridge start is retried once after 4 s if refused.
- Transitous with no fitting trip says so and gives its walking time (not «servers busy»).
- Timetable options show the departure first; long line names are cut.
- Typed dialogs hint «введите … на телефоне». Preview track removal tries the other path form.
- Rollback pair: vc 91 / 92.

## Horizon 1.7 (2026-12-29)

- Fourth display style, Garmin (after the G1000): no frame, horizon line from edge to edge, bank
  arc turning with the sky, fixed pointer with the slip brick, chevron aircraft symbol, compass
  rose below. When the horizon is out of view, a dashed line at the edge shows where it is.
- Boeing and Airbus: pitch numbers are no longer cut in half at the edge of the display.

## Horizon 1.6 (2026-12-29)

- Three display styles: round (as before), Boeing and Airbus. Turn the wheel or swipe outside the
  menu to change the style, or use the «Вид» menu item. The choice is remembered.
- Boeing: rounded square, fixed bank scale to 60° with a moving pointer and slip bar, L-shaped
  wings, compass rose below. Airbus: ball with cut-off sides, bank scale to 45°, sideslip
  trapezoid, heading marks on the horizon line, heading tape below. Both have a 2.5° pitch ladder.
- No speed or altitude tapes: the glasses have no such data. Heading is still relative.

## Nav bridge 0.6.15 (2026-12-28; glasses stay 0.7.14)

- Public transport by timetable from [Transitous](https://transitous.org) (MOTIS `/api/v5/plan`)
  in any city it covers: trips with one ride or one change, departure time in the list, stops
  and the line's real shape. One request per transit search, User-Agent with the app version and
  this repository as contact; the glasses note and the bridge screen credit Transitous and link
  its sources page. Our OSM lines (shipped Baku lines offline, Overpass elsewhere) are the
  fallback when Transitous has no trip or can't be reached.
- Rollback: bridge vc 89 (glasses rollback vc 85 still above 0.7.14).

## Navigation 0.7.14 + Nav bridge 0.6.14 (2026-12-28)

- Map servers that refused (429/503/504, refused, no answer) are not asked at all while they
  rest; all busy = no request. Messages say «серверы данных заняты, попробуйте через пару
  минут» instead of «нужен интернет» in that case.
- A closed or replaced preview stops its tile downloads between requests.
- Place searches run on their own thread; a newer search or a closed dialog stops the running
  one and drops its answer.
- Typed dialogs: the «again» item closes the dialog (new words come from the phone); nothing
  there opens the microphone.
- Cyrillic names are also searched in Latin spelling («ибис» → «ibis», «генджлик молл» →
  «genclik mall»).
- Rollback pair: vc 85 / 86.

## Navigation 0.7.13 + Nav bridge 0.6.13 (2026-12-28)

- A dialog started from text typed on the phone never opens the microphone; answers by swipe,
  ring or press only.
- After a reset, the route is ignored only while OsmAnd still reports it (a plan). Once OsmAnd
  drops it or reports another place, a new start of the same place shows again. No repeated
  stopNavigation after a reset.
- A pressed or spoken mode is bound to its own route; a route started in OsmAnd to another
  place uses OsmAnd's profile again (glasses header).
- Rollback pair: vc 81 / 82.

## Navigation 0.7.12 + Nav bridge 0.6.12 (2026-12-28)

- A route only planned in OsmAnd from another place (its length left is shorter than the
  straight distance from him) gives no turns, no line and no fetch on the glasses. OsmAnd's
  API has no "following" flag; this is the test. A reset or closed preview keeps OsmAnd's plan
  to the same place ignored until its destination changes (OsmAnd's stopNavigation does not
  clear a plan).
- Lines far longer than OsmAnd's route (or a wild detour) are never sent.
- The mode pressed or said for a route wins over OsmAnd's profile (line and glasses layout)
  until he changes the profile in OsmAnd himself.
- Bridge text field: with the glasses connected, the words go through the glasses voice
  dialog (same search, «от … до …», «Транспорт», choice on the glasses, pressed mode used).
  One button per row for a large font. Without glasses, OsmAnd's search as before.
- Microdistrict houses: a hit counts only in the district asked for; otherwise «Дома N в M мкр
  нет на карте».
- «Отправить на очки» is also a direct share target (first row of the share sheet).
- A note and «Маршрута нет» are never drawn together.
- Closing a preview hides its OsmAnd track and keeps its route away.
- Rollback pair: vc 77 / 78.

## Navigation 0.7.11 + Nav bridge 0.6.11 (2026-12-28)

- After a replace no old overview goes out (only the current line's roads are sent) and no late
  "preview shown"; his own cell is no longer resent before each preview or after a reset.
- Preview cells are marked as such; the glasses keep the cell around him apart, so closing a
  preview shows his own map at once.
- A note (e.g. after «Сбросить маршрут») has a black backing instead of overlapping
  «Маршрута нет». Numbers and units are joined by a no-break space («22 км» never wraps).
- The map server that answered is logged.
- Rollback pair: vc 73 / 74.

## Navigation 0.7.10 + Nav bridge 0.6.10 (2026-12-28)

- Preview work belongs to one preview (navshared PreviewJobs): a replaced, reset or closed
  preview's queued cells and roads are dropped and never sent; a closed preview never reopens.
  One request per cell; the stage he looks at goes first, then the next one.
- Stage cells slimmed to what a stage draws (buildings near the middle, capped): 72-94 KB
  instead of 280-430 KB for central Baku.
- Overpass: a busy server (429/503/504/no answer) rests 2 min and the next, independent one
  is asked at once (navshared ServerPicker; overpass-api.de second); no 20 s sleeps.
- Transit outside the shipped data: only the lines stopping within 800 m of the start or the
  destination, not a whole 0.5° cell.
- Closing a preview leaves no overview behind; its caption is gone from the preview and has a
  black backing elsewhere. Spoken texts are logged (NavSay).
- Rollback pair: vc 69 / 70.

## Navigation 0.7.9 + Nav bridge 0.6.9 (2026-12-28)

- Preview fixed on the glasses: the overview was cleared when the preview opened, and two phone
  threads interleaved map transfers into one buffer. Maps now go by id (features tagged, counted,
  re-requested when incomplete or missing), one transfer at a time, logged on both sides.
- Stages from above with street names; every stage's map sent ahead; the line shows at once.
- «Отправить на очки» in Android's share list: OsmAnd's own route (route details → «Поделиться»
  → «Поделиться файлом») with its turns and street names, as a preview, or as the live line
  while OsmAnd guides there (dropped after a reroute).
- A far start shows the bridge's line in OsmAnd as a track (no navigation, position untouched),
  removed on reset. Needs OsmAnd's «Tracks: edit» permission for the bridge; without it the
  track goes through OsmAnd's URL API and stays until removed by hand.
- Any place: car turns named by the router's steps; airport terminals from OSM; transit lines
  and their streets downloaded for any city; overview roads scaled to the trip; a bare city
  name is the city. Glasses menu and voice screens end above y 528, the menu scrolls.
- tools/preview-e2e: real bridge and glasses code over the link format.
- Rollback pair: vc 65 / 66.

## Navigation 0.7.8 + Nav bridge 0.6.8 (2026-12-28)

- Transit lines follow their streets: the way members of the 397 shipped route relations
  (res/raw/transit_shapes) from the Geofabrik extract; stops are placed on the shape in order.
  Metro rides and walks without a street route (no network) are drawn dashed.
- Airports: a start or destination named as an airport goes to the nearest shipped stop named
  like a terminal (GYD: «Terminal 1», 589 m from the geocoded point); cars are routed there too.
- Preview stages: zoomed out until a named street and the paired stop are in view (map radius
  1 km); stops of the trip as dots with names; turns name the street taken (tiles on the phone,
  probes 60 m and 350 m after the turn); the finish is seen from before it; a start at the stop
  itself is one stage. «старт» no longer cut at the screen edge.
- tools/baku-data: the scripts that make the shipped Baku data from the extract.
- Rollback pair: 0.6.11 / 0.5.28 as versionCode 61 / 62.

## Navigation 0.7.7 + Nav bridge 0.6.7 (2026-12-28)

- Preview of a far start is a map, never a bare line: the whole route over main roads (shipped
  for Baku in res/raw/baku_roads, no Overpass), then he steps himself (ring wheel / temple swipe)
  through the start, each real turn or, for transit, boarding, change and exit; each stage shows
  the map around it (offline Baku tiles) with street names and a hint. Until the map is there the
  glasses say so and the phone retries. Header «Просмотр: вы далеко от начала» / «нет GPS».
- «Сбросить маршрут»: glasses menu (second item) and a bridge button whenever a route exists.
  Ends the glasses route, the shared line and GPX, OsmAnd navigation and the remembered
  destination; OsmAnd reporting the old destination is ignored; late answers check routeGen
  (which is now really bumped by every request). A far-start preview drops the old route first.
- Fixed: the shipped Baku lines could not be read (aapt stores a .gz raw resource unpacked under
  another name): now res/raw/transit_baku.bin. tools/check-apk-raw.sh opens every raw resource
  of a finished APK through the resource table. An old cell file is dropped only after the
  shipped lines were read; the screen claims them only after a successful read.
- Search: «дом N микрорайон M» in any order with a city; a house asked for but not found is
  said; name without the type word and city, Latin words first; «и без» after «гостиница» = «ибис»;
  at most 6 Nominatim queries, the wider box only for the best 3, «Ещё ищу» after 8 s; a name in
  a district that has none offers the nearest in the city with its district and distance.
- Transit outside Baku: «Для <город> маршрутов автобусов нет. Можно Google Карты».
- Glasses: «Маршрута нет» no longer touches the mode line.
- Rollback pair: 0.6.11 / 0.5.28 as versionCode 57 / 58.

## Nav bridge 0.6.6 (2026-12-28)

- Offline map of all Baku ships inside the bridge (res/raw/baku_map, 4.1 MB): the twelve raions
  of the city (incl. Qaradağ, Pirallahı, the airport) from the Geofabrik Azerbaijan extract of
  2026-12-27, © OpenStreetMap contributors, ODbL; 4,819 tiles of 1 km (2,711 with ways; empty
  sea/desert tiles far from any way are left out). Built offline with the bridge's own parse and
  tile writer. On first start it is unpacked in the background and listed as the saved area
  «Баку (весь город)» with size, data date and credit; it can be deleted and then stays deleted.
- Transit: the shipped lines are always the base. A cell file from before 0.6.5 (possibly
  partial) is dropped; a complete download from 0.6.5 on adds or replaces lines by relation id.
- Rollback pair stays 0.6.11 / 0.5.28 as versionCode 53 / 54.

## Navigation 0.7.6 + Nav bridge 0.6.5 (2026-12-28)

- The trip run is gone: no virtual position, no OsmAnd setLocation, no «Закончить прогон».
  Real GPS is never overridden and no trip state survives an update.
- «Откуда» stays (default: my location). A named start within 2 km of a fresh GPS fix is
  ordinary navigation; a far start (or no fix) is a preview on the glasses only: whole-route
  overview, length, time and, for transit, the lines and changes, labelled «ПРОСМОТР»; OsmAnd
  gets nothing; a tap closes it (navshared RunRule).
- Baku transit lines ship inside the bridge (res/raw/transit_baku, 399 lines from two Overpass
  answers of 2026-12-28, merged by relation id), so no download is needed. The button is now
  «Обновить линии Баку»; a failed update keeps the old data. The screen shows the data date and
  «© участники OpenStreetMap, ODbL». A missing cell no longer blocks planning with the others.
- Overpass errors are logged per server (HTTP code, no answer, no internet) and shown.
- Offline areas: failed blocks are retried by themselves (pauses 1, 2, 5, 10, 15 min) until the
  area is complete or stopped; the screen shows how many km² are missing.
- Overpass servers: overpass.private.coffee first, overpass-api.de last.
- Glasses: with no route, the hint and speed lines moved above the map's top edge.
- Rollback pair: 0.6.11 / 0.5.28 as versionCode 53 / 54.

## Navigation 0.7.5 + Nav bridge 0.6.4 (2026-12-28)
- Ending a trip run (phone button, failed start, arrival) also stops the OsmAnd route the run
  started, removes its track and clears the glasses route; OsmAnd had re-routed from Aktau to
  Ibis (386 km). A route with another destination (his own in OsmAnd) is left alone; a new route
  replaces the run's without a stop.
- After a run OsmAnd gets the real position back at once (setLocation, 1 s hold), its held
  run position is not followed for 25 s, and the map of the real place is sent right away.
- Bridge screen: «Скачать линии Баку» (central Baku + airport cells) with progress, size and a
  clear error; «Удалить данные транспорта» shows only when there is data.
- Route overview in the 528 px window: labels («я», «цель») never reach the hint line, the hint
  sits on a black strip at the window edge; checked by renders.

## Navigation 0.7.4 (2026-12-28, bridge stays 0.6.3)
- The map window now ends at y 528 (`MapLayout.WINDOW_BOTTOM`, one constant), black below;
  Dmitry does not see the lower strip of the display. Top view, 3D camera and the route
  overview are laid out for that window.
- Own-position mark ~5% of the window height above its lower edge (y ≈ 500, whole mark
  inside), as in ordinary navigation apps; the «Метка «я»» menu item of 0.7.3 is removed.

## Navigation 0.7.3 + Nav bridge 0.6.3 (2026-12-28)
- Own-position mark was not visible on the glasses (it sat at 585 px, 55 px above the 640 px
  edge). It now sits at 70% of the map height (≈ 500 px), at least 110 px above the lower edge,
  which also follows the view's real height; same row in the top view and in 3D at every tilt,
  head pitch and zoom. It is 1.6× larger, brighter than the route line, with a black rim.
  `navshared/MapLayout` holds the rule, with a test; renders checked for top/3D, walk/drive,
  tilts 20–80°, zooms 0–6 and a 560 px tall view.
- A black disc cuts a gap in the route line and streets around the mark.
- Menu «Метка «я»: выше всего … ниже всего (1/5 … 5/5)»: each temple press moves the mark one
  step lower (55/62/70/77/84% of the map height), the menu steps aside for 2.5 s to show it.
- Scale bar and zoom dots moved from the lower edge to the top of the map.
- Trip run: the OSRM line starts on the nearest road (816 m from the GYD point); the run's line
  is now joined to the chosen start with a straight piece (gap 30 m – 3 km).
- Place search: hits more than 1000 km away are dropped unless the query names their city
  («аку международный аэропорт» offered Yakutsk, 7163 km).

## Navigation 0.7.2 + Nav bridge 0.6.2 (2026-12-28)
- Glasses menu «Транспорт: свои маршруты / Google Карты» (default: own). Off = «Транспорт»
  opens Google Maps on the phone exactly as in 0.6.11 / 0.5.28 (the go request carries `ot`
  only when on). Walking, cycling and driving are untouched by transit code.
- Known closures (`navshared/TransitClosures`, one table, each entry with an end date): Baku
  metro 28 May ↔ Nizami closed from 2026-08-15 until about 2027-07-15; a metro line across it is
  cut there, so no trip rides that section. Tested.
- Rollback builds of 0.6.11 / 0.5.28 (versionCode 40 / 41) exist outside the repository, so the
  transit pair can be replaced without uninstalling.

## Navigation 0.7.1 + Nav bridge 0.6.1 (2026-12-28)
- Public transport: trips with one change (≤ 300 m walk between the lines) after direct ones;
  a change trip much faster than every direct line is always offered. One option per first
  line and kind of second line (H1 → metro, H1 → bus). Trip guidance covers the change
  («Выходите. Пересадка: автобус 49», «Пересадка: к «X» · 120 м»).
- Nothing in reach within 900 m: a second try with 1.5 km (a geocoded airport is its middle,
  ~1 km from the terminals).
- Long gaps between stops (> 2 km, express/suburban road) count at 11 m/s.
- Area cells overlap by 0.1° (GYD at 50.05° lies just past the 50.0° edge); a line in two cells
  counts once (OSM relation id).
- Lines stored compact and gzipped (central Baku: 393 lines, 67 KB; the Overpass download is
  ~4.7 MB, best on Wi-Fi). Overpass parsing moved to navshared (TransitOsm) and is tested on a
  saved Baku answer: GYD → Ibis gives H1 → 28 May → bus 49 to «Xətai m/st» (and H1 → metro).

## Navigation 0.7.0 + Nav bridge 0.6.0 (2026-12-28)
Public transport, first version (direct lines; built for Baku):
- «Транспорт» in the voice route now offers up to three direct lines (bus, trolleybus, minibus,
  metro, tram, train) from OSM route relations, fastest first, plus «Google Карты на телефоне».
  Each OSM relation is one direction with its own platforms, so the boarding stop is on the
  correct side of the road. Times are rough estimates (no published timetable for Baku); an OSM
  `interval` is shown as «раз в ~N мин». Options slower than walking are not offered.
- Trip guidance: walk to the stop (foot line) → wait → ride with «ещё N ост.» → «Выходите на
  следующей» spoken one stop before → walk to the destination → «Вы на месте». On the glasses
  only two short lines at the top; the rest stays map with the whole trip line.
- Lines are downloaded once per 0.5° area (Overpass) and kept on the phone only (files/transit);
  the bridge screen shows their size and has «Удалить данные транспорта». Nothing is stored on
  the glasses beyond the current trip.
- Works with «Откуда»: a trip from another start runs along the trip line on the glasses only
  (OsmAnd is stopped during transport trips).
- Glasses wait up to 3 min for the first download of an area's lines.

## Nav bridge 0.5.28 (2026-12-28)
- Trip from another start: every shared line (first, queued after a profile change, renewed)
  now starts at the virtual position; the 2079 km line of the Baku run started at the phone's
  GPS in Aktau instead of GYD.

## Navigation 0.6.11 + Nav bridge 0.5.27 (2026-12-28)
Fixes from the failed Baku run (car, 11:38 local):
- Old destination mix-up: a profile change queued a shared renewal with the previous (Aktau)
  destination; it ran after the new route, built a 2079 km line, failed and wiped the good route.
  Now every new route bumps a generation number, clears the old shared destination and drops
  queued renewals for older routes; a failed renewal keeps a good line for the same destination;
  a line longer than 4× the straight distance (min 5 km) is rejected.
- Turn comparison: OsmAnd's next turn more than 1 km away (365.7 km, its route from Aktau) was
  "nothing to compare" = match. Now the line must not turn before ~700 m then. Test added.
- Trip from another start: OsmAnd refuses setLocation unless the bridge has OsmAnd's «Система»
  permission group (off by default). The result is now checked: if refused, OsmAnd is not asked
  for a route at all; the glasses get a preview on their own (our line, the run along it) and
  none of OsmAnd's turns, distances or voice, with the message how to enable it. A failed start
  ends trip mode at once.
- «OsmAnd не начал маршрут» says «разблокируйте телефон» only when the phone is locked.
- Glasses: the voice dialog wraps every title, place name and message (nothing is cut); a long
  message pages with a temple swipe; a long result stays until a tap. Toasts wrap too.
- Glasses: a place can be chosen by a word of its name («международный») when it fits one only.

## Navigation 0.6.10 + Nav bridge 0.5.26 (2026-12-28)
- One phrase «(город) из X до Y» said in «Откуда?» now confirms the start X like the separate
  step (choices, «Моё местоположение»), then searches Y around it without asking «Куда?».
- With a named city the first Nominatim box is ±0.30° (GYD lies outside ±0.15° of central Baku);
  for airport words only aeroway objects count (no motorway «Aeroport yolu», no fuel station).

## Navigation 0.6.9 + Nav bridge 0.5.25 (2026-12-28)
- Voice route has a separate «Откуда?» step first (Dmitry's request). «Моё местоположение» is
  preselected: a tap, «отсюда», or ~5 s of silence takes the current position at once; spoken
  words are searched and shown for confirmation (with «Моё местоположение» as a choice). Speech
  that was heard but not understood is asked again, never silently taken as "here". Then
  «Куда?» searches around the chosen start; the trip runs from there as in 0.5.23. The one-phrase
  «из X до Y» still works.
- Search fixes from replays on the real services:
  - a city word in the query («аэропорт баку») moves the search to that city, asks
    "<place> <city>" first and keeps Nominatim's order (GYD, not an airfield nearer the centre);
  - around a chosen start or city the world-wide span is never used (it found Russian hotels
    «Ирбис»); loose search runs instead (finds Ibis for «ирбис»); world-wide is the last resort
    for plain searches only, after loose;
  - hotel words are synonyms (отель/гостиница) and only tourism objects count for them, in
    Nominatim and in the loose search (no park «İbis Otel», no street «Ибиша Маммадова»);
  - names in the genitive also get nominative forms with the adjective changed
    (девичьей башни → девичья башня, приморского бульвара → приморский бульвар);
  - Nominatim results that are only a city/district the query did not name are dropped (the
    centre of Aktau for an unknown place); the phone geocoder rejects locality-only results and
    runs only for queries with a house number.

## Nav bridge 0.5.24 (2026-12-28)
- From-to phrases as spoken: «баку из аэропорта до гостиницы ибис» found nothing in 0.5.23 (the
  parser wanted «от» at the very start). Now: «от/из/с X до/к Y», «до Y от X», «из X в/на Y»;
  words before the phrase (or «в городе N» at the end) name the city, which centres both
  searches (Nominatim, settlements only); common place words go back to the nominative
  (аэропорта → аэропорт, гостиницы → гостиница). Test with Dmitry's phrase.
- Loose name search also tries every one-letter-less start of a word, so a misheard «ирбис»
  finds «ibis» (several are listed to choose from).
- Errors say which point is missing: «Не нашёл, откуда: …» or «Откуда нашёл: … Не нашёл, куда: …».

## Nav bridge 0.5.23 (2026-12-28)
- Trip from another start ("look a route through from home"): say «от <место> до <место>» in the
  voice route. The start is the first hit near the phone; the destination is searched around the
  start (distances on the glasses are from the start, note «От: …»). After the destination is
  confirmed, the bridge gives OsmAnd the start as its position (AIDL setLocation, FCT+89, OsmAnd
  ignores its GPS for 20 s per update) and the glasses get the same position, so the route, the
  shared line and the map are built there. 12 s later the position runs along the line at about
  three times real speed (foot 4 m/s, bike 10, car 25 m/s), feeding OsmAnd and the glasses each
  second. The real GPS is ignored meanwhile. A new route without «от», public transport, or the
  phone button «Закончить прогон» ends it; OsmAnd takes its GPS back within 20 s.
- When OsmAnd's own position is more than 2 km from the phone GPS (OsmAnd's simulation), the
  bridge follows OsmAnd's position instead of the GPS.
- OsmAnd's route start point cannot be read through its API (getAppInfo has no start).

## Nav bridge 0.5.22 (2026-12-27)
- Microdistrict search also finds buildings whose number is only in `addr:unit` (no
  `addr:housenumber`), e.g. 38 and 38/1. After an exact match, houses with the same
  number (38/1 for 38 and the other way round) are offered as near ones; if only those exist they
  come before the closest numbers. House numbers compare without spaces, «к»/«-» = «/».
- Overpass limit 300 → 1000 objects per district, logged when reached.
- Start diagnostics: the boot/update/Bluetooth receiver logs each start request and refusal; the
  service logs its foreground type and stops cleanly (with a log line) if Android refuses even
  the location type.

## Nav bridge 0.5.21 (2026-12-27)
- OffRouteRule: the base distance is now the smallest distance to the line since it was made,
  so after reaching the line, leaving it by 40 m is enough (was base at fetch + 40 m, e.g. 88 m
  when the line was made in a yard 48 m from the road). Test: start 48 m off, reach the line,
  follow it, leave it → renewed 30–50 s after leaving.

## Nav bridge 0.5.20 (2026-12-27)
- Fix: standing still 42–50 m from the nearest road (home, yard, mall, car park) renewed the
  shared route every 30 s without end, and OsmAnd spoke each time. A fresh router line starts on
  that road, so "more than 40 m off the line" was always true. New `OffRouteRule` (navshared):
  a renewal needs the distance to the line above its distance when the line was made + 40 m,
  more than 40 m of real movement since then, the condition held for 10 s, and a pause since
  the last renewal that grows 30 s → 60 s → 120 s → 300 s (back to 30 s after following a line
  for 2 min). Same rule for re-fetching the line on OsmAnd's own routes. Tests: 30 min standing
  50 m from the road with GPS noise (no renewal), walking away (one renewal at 30–60 s, then
  none while standing), walking off every new line (renewals spaced out).

## Nav bridge 0.5.19 (2026-12-27)
- 2GIS API search and the key field removed (the user will not register for a key). The
  phone's Android Geocoder (Google data, no key) stays as the fallback for houses OSM lacks.

## Nav bridge 0.5.18 (2026-12-27)
- 2GIS errors are logged by exception class only: a network exception message can contain the
  request URL, which carries the user's key.
- Public transport for a new destination: after Google Maps opens, OsmAnd's navigation is
  stopped (AIDL stopNavigation, FCT+38), the shared line is dropped at once and the glasses'
  turns are cleared, so the glasses no longer follow the previous route. Glasses message:
  «Маршрут в Google Картах на телефоне».

## Nav bridge 0.5.17 (2026-12-27)
- Place search: when OSM lacks the exact house (or finds nothing), the bridge also asks the
  phone's Android Geocoder (Google's data, no key) and, if the user typed his own key in the
  bridge settings, the 2GIS Geocoder API (`catalog.api.2gis.com/3.0/items/geocode`,
  type=building). Only results with the asked house number are kept; each option shows its
  source («Google» / «2ГИС») and distance and still needs confirming on the glasses. When both
  sources give the house within 40 m, one option is shown. The route stays the shared OsmAnd one.
- Bridge screen: optional 2GIS key field, stored only in the phone's preferences.

## Navigation 0.6.8 + Nav bridge 0.5.16 (2026-12-27)
- Turn matching rejected the right line: ~20 m off the line, OsmAnd's first turn (left at 57 m)
  was always taken for the leg onto the line and its second (167 m) compared with the line's
  first turn (61 m); 2 m of GPS noise decided. Now the line's first turn may match OsmAnd's
  first or (when it could be the leg) its second turn. Unit tests from the night's device logs,
  right and wrong lines, with ±6 m position noise; the wrong line from the start (OsmAnd left
  at 124–127 m, line right at ~228 m) is still rejected.
- A shared route no longer ends on a turn mismatch (OsmAnd was given our track; it ended a
  right route at 00:25:15). It ends on a destination change/loss, or when, on the line,
  OsmAnd's distance left differs from ours by > 25 % (≥ 200 m) for 60 s. The end is logged
  with its inputs, and our track is removed from OsmAnd then (the red line stayed).
- Overview «цель» kept inside the screen.

## Navigation 0.6.7 + Nav bridge 0.5.15 (2026-12-27)
- Mode change with a route running: choosing a fixed mode in the glasses menu now sends the
  mode with `ch=1`; the bridge (debounced 2.5 s, one at a time) calls `navigate()` to the same
  destination with the new OsmAnd profile and, for a shared route, hands over a new line with
  that profile 4 s later. Before, the glasses showed «НА МАШИНЕ» over a walking route: the
  mode message dropped the line and the renewal used the old profile. A profile switched in
  OsmAnd with a shared route running also renews the line with that profile. Logged.
- Bicycle: voice («на велосипеде», «на велике»), menu (как в OsmAnd → пешком → на велосипеде →
  на машине), OsmAnd profile `bicycle`, line from OSRM `routed-bike`. Other OsmAnd profiles:
  AIDL `navigate()` accepts only car, bicycle and pedestrian; a motorcycle, truck etc. profile
  active in OsmAnd gets the car line, public transport stays with Google Maps.
- Tiles along the line and overview roads run on their own thread: a voice search waited 48 s
  behind them.
- Arrival time follows the corrected time left.
- Places: an unnamed POI shows its type («полиция · улица, дом»), a named one «name · address».
  When nothing matches, a loose search (Overpass, names within 30 km sharing word starts or
  ≤ 1/3 edits, Latin ⇄ Cyrillic) offers candidates under «Точно не нашёл. Похоже на:».
- Overview: «цель» on a black patch, on the side away from the arriving line.

## Navigation 0.6.6 + Nav bridge 0.5.14 (2026-12-27)
- A shared route would have ended after ~50 s: OsmAnd adds its own leg from the yard to the
  start of the track, with a turn our line does not have (OsmAnd right at 57 m, line's first
  turn at 238 m), so the turn check failed. Turn matching (`RouteShape.turnMatches`) now skips
  OsmAnd's next turn while the user is off the line and that turn comes before or at the line,
  and compares OsmAnd's turn after it (`after_nextturn_*`) instead. The shared route checks
  turns only once the user is on the line (< 25 m). The same rule picks the alternative and
  checks OsmAnd's own routes; the log shows both OsmAnd turns and the distance to the line.
- Time left: an implausible OsmAnd time on any route (speed > 3.5 m/s on foot, 45 m/s by car)
  is replaced by distance / typical speed (1.3 / 11 m/s).
- The destination name is saved and survives a bridge restart.
- Menu: items start at the same x with a separate «›» marker, 40 px apart when there are more
  than 10, hints stay on screen; «Путь: общий с OsmAnd / строит OsmAnd».

## Navigation 0.6.5 + Nav bridge 0.5.13 (2026-12-27)
- Second shared route (new destination while one runs) lost its line 3 s after the hand-over:
  OsmAnd reports the end of the track (> 20 m from the place) as destination, and the
  "destination changed" branch cleared the line before the shared check. The shared route is
  now handled first: destination moves under 300 m are ours, a short gap (15 s) or the
  hand-over (45 s) is waited out, a missing line is renewed for both. It ends when OsmAnd has
  no or another destination after that, or (30 s) no longer turns where our line turns.
  State survives a bridge restart. All of it logged (NavRoute).
- Alternative handed to OsmAnd: the bridge waits (≤ 12 s) for OsmAnd's own route from
  `navigate()` and takes the OSRM alternative matching its first turn and length (his
  preferred way between the houses); without it the shortest.
- Time left on a shared route from OSRM's average speed (OsmAnd counted only the leg to the
  start of the track: «2,2 км · 1 мин»).
- Old track files are removed: `removeGpx` needs relativePath `import/<name>.gpx` (the bare
  folder failed with EISDIR); failures are retried later, the two files left by 0.5.12 too.
- Map along the whole route: 1 km tiles within 300 m of the line are downloaded (≤ 40, once
  per destination, logged), and the overview gets the main roads of the route's box.
- Layout: battery as glasses/phone icons with % at the very top, mode on the left; second
  line «→ place · до цели N · time»; turn arrow, distance and texts about half the size; the
  map starts at y 196 instead of 300/330. Drive speed sits at the right of the turn distance.
- «линия пути недоступна» on a black band; overview «цель» label away from the line.

## Navigation 0.6.4 + Nav bridge 0.5.12 (2026-12-27)
- One shared route for routes started from the glasses (menu «Маршрут голосом: общий с
  OsmAnd», default on): after `navigate()` sets OsmAnd's profile and destination, the bridge
  fetches the OSRM line and hands it to OsmAnd with `navigateGpx` (AIDL FCT+32, track
  followed as is, no snapping). OsmAnd guides along exactly the line the glasses draw.
  Leaving it for 30 s (> 40 m) fetches a new line from here and hands it to both. Old track
  files (tracks/import/rokid_route_*.gpx) are removed with `removeGpx` (FCT+33). Without
  network or if OSRM fails, OsmAnd keeps its own route from `navigate()`.
- Routes OsmAnd computed itself (started on the phone, or offline): length alone accepted a
  wrong line on device (2092 vs 2149 m, opposite first turns round the same block). The line
  is now drawn only when, besides the length, OsmAnd's next left/right turn within 1 km is the
  line's first turn (same side, distance ±30 %, at least ±40 m). The alternative is chosen by
  that turn first, then by length; every alternative's length and first turn are logged.
  Off-route refetches only for a line that matches.
- Overview: the «цель» label sits on the side away from the line.

## Navigation 0.6.3 + Nav bridge 0.5.11 (2026-12-27)
- The route line on the glasses could differ from OsmAnd's route (it led to a big crossing
  while OsmAnd went between the houses). OsmAnd's API has no route geometry, so the line is
  OSRM's: now with OsmAnd's own profile (pedestrian → foot, car profiles → car; before, the
  glasses mode decided), with up to 3 alternatives, taking the one whose length is closest to
  OsmAnd's distance left. The line is shown only while its remaining length agrees with
  OsmAnd's (±15 %, at least ±150 m); otherwise the map says «линия пути недоступна: идите по
  стрелкам» and shows only the destination flag. A disagreeing line is refetched after 60 s.
- Destination flag on the map; the route message carries OsmAnd's destination (`dla`/`dlo`)
  and the agreement flag (`ag`).
- Whole-route overview: north-up top view fitted to me and the destination, with the route
  line when it agrees (else a dashed straight hint), distance left. Shown for 7 s when a route
  to a new destination arrives, and from the menu «Весь маршрут» (10 s); a swipe or tap
  closes it.

## Navigation 0.6.2 + Nav bridge 0.5.10 (2026-12-27; 0.6.1 + 0.5.9 were the first cut)
- Changing the destination by voice while a route runs: the glasses said «Маршрут построен»
  and showed «Телефон не ответил» for the same attempt. The glasses gave up after 30 s while
  the phone may wait up to ~26 s for OsmAnd (plus the place lookup), and a timer of an earlier
  attempt could fail a later one. Now 45 s, per attempt, and a late success replaces the
  timeout text. Go and go result carry a request number (`rq`), so an answer to an earlier
  request is never taken for the current one.
- The bridge drops the old route line as soon as OsmAnd's destination changes (it stayed
  while the new line was fetched, or for 60 s after a failed fetch).
- Guidance shows «→ place» (key `dn`) when OsmAnd's destination is the place chosen on the
  glasses; distance left stays in the header.
- Battery line «очки N% · тел N%» drawn brighter: it was too faint to see on the HUD.
- NavRoute log: go results, destination changes. NavVoice logs go timeouts, late and ignored
  results.
- No timed compass refresh any more (after 5 min it turned the map by 77° at once with the
  head still), and the head alignment no longer expires after 10 min; only the GPS course or
  menu «Выровнять по телефону» change it.
- Place names: a named place with a house number (hotel, shop) shows its OSM name, e.g.
  «Holiday Inn - Seaside», not «Самал микрорайон, 28/1».
- Battery and destination line larger (21 px).
- Temple gestures still hold the heading for 1 s but no longer absorb the yaw change of that
  second: on the device it always went the same way and added up. NavHead logs camera tilt.

## Navigation 0.6 (2026-12-27, bridge stays 0.5.8)
- Map turned by itself while zooming with the temple: the phone compass pulled the heading
  20 % towards the phone direction on every update whenever the head was still. The compass
  now only gives the first alignment (and refreshes one older than 5 min, or on menu
  «Выровнять по телефону»); afterwards the gyro alone turns the map, corrected by the GPS
  course while walking.
- Temple gestures hold the shown heading for 1 s; a yaw change of up to 15° in that second
  (finger nudging the frame) is kept out of the map.
- Head pitch moves the 3D camera (new default «Наклон 3D: по голове»): looking up flattens
  the camera to see farther, looking down shows the ground nearby. Neutral pitch follows the
  head over ~30 s, 4° dead zone, 300 ms smoothing, tilt 20–80° around 45°. No effect in the
  top view. Fixed tilts 30/45/60° remain in the menu.
- Log tag NavHead: yaw, pitch, offset and its source, phone azimuth, heading, once a second
  and on every temple key; alignment events.

## Navigation 0.5.9 + Nav bridge 0.5.8 (2026-12-27)
- Map did not turn while standing (indoors no GPS course, so no head alignment). The bridge
  now sends the phone compass heading while the phone screen is on (phone in the hand points
  roughly where the head looks); the glasses align the head gyro to it until a GPS alignment
  from walking takes over (that one wins for at least a minute). Hint while unaligned:
  «север вверху: пройдитесь или возьмите телефон».
- GPS course aligns the heading only when two fixes in a row agree within 30° (noise while
  standing could turn the map at random).
- Menu: «‹ К карте» at the top closes the menu (Back still does too); «Закрыть навигацию»
  stays last and needs a second OK. Closing never touches the route in OsmAnd.
- A link drop keeps the last guidance on screen (marked stale) instead of clearing it.
- Coming back to the glasses app: map region and route line are kept for the process and
  shown at once; the bridge no longer drops the route line when the glasses resend an
  unchanged mode on reconnect, and sends map and route right away instead of on the next
  5 s tick. A profile change also clears the 60 s route-retry block. Route fetches are
  logged under NavRoute.
- Places whose OSM address has no city show the phone's city (Nominatim reverse, cached).

## Navigation 0.5.8 + Nav bridge 0.5.7 (2026-12-27)
- Spoken prompts: the glasses have no TTS engine (only a beep played). The phone now
  synthesizes each prompt (Google TTS, Russian), sends the PCM over Bluetooth and the glasses
  play it as navigation guidance; prompts are cached on the phone. Beep if the phone does not
  answer within 3 s.
- Missing house: OSM often lacks house numbers in microdistricts. When the
  exact house is missing, the bridge offers the two numerically closest houses of that
  microdistrict and its centre, and the glasses say «Дома N нет на карте. Рядом:».
- Microphone: always channel 0 of the 8-channel capture (device logs: ch0/1 main mic,
  ch6/7 playback reference); speech detection on that channel only.

## Navigation 0.5.7 (2026-12-27)
- A route started with no place confirmed on the glasses. Likely causes, all closed:
  the mic heard our own prompt («Пешком, на машине…» was read as «пешком», «…Верно?» as a
  yes), a stray tap right after a choice appeared, and «Искать в OsmAnd» preselected when
  nothing was found (OsmAnd then routes to its first hit anywhere). Now an answer naming more
  than one mode is ignored, an echo of the prompt is ignored, the mic opens 0.5 s after the
  prompt, a press within 1.2 s of a new choice is ignored, prompts contain no yes-words, and
  «не нашёл» preselects «Сказать заново»; OsmAnd's blind search is offered only when the
  phone has no network. Every step is logged under NavVoice.

## Navigation 0.5.6 + Nav bridge 0.5.6 (2026-12-27)
- Voice place search built a route to Astrakhan for «седьмой микрорайон, дом двадцать» in
  the phone's own city. Now: number words become digits («7 микрорайон дом 20»); the Aktau form
  «N микрорайон, дом H» (or «N-H») first looks for OSM addresses with house number H whose
  address names district N within 25 km (Overpass); then Nominatim inside ~15 km, then
  ~150 km, then anywhere, with several spellings. Each option shows the city and distance.
  A place farther than 50 km needs an explicit «да» on a separate step («Нет» is
  preselected).
- Bridge «Остановить» now stops only until the next boot, update or glasses connect; a new
  checkbox «Запускать мост сам» (on by default) controls auto-start.
- Glasses without a link say «Запустите мост на телефоне» in large text.

## Navigation 0.5.5 + Nav bridge 0.5.5 (2026-12-27)
- Voice: the recognizer heard speech but we answered «Не расслышал». The bridge now asks for
  partial results, also takes segment results (API 33 callbacks), keeps the last non-blank
  text and uses it when the final result is blank or ends in no-match; it no longer calls
  stopListening() after the audio ends. Every callback is logged under NavVoice.
- Glasses VAD: noise floor = quietest 20 ms in the first 300 ms, threshold capped at 900,
  speech judged on the loudest channel, the sent channel is locked when speech starts, RMS of
  all channels logged every 500 ms. The phone decides whether there was speech; the glasses no
  longer cancel with «Не слышу речь».

## Nav bridge 0.5.4 (2026-12-27)
- No more «откройте мост» for voice: when the bridge started by itself, it now flashes an
  invisible one-frame activity (allowed by «Поверх других приложений») when the glasses connect
  or a voice request comes, and re-enters the foreground with the microphone type. Android
  grants a foreground service the microphone only when it was started while the app was
  visible.
- Auto-start on glasses connect: devices named «Glasses…» or «Rokid…» always count, even if
  their Bluetooth class says audio (the glasses also act as a headset).

## Navigation 0.5.4 + Nav bridge 0.5.3 (2026-12-27)
- «Микрофон занят» was wrong: nobody held the microphone, the glasses audio HAL just cannot
  start a mono capture and delivers zeros (AGM graph open failed -19, found over USB logcat).
  The glasses now try capture formats in order (MIC 8 channels mask 0x6000fc as the stock
  assistant uses, 8-channel index mask, VOICE_RECOGNITION 8ch, 4ch, stereo, mono), take the
  first one that gives non-zero samples within ~300 ms, remember it, and send the loudest
  channel as mono to the phone. All zeros now reads «Микрофон не запустился».
- Voice logging under the tag NavVoice in both apps (format, channel, bytes, results).

## Navigation 0.5.3 + Nav bridge 0.5.2 (2026-12-27)
- Voice route always failed with «Ошибка канала звука»: the bridge closed the audio pipe it
  had just opened. Phone recognition rewritten with one session per phrase (stale callbacks
  and timeouts of an earlier phrase are ignored), pipe writes on their own thread so a
  recognizer that does not read can never block the Bluetooth link, Google's recognizer
  preferred when installed, 25 s answer timeout.
- Battery of the glasses and the phone under the header («очки 80% · тел 65%»), brighter at
  15 % and below.

## Navigation 0.5.2 (2026-12-27)
- Voice route test started a Telegram audiobook on the phone and opened other things. Fixes:
  the glasses' own speech recognizer is no longer used (on the Rokid it can be the stock
  assistant, which shows its UI and acts on the words); speech is always recorded by our app
  and recognized on the phone. The media session stays active until the app is really hidden
  (a permission dialog no longer lets a play/pause key through to the phone), and all media
  keys are swallowed on press and release. Prompts play as navigation guidance, the beep on
  the notification stream, so they are not treated as media.
- Hints name temple and ring gestures alike («листать», «нажать»); the whole flow works
  without the ring.

## Navigation 0.5.1 (2026-12-27)
- Battery: when the glasses app leaves the screen without an active route, it drops the
  Bluetooth link after 60 s, so the phone bridge stops GPS and OsmAnd polling (it only keeps a
  cheap Bluetooth listener). During a route the link stays up while the HUD sleeps. Back on
  screen, the link reconnects by itself.

## Navigation 0.5 + Nav bridge 0.5 (2026-12-27)
- Walk / drive follows OsmAnd's active profile by default (read through the AIDL
  `getPreference("application_mode")`); the menu item «Режим» cycles «как в OsmAnd» → пешком
  → на машине. The header shows the mode and «· OsmAnd» when it follows OsmAnd.
- 3D view rebuilt: the camera now looks down at the map from above and behind, tilt 30° / 45°
  / 60° (menu «Наклон 3D», default 45°), with the position mark on the map; the wheel zoom
  moves the camera closer or farther.
- Map heading: menu «Поворот» = по голове (glasses gyro, aligned to the GPS course while
  walking, so the map also turns when standing), по движению (GPS course, held when
  stopping), or север вверху. A north mark shows on the map; while the heading is unknown the
  map says so instead of silently showing north up.

## Navigation 0.4 + Nav bridge 0.4 (2026-12-27)
- Voice route from the glasses: menu → «Маршрут голосом» → say the place → pick it from up to
  three found places → say «пешком», «на машине» or «транспорт». Ring works at every step.
- Speech is recognized on the glasses if they have a recognizer, else the glasses microphone
  audio is streamed to the phone and recognized there (Android 13+). Prompts are spoken if the
  glasses have a Russian TTS voice.
- Places are found with Nominatim near the phone; «Искать в OsmAnd» falls back to OsmAnd's own
  (offline) search. Walk / car routes start in OsmAnd by coordinates; public transport opens
  Google Maps on the phone (OsmAnd's API cannot route by transit).
- Bridge screen: new checks for the microphone permission and «Поверх других приложений».

## Navigation 0.3 + Nav bridge 0.3 (2026-12-27)
- Offline map areas in the bridge: download streets and buildings for an area around the
  current position or a place name (Nominatim), radius 2 / 5 / 10 / 15 km, with a name.
  Progress, stop and resume. The list shows size (km², MB), date and an unfinished mark;
  each area can be deleted after a confirmation. Saved areas never expire.
- Map storage moved from 400 m cells to 1 km tiles shared by areas and on-the-go loading;
  the map near the phone is read from tiles first and goes to the network only for missing
  ones. The old 0.2 cache is cleared.
- Glasses app: version bump only.

## Navigation 0.2.1 (2026-12-27)
- Map zoom on the ring wheel when the menu is closed: forward = closer, back = farther, in
  both views, remembered separately for walk (6 steps, 1–5 px/m) and drive (4 steps,
  1–2.8 px/m). The widest step stays inside the downloaded region (≥ 400 m around the phone).
  A scale bar and zoom dots show for 3 s after a change. Forward view lowers or raises the
  camera with the zoom.
- Drive top view default is now 1 px/m (was 0.7, which could show the empty region edge).

## Navigation 0.2 + Nav bridge 0.2 (2026-12-27)
- Map on the glasses below the HUD text, two views selectable in the menu: top-down
  (course up) and forward perspective (wireframe buildings). Route line in bright green.
  Street names and house numbers, each switchable in the menu. Heading = phone GPS course
  (no magnetometer), so the map turns with travel, not with the head.
- Bridge downloads streets and building outlines (with house numbers and heights) from
  OpenStreetMap via Overpass in 400 m cells, caches them for 30 days and streams the cell
  region (~600 m radius) to the glasses. The route line comes from the FOSSGIS OSRM servers
  (foot / car by glasses mode) to OsmAnd's destination, refetched when off route.
- Glasses menu: Режим / Карта (сверху · вперёд · выкл) / Улицы / Номера домов / Закрыть.
  OK changes the selected item, Back closes the menu.
- Bridge auto-start: after reboot, app update, and when the glasses connect over Bluetooth
  (the last needs the battery restriction lifted; the bridge screen has a button). «Stop»
  turns auto-start off. GPS and OsmAnd polling run only while the glasses are connected.

## Navigation 0.1.3 + Nav bridge 0.1.3 (2026-12-27)
- Hints froze or never appeared: OsmAnd fires its next-turn callback only when the position
  passes a route point. The bridge now also polls OsmAnd `getAppInfo()` every second
  (distance and type of the next two turns, street, remaining distance and time). This needs
  the «Моя позиция» permission group in OsmAnd; the bridge and the glasses say so if it is off.
- Bridge status shows the turn subscription, seconds since the last OsmAnd event and the
  route data access.
- Glasses: «затем ← налево через 300 м» line for the turn after next; arrows redrawn
  (sharp turns no longer overlap, slight/keep turns stay inside their box).
- Bridge: removed the false "no Rokid device" warning (RV101 advertises as Glasses_XXXX).

## Navigation 0.1.2 + Nav bridge 0.1.2 (2026-12-27)
- Bluetooth roles swapped: the phone bridge now listens (secure + insecure RFCOMM) and the
  glasses connect to it, trying every bonded phone. The glasses never accepted the phone's
  connection in 0.1 / 0.1.1; this layout matches Rokid-Maps, which works on the same glasses.
- The bridge no longer needs the glasses picked from a list.
- The glasses HUD shows which phone it tries, the attempt number and the last error.

## Navigation 0.1.1 + Nav bridge 0.1.1 (2026-12-27)
- First device test showed «Нет связи с телефоном» with no way to tell why. The bridge screen
  now shows a checklist (Bluetooth on, "Nearby devices" permission, glasses selected, bridge
  running, glasses link with attempt number and error text, OsmAnd link).
- Bridge tries a secure RFCOMM socket first, then an insecure one; the glasses listen on both.
- Glasses show their Bluetooth name, listener state and connection count while waiting, and
  «Телефон найден, жду данные» once the phone connects.

## Navigation 0.1 + Nav bridge 0.1 (2026-12-14)
- New glasses app «Навигация» (`navglasses`, `kz.rokid.nav`): turn-by-turn HUD with Walk and
  Drive layouts (maneuver arrow, distance, maneuver text, street, remaining distance/time or
  arrival time, last spoken prompt in Walk, GPS speed in Drive). Text in the upper half only.
  Wheel press / tap opens the menu (Пешком / Авто / Закрыть).
- New phone app «Мост навигации» (`navphone`, `kz.rokid.navbridge`): reads guidance from
  OsmAnd through its public AIDL API, adds phone GPS speed, and streams it to the glasses over
  Bluetooth RFCOMM. Destination can be typed on the phone (OsmAnd address search).
- Shared protocol and formatting in `navshared` (8 unit tests). See docs/NAVIGATION.md.

## Horizon 1.5 (2026-12-13)
- New launcher icon drawn as an aviation attitude indicator: round dial with bezel and bank
  scale (10/20/30/60°), blue sky / brown ground card banked 12° with pitch ladder, fixed
  orange aircraft symbol. App behaviour unchanged from 1.4.

## 2.10.2-ru (2026-12-27)
- The «✓ Фото …» message showed the raw size before EXIF rotation (1134×2016 for a landscape
  photo); it now shows the size as viewed (2016×1134).
- 2.10.1 crash fix confirmed on the glasses over USB: five recordings stopped and followed at once
  by OK / zoom keys, no crash, all videos saved.

## 2.10.1-ru (2026-12-27)
- Fixed a crash found over USB on the glasses: pressing OK while a stopped video was still being
  saved (~1 s) sent the still capture to the recording session, which has no photo surface
  (IllegalArgumentException "CaptureRequest contains unconfigured Input/Output Surface").
  Photos now go only to the preview session that includes the photo surface; in that window
  OK shows «Камера готовится, нажмите ещё раз». Zoom changes in the same window are skipped
  (the new preview picks up the zoom). Camera calls now catch any RuntimeException instead of
  only IllegalStateException.

## 2.10.0-ru (2026-11-27)
- Photo format «весь кадр» (full frame) removed: it duplicated 3:4 portrait and showed a frame
  that did not say what gets saved. Every photo format now has its own frame matching the saved
  crop. Formats: 16:9 (default), 9:16, 4:3, 3:4 (= whole camera frame), 3:2, 2:3, 1:1.
  The photo format choice resets to 16:9 once.

## 2.9.0-ru (2026-11-27)
- Lighter frame in frame-only view: corner brackets plus three short ticks per side instead of
  a solid outline, with a small caption «ФОТО 3:4 весь кадр» / «ВИДЕО 16:9» so it is clear which
  frame is shown (idle = photo frame, recording = video frame).
- Zoom bar and its «1×…4×» scale removed (confusing next to the real value); the line under the
  zoom now shows video info («ВИДЕО 16:9 1080p30», «REC … · size» while recording).
- Smooth zoom: a wheel click moves the target by 0.1× (0.05 / 0.2 / 0.5 selectable) and the real
  zoom glides there in 0.01× ticks at 30 fps, so steps are no longer visible in videos.
  Zoom readout shows two decimals.
- Faint mirrored "ghost" copies of the top labels come from the glasses' optics (bright pixels
  reflect inside the waveguide), not from the app. The brightest elements were made smaller and
  dimmer: zoom readout 30 → 22 sp, battery white → dim green, info text dim green.

## 2.8.0-ru (2026-11-27)
- New default view «только рамка» (frame only): the camera picture is hidden on the HUD
  (the camera keeps running for capture); only a bright outline of what goes into the file
  is drawn, in the photo format, or the video format while recording. The outline shrinks
  with zoom, like the real captured area.
- Settings «Вид на экране» (frame only / camera picture) and «Масштаб рамки» (50–300 %, size of
  the 1× frame) to match the outline to what the eye sees through the glasses.

## 2.7.1-ru (2026-11-27)
- Fixed: 16:9 and other non-native video shapes were saved rotated by 90°. The RV101 camera
  already turns the SurfaceTexture picture upright (the turn is in its transform matrix) and
  2.7.0 turned it a second time. The turn is now read from the matrix on the first frame and
  added only if the camera did not do it (`VideoGeometry.residualRotation`, unit-tested for
  every shape and size).

## 2.7.0-ru (2026-11-27)
- New setting «Формат ВИДЕО» (video format): native (as the camera gives it, 9:16 portrait on
  RV101), 16:9, 9:16, 4:3, 3:4, 1:1. Default 16:9 landscape.
- Non-native shapes are recorded through OpenGL: the camera frame is turned, cropped and encoded
  (`VideoGlRenderer`, geometry in `VideoGeometry`). The camera stream is picked so it covers the
  long side chosen in «Разрешение ВИДЕО». If a shape fails, recording retries in native format.
- The viewfinder shows the chosen video frame while recording, and while a video item is
  selected in settings. Menu line «Видео получится: W×H».
- HUD shows `ВИДЕО 16:9 1072p30` instead of a bare resolution; the format is in the file name.

## Horizon 1.3 (2026-11-27)
- Sensor list page, "save sensor list" menu item and the sensor list files removed
  (the list was only needed once: the RV101 has no barometer). The wheel now only moves the menu selection.

## Horizon 1.2 (2026-11-27)
- Menu on OK (wheel press / right ring button / temple tap): "set zero here", "reset zero (factory)",
  attitude source, altitude zero here / standard 1013.25, save sensor list, switch page, close.
  Wheel moves the selection, Back closes the menu.
- Slip/skid indicator (trapezoid under the roll pointer, G1000-style), heading (magnetic with a
  magnetometer, otherwise relative), turn rate (°/s plus a bar with standard-rate 3°/s marks), G load.
- With a barometer: ALT (ft and m, standard 1013.25 or relative), VS (fpm), hPa. The RV101 has no barometer.
- Sensor list saved as a JPEG in DCIM/Camera the same way the camera saves photos (IS_PENDING),
  named RokidHorizon_sensors_*.jpg; a save error is shown on screen.

## Horizon 1.1 (2026-11-27)
- PITCH / ROLL labels (small, above the big numbers), pressure in hPa.
- Sensor list also saved as a PNG in DCIM/Camera (did not reach the phone gallery; replaced in 1.2).

## Horizon 1.0 (2026-11-27) — module `horizon`, `kz.rokid.horizon`
- Artificial horizon demo on the HUD: pitch and roll at the top, pitch ladder every 5°,
  roll scale (0/10/20/30/45/60°), fixed aircraft symbol.
- Sources: Game Rotation Vector → Rotation Vector → accelerometer + gyroscope → accelerometer.
- Pressure in hPa when the glasses have a barometer.
- List of all sensors on a second page; saved once to Download/Horizon_sensors_*.txt.
- OK: zero on the horizon page, next source on the sensor page; wheel/swipe switches pages.

## 2.6.0-ru (2026-11-25)
- Photo formats with orientation: full frame, 16:9 / 9:16, 4:3 / 3:4, 3:2 / 2:3, 1:1. 16:9 is
  always landscape, 9:16 always portrait (EXIF rotation is respected); the viewfinder frame
  matches. The old format choice resets to full frame.
- Smooth zoom: 0.1× per wheel click or swipe (setting «Шаг зума»: 0.1 / 0.2 / 0.5), also while
  recording. 12-cell zoom bar.
- Wheel press should no longer reach the phone's player: while the camera is open the app holds
  an active media session that takes the media keys.
- Crashes: the stack trace is kept and copied on the next start to
  `Download/ZoomCamera_crash_*.txt`; the HUD says «Прошлый запуск: сбой». Out-of-memory while
  saving a photo no longer crashes the app.
- Default viewfinder 90 % and lifted 5 %: the bottom edge moves up, the top stays.
- New icon: a camera with a green lens and a "+" badge.

## 2.5.0-ru (2026-11-25)
- Ring works like a mouse, no duplicates: wheel press = photo / OK in menus / stop recording;
  right ring button = menu and settings, back inside menus; wheel turn = zoom / select.
- Temple tap stays as the no-ring fallback (photo / OK); Back = menu.
- Ring and temple are told apart by device name (`RGR…`); a bare ENTER from the ring waits
  150 ms so it is not confused with a wheel press (PLAY_PAUSE + ENTER).

## 2.4.3-ru (2026-11-25)
- On-screen hints and help use gesture names instead of key names.
- Wheel press opens the menu without taking a photo (the accompanying ENTER is ignored for 500 ms).

## 2.4.2-ru (2026-11-25)
- Menu opens with a ring wheel press (MEDIA_PLAY_PAUSE; the ENTER that comes with it is ignored);
  inside menus a wheel press = OK.
- Opening the menu by holding a finger on the temple was removed (inconvenient, unreliable);
  Back remains the fallback.

## 2.4.1-ru (2026-11-25)
- The viewfinder takes the shape of the chosen format: everything outside the photo (or the video
  while recording) is dimmed.
- Video frame corners are shown only while recording.

## 2.4.0-ru (2026-11-25)
- Top right: «ФОТО 16:9 · 9.1 МП», «ВИДЕО 1080p30» and the last file (MP and size / resolution,
  fps, size, duration).
- While recording: «REC 1080p30 · 45 МБ», the size grows.
- Short resolution labels: 4K, 8K, 1080p, 720p; photos in megapixels (`MediaLabels`).

## 2.3.3-ru (2026-11-25)
- Zoom while recording video: temple swipe or wheel (the camera's digital crop goes into the file).
- Test: every photo format at every zoom step keeps its proportions and centre.

## 2.3.2-ru (2026-11-25)
- Menu also opens by holding a finger on the temple ~1 s (arrives as NOTIFICATION with no key after it).
- «Настройки фото и видео» is the first menu item.
- Top right always shows «ФОТО 16:9 · 4032×2268»: the current format and the next photo size.
- Settings items are named «Формат ФОТО» / «Разрешение ВИДЕО» so photo 16:9 is not confused with video.

## 2.3.1-ru / Input test 1.4 (2026-11-25), from the 1.3 wizard reports
Found the cause of the zoom "dance": one swipe (and one wheel step) sends TWO keys, forward
DPAD_RIGHT + DPAD_DOWN, back DPAD_LEFT + DPAD_UP. The camera treated DOWN as back and UP as
forward, so each swipe cancelled itself. Now RIGHT/DOWN = +1, LEFT/UP = −1, with duplicate
filtering. Temple swipe works again for zoom and menus. MEDIA_PLAY_PAUSE (wheel press) is ignored,
ENTER replaces it. «Свайп зума: обратный» now also applies to the wheel.

Test 1.4: a step advances only after a signal (or after 20 s with none); while the system camera
is open the step waits and gives 3 s after returning.

## 2.3.0-ru / Input test 1.3 (2026-11-25), from the 1.1 test reports
The reports showed: the temple (ROKID,PSOC-TP-R) sends no touch events to apps, only keys
(ENTER, NOTIFICATION sc=204, BACK); the ring (RGR06 Keyboard) sends arrows, ENTER,
NOTIFICATION sc=59, BACK. Temple and ring send the same codes and differ only by device.

Camera:
- Menu on Back (touch hold never arrives); Back inside the menu leaves the app.
- Photo = OK / tap, zoom = wheel (arrows) through `InputArbiter`.

Test 1.3: a step-by-step wizard "do the gesture → signal recorded", table tagged by source
(`/д` temple, `/к` ring), steps advance on time, exit with Back ×3.

Versions 2.2 / test 1.2 were never installed on the glasses (menu and exit relied on touch hold).

## 2.2.0-ru / Input test 1.2 (2026-11-25), second run on the glasses
Camera:
- Double tap removed entirely (the system takes it); menu on a 1 s hold: video, settings, help, exit.
- Zoom: one swipe or one wheel click = exactly one step; duplicates (touch + system arrow) and
  wheel bounce are filtered (`InputArbiter`).
- Zoom steps 1× / 1.5× / 2× / 3× / 4×.
- Setting «Свайп зума: обычный / обратный»; leaving settings by hold.

Input test:
- Back is recorded instead of exiting (shows whether the system sends Back on double tap).
- New check "swipe = touch + key": shows whether the system duplicates a swipe with an arrow key.

## 2.1.0-ru / Input test 1.1 (2026-11-25), after the first run on the glasses
Camera:
- All text (zoom, hint, status, menu) moved to the top of the screen and no longer moves with the picture.
- Large zoom readout «ЗУМ 1.5×» + bar; on change the value flashes in the centre for a second.
- Permanent hint line; the settings menu shows the whole list; new items: photo size, JPEG
  quality, help, close menu; «Фото получится: W×H» line.
- On-glasses help (first start and from the menu).
- Clear message when the system camera took the button or ring.
- New icon (magnifier), not confused with cameras.

Input test:
- Exit by holding a finger on the temple 3 s (with countdown) or Back.
- What arrived is shown large at the top, a checklist below.
- Shows when the system camera intercepted the button.
- Report on exit: image in DCIM/Camera and text in Download.
- New icon (ring).

Build: shared debug key `keystore/debug.keystore`; lambda-free code (builds with Gradle and with plain javac + dx).

## 2.0.0-ru (2026-11-24)
Fork of Rokid ZOOM IN CAMERA 1.2.1:
- Shooting by tap and hold on the temple (works around the system camera taking the button).
- Camera auto-reconnect after interception.
- Software zoom and photo crop: the file always matches the preview.
- Photo formats 4:3, 16:9, 3:2, 1:1.
- Video resolution and frame rate choice.
- Frame overlay on screen.
- 0.5× zoom steps; zoom with the wheel / up-down keys.
- Settings menu on double tap, settings are saved.
- Russian interface.
- Test app «Тест кнопок и кольца».
