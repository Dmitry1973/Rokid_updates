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

## Glasses controls

| Input | Action |
|---|---|
| Wheel press / temple tap | open menu, OK in menu |
| Wheel turn | move in menu |
| Back | close menu |

Menu: Пешком / Авто / Закрыть. Double tap is never used (system exit on Rokid).

`navglasses` targets SDK 30 on purpose: legacy `BLUETOOTH` permissions need no runtime dialog
on the HUD.

## Next steps

- Voice destination from the glasses (`t=go` is already handled by the bridge; Android blocks
  starting OsmAnd from the background, so the phone may need to be unlocked).
- Favourite places list on the glasses.
- Google Maps notification parsing as a second source.
