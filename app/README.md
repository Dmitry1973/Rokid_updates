# Camera («ZOOM Камера RU»)

Photo and video with smooth digital zoom for the Rokid Glasses RV101. Extended fork of
[Rokid ZOOM IN CAMERA](https://github.com/ksuzukigh/rokid-zoom-in-camera); it installs **next to**
the original app.

**[Download ZoomCamera.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/ZoomCamera.apk)** · version 2.11.0 · [changes](../CHANGELOG.md) · [all apps](../README.md)

<img src="../docs/images/camera.png" width="240" alt="Frame-only view">

*Frame-only view, drawn from the app's code. The real screen also shows zoom, battery and file info.*

## Installing

In the Hi Rokid phone app: **Home → Tools → Glasses app management → Install new app** → pick the
downloaded APK. A newer version installs over the old one, settings stay.

## Language

Russian by default. To switch to English: right ring button → «Язык / Language» → press the wheel.
The choice is remembered. The names below are given in Russian and English.

## Features (current version)

- **Ring works like a mouse, no duplicate actions:** press the wheel = photo / OK in menus /
  stop recording; turn the wheel = zoom / move in menus; right ring button = menu and settings
  (back inside menus). Without the ring: temple tap = photo / OK, swipe = zoom, Back = menu.
- **Smooth zoom** 1×–4×: each click moves 0.1× and the zoom glides there in 0.01× ticks,
  also while recording video.
- **Photo formats with orientation:** 16:9, 9:16, 4:3, 3:4 (whole frame), 3:2, 2:3, 1:1.
  The full sensor frame is captured and zoom + crop are applied in software (`PhotoProcessor`),
  so the file always matches the viewfinder. EXIF rotation is taken into account.
- **Video formats:** native (the camera gives 9:16 portrait on RV101), 16:9, 9:16, 4:3, 3:4, 1:1.
  Non-native shapes are rendered through OpenGL (`VideoGlRenderer`): the camera frame is turned
  upright, cropped and encoded. If a shape fails to start, recording falls back to native.
- **Frame-only view (default):** no camera picture on the HUD, only the outline of what gets
  captured; it shrinks with zoom. «Масштаб рамки» (Frame scale) matches it to what the eye sees.
- **Viewfinder shows the real frame (picture view):** everything outside the photo (or video while recording)
  is dimmed. File info at the top: `PHOTO 16:9 · 9.1 MP`, `VIDEO 16:9 1072p30`, last file.
- **Media-key guard:** while the camera is open, an active media session swallows the ring's
  PLAY_PAUSE so it does not start a player on the paired phone.
- **Crash report:** after a crash the next start shows a notice and copies the stack trace to
  `Download/ZoomCamera_crash_*.txt`.
- Camera auto-reconnect when the system camera takes it; settings are remembered.

Do not press the glasses' camera button or the ring's **left** button: the system camera takes them.

## Settings (right ring button → «Настройки фото и видео» / Photo and video settings)

| Item | Values |
|---|---|
| Формат ФОТО (PHOTO format) | 16:9 (default), 9:16, 4:3, 3:4 (whole frame), 3:2, 2:3, 1:1 |
| Размер ФОТО (PHOTO size) | max, or long side up to 3000 / 2000 / 1280 px |
| Качество JPEG (JPEG quality) | 100, 95 (default), 90, 85, 80, 70 % |
| Формат ВИДЕО (VIDEO format) | native, 16:9 (default), 9:16, 4:3, 3:4, 1:1 |
| Разрешение ВИДЕО (VIDEO resolution) | all recorder sizes of the camera (caps the long side) |
| Кадров/с ВИДЕО (VIDEO fps) | what the camera supports (24 / 30 / 60) |
| Съёмка тапом (Tap shutter) | temple tap takes photos on / off |
| Размер / Высота картинки (Picture size / height) | viewfinder size 100–50 % and vertical shift |
| Свайп зума (Zoom swipe) | normal / reversed |
| Шаг зума (Zoom step) | 0.1 / 0.2 / 0.5 per click |

The menu shows the resulting photo and video size, e.g. `Video will be: 1920×1072 (16:9)`.
