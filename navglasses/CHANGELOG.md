# Navigation changelog

Glasses app «Навигация» (kz.rokid.nav) and phone bridge «Мост навигации» (kz.rokid.navbridge).
Newest first. Entries up to glasses 0.7.18 / bridge 0.6.19 are in the root [CHANGELOG.md](../CHANGELOG.md).

## Navigation 0.7.24 (2027-01-02; bridge stays 0.6.25)
- Heading: the GPS course counts as walking only with steps felt by the glasses (RMS of the linear
  acceleration ≥ 0.6 m/s² over ~2 s), a course within 30° of where the run started, and a distance
  of 20 m or twice the position accuracy. Faster than 15 km/h with accuracy 15 m or better counts
  as a car or a bike without steps (40 m or 3× accuracy). Indoors a still phone faked 3-6 km/h
  with a steady course while the glasses lay on the table and turned the map by 37°. Applies to
  the first alignment and the continuous correction. NavHead logs "motion" and the run distance.
- Menu «Режим» shows the step being chosen while browsing, not the mode still applied.

## Navigation 0.7.23 + Nav bridge 0.6.25 (2027-01-02)
- Heading: no automatic compass re-align any more. Picking the phone up from the table and holding
  it 6 s turned the map by 129° while the glasses lay still. After the first alignment only
  «Выровнять по телефону» or the GPS course in proven walking changes it.
- Menu «Режим»: browsing through the steps no longer rebuilds the route at each step; the choice
  is applied 2.5 s after the last press, and «как в OsmAnd» goes back to OsmAnd's own mode.
- Short hints (e.g. after «Выровнять по телефону») now sit at the top of the map window instead of
  over the arrow and the distance.
- Place list: the bottom hint shrinks to fit instead of being cut at the right edge.
- The own-position label («я» / «me») follows a language switch at once.
- Bridge: the OsmAnd check mark no longer depends on the language of the status text (false ❌ in
  English); statuses made before a switch are redone in the new language; the phone screen
  redraws itself when the language is switched on the glasses; title, built-in Baku map name and
  OSM credits in English; notification «Glasses:».

## Navigation 0.7.22 + Nav bridge 0.6.24 (2027-01-02)
- English: new glasses menu item «Язык / Language». Russian stays the default; the choice is saved
  and sent to the phone with every message, so one switch on the glasses changes both apps: glasses
  screens and menu, the bridge texts shown on the glasses, the phone screen and notification,
  spoken prompts (phone TTS in en-US) and speech recognition (en-US).
- English voice commands: «by car to the Ibis hotel», «take me to the airport on foot», «from the
  airport to the Ibis hotel in Baku», «from here», «my location», yes / no / first / second / third,
  and mode answers (on foot, by bike, by car, by bus, transit). Russian phrases keep working in both
  languages. Place search asks Nominatim for names in the chosen language.
- Place search without a city or a nearby start tries ±0.15°, ±1.5° and ±6° around you before the
  whole world, so the Ibis in Baku is found from Aktau instead of one in Yerevan.
- A travel mode said in the phrase wins over the button pressed on the phone.
- «телефон ищет адрес…» no longer stays under the list of found places.

## Navigation 0.7.21 + Nav bridge 0.6.23 (2027-01-02)
- Heading: the GPS course aligns the head (first time and the continuous correction) only after
  proven walking: 5 s (10 s against the current heading) of updates at 3 km/h or more, position
  accuracy 25 m or better, course steady within 30°. Standing at a table, a stale course with noisy
  speed had turned the map by about 180°.
- Bridge: a course is sent only within 5 s of being measured; a course from movement needs more
  than twice the position accuracy; the accuracy goes to the glasses; new NavGps log line.
- Heading: the phone compass aligns only after holding within ±12° for 3 s with the head still; a
  wrong first alignment re-aligns when a settled reading is 45°+ away for 6 s with the head unmoved.
- Voice: a Latin word next to another Latin word is not a city («holiday inn» found Holiday,
  Florida); a city farther than 500 km is tried only if nothing is found near you. «до» is stripped
  at «Куда?» too; «пешком до» cut off by the recognizer asks «Куда?».

## Navigation 0.7.20 (2027-01-02; bridge stays 0.6.22)
- Voice: a whole command can carry the travel mode at its start or end: «на машине до гостиницы
  ибис», «из аэропорта до ибиса на автобусе», «пешком до моря», «поеду на такси в аэропорт». The
  mode question is skipped; a mode pressed on the phone still wins. Only whole phrases at the edges
  count, so «автовокзал» or «станция метро 28 мая» stay place names.
- Voice: «до X» at «Откуда?» means from here to X (with a mode also «в X», «к X»); the mode alone
  («на машине») means from here and asks «Куда?».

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
