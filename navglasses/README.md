# Navigation («Навигация» + «Мост навигации»)

Shows OsmAnd's navigation from the phone on the Rokid Glasses RV101: next turn, distance, arrival
time and a map in 3D or from above. **Test version**, it changes often.

| Install on | File | App name |
|---|---|---|
| glasses | **[Navigation-GLASSES.apk](https://github.com/Dmitry1973/Rokid_updates/releases/download/navigation/Navigation-GLASSES.apk)** | «Навигация» |
| Android phone | **[Navigation-PHONE.apk](https://github.com/Dmitry1973/Rokid_updates/releases/download/navigation/Navigation-PHONE.apk)** | «Мост навигации» |

Always update both together. [Version and changes](https://github.com/Dmitry1973/Rokid_updates/releases/tag/navigation) · [all apps](../README.md)

<img src="../docs/images/navigation-3d.png" width="240" alt="3D map"> <img src="../docs/images/navigation-top.png" width="240" alt="Map from above">

## Setting it up

1. Install [OsmAnd](https://osmand.net/) on the phone and download the map of your area in it.
2. Install `Navigation-PHONE.apk` on the phone: open the file, allow installing from this source.
3. Install `Navigation-GLASSES.apk` on the glasses with the Hi Rokid app: **Home → Tools → Glasses
   app management → Install new app**.
4. Open «Мост навигации» on the phone, allow what it asks for, pick the glasses and start it. Its
   screen lists what is still missing.
5. In OsmAnd: **Menu → Plugins → «Мост навигации»** → turn it on and allow the groups
   «Navigation» and «My location».
6. Open «Навигация» on the glasses. Start a route in OsmAnd, or say a destination from the glasses
   menu («Маршрут голосом»).

## Good to know

- The route comes from OsmAnd or, for a route started by voice, from the OSRM web service. Voice,
  search and maps outside the shipped area need the phone's internet connection.
- An offline map and public transport lines of Baku ship inside the phone app. Other places are
  downloaded on the way, or in advance in «Мост навигации».
- Public transport has no timetables; the times are estimates.
- Privacy: place names, positions along the route and speech leave the phone only to the services
  that answer them: public OpenStreetMap servers (search, map, routing) and the phone's own speech
  recognizer and geocoder (usually Google).
- Look at the road, not at the map.

Controls: wheel press or temple tap opens the menu, wheel turn zooms the map or moves in the menu,
Back closes the menu.

How it works inside: [docs/NAVIGATION.md](../docs/NAVIGATION.md).

Map and transport data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL.
