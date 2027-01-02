# Guitar («Гитара»)

Tuner, chords, strumming, running tabs and transcription by ear on the Rokid Glasses RV101. No phone
needed, except to send tabs. Version 0.1, **not yet tried on the glasses**.

**[Download Guitar.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/Guitar.apk)** · [changes](../CHANGELOG.md) · [all apps](../README.md)

| Screen | What it does |
|---|---|
| Тюнер | 19 tunings (standard down to baritone B, drop D…A, DADGAD, open) and a custom one; A4 432–446 Hz |
| Аккорды | 12 roots × 12 types, several fingerings each, worked out for the chosen tuning; the microphone confirms the chord |
| Бой и смена | chord changes with a strumming / picking pattern and a metronome; counts clean bars |
| Табы | waits for the right note, or plays in time, or along the recording; loop, speed, key, move to another tuning |
| Снять мелодию / соло | records up to 90 s and writes a tab; the recording plays at 40–100 % with the same pitch |
| Загрузить таб | address for the phone's browser (same Wi-Fi): paste a text tab, copy the saved ones |

## Controls

| Input | Action |
|---|---|
| Wheel press, temple tap | action / OK |
| Right ring button | menu of the screen |
| Wheel turn, swipe | change, move |
| Back | back |

## How it listens

Capture as in Navigation (8 channels, channel 0 = main mic). «Звук в очках» takes channel 6, the playback
reference. Pitch: YIN; chords: pitch-class levels against all major and minor chords; transcription:
harmonic sum + YIN, Viterbi path, then fingering with the least hand movement. A single melody comes out
well; a solo over a band is a draft («соло от …» ignores everything lower), correct it with «Править ноты».

Metronome clicks are above 3 kHz, outside the band used for detection.
