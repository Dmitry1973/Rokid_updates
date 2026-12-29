# Horizon («Горизонт»)

An artificial horizon on the Rokid Glasses RV101, from the glasses' own motion sensors. No phone
needed. It is a demo: **do not use it to fly**.

**[Download Horizon.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/Horizon.apk)** · version 1.8 · [changes](../CHANGELOG.md) · [all apps](../README.md)

<img src="../docs/images/horizon.png" width="240" alt="Horizon screen">

*Drawn from the app's code with sample values.*

## Installing

In the Hi Rokid phone app: **Home → Tools → Glasses app management → Install new app** → pick the
downloaded APK. A newer version installs over the old one, settings stay.

## What is on the screen

- **PITCH / ROLL** in degrees, and the horizon with a pitch ladder and roll scale.
- **HDG rel.** («HDG отн.»): heading relative to where the app started. The RV101 has no magnetometer, so it is
  not a compass heading and drifts slowly.
- **TURN**: turn rate, with standard-rate (3°/s) marks under the dial. **G**: load factor.
- **Slip ball** in a tube, or a G1000-style brick (menu).

## Display styles

<img src="../docs/images/horizon-styles.png" width="800" alt="Round, Boeing, Airbus and Garmin styles">

Round, Boeing, Airbus and Garmin. In the airliner styles the bank scale is fixed and the pointer moves
with the sky; the mark under the pointer shows slip. The Boeing style adds a compass rose, the
Airbus style a heading tape, both with the same relative heading. The Garmin style has no frame:
the horizon runs from edge to edge, the bank arc turns and the pointer stays; a dashed line means
the horizon itself is out of view. There are no speed or altitude
tapes, because the glasses do not have that data.

## Controls

| Input | Action |
|---|---|
| Wheel press, right ring button or temple tap | open the menu / OK |
| Wheel turn or temple swipe | change the display style; in the menu: move |
| Back | close the menu |

Menu: «Ноль здесь» (Zero here) makes the current head position level, «Сброс нуля» (Reset zero) returns to factory zero,
«Источник» (Source) picks the sensor source, «Вид» (Style) changes the display style, «Скольжение» (Slip) switches ball / brick
(round style only), «Язык / Language» switches Russian / English (Russian by default).
