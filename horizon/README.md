# Horizon («Горизонт»)

An artificial horizon on the Rokid Glasses RV101, from the glasses' own motion sensors. No phone
needed. It is a demo: **do not use it to fly**.

**[Download Horizon.apk](https://github.com/Dmitry1973/Rokid_updates/releases/download/horizon/Horizon.apk)** · [version and changes](https://github.com/Dmitry1973/Rokid_updates/releases/tag/horizon) · [all apps](../README.md)

<img src="../docs/images/horizon.png" width="240" alt="Horizon screen">

*Drawn from the app's code with sample values.*

## Installing

In the Hi Rokid phone app: **Home → Tools → Glasses app management → Install new app** → pick the
downloaded APK. A newer version installs over the old one, settings stay.

## What is on the screen

- **PITCH / ROLL** in degrees, and the horizon with a pitch ladder and roll scale.
- **HDG отн.**: heading relative to where the app started. The RV101 has no magnetometer, so it is
  not a compass heading and drifts slowly.
- **TURN**: turn rate, with standard-rate (3°/s) marks under the dial. **G**: load factor.
- **Slip ball** in a tube, or a G1000-style brick (menu).

## Controls

| Input | Action |
|---|---|
| Wheel press, right ring button or temple tap | open the menu / OK |
| Wheel turn | move in the menu |
| Back | close the menu |

Menu: «Ноль здесь» makes the current head position level, «Сброс нуля» returns to factory zero,
«Источник» picks the sensor source, «Скольжение» switches ball / brick.
