# Navigation changelog

Glasses app «Навигация» (kz.rokid.nav) and phone bridge «Мост навигации» (kz.rokid.navbridge).
Newest first. Entries up to glasses 0.7.18 / bridge 0.6.19 are in the root [CHANGELOG.md](../CHANGELOG.md).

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
