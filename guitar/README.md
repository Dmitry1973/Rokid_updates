# Guitar Muster

Tuner, chords, strumming, running tabs and transcription by ear on the Rokid Glasses RV101. No phone
needed, except to send tabs. Version 0.3, a **test version**: the screens were checked on the glasses in 0.2,
listening with the microphone has not been tried on them yet.

Russian by default; English: Settings → «Язык / Language».

**[Download GuitarMuster.apk](https://github.com/Dmitry1973/Rokid_updates/raw/main/downloads/GuitarMuster.apk)** · [changes](CHANGELOG.md) · [all apps](../README.md)

| Screen | What it does |
|---|---|
| Tuner | 19 tunings (standard down to baritone B, drop D…A, DADGAD, open) and a custom one; A4 432–446 Hz |
| Chords | 12 roots × 12 types, several fingerings each, worked out for the chosen tuning; the microphone confirms the chord |
| Strumming and changes | chord changes with a strumming / picking pattern and a metronome; counts clean bars |
| Tabs | waits for the right note, or plays in time, or along the recording; loop, speed, key, move to another tuning |
| Transcribe melody / solo | records up to 90 s and writes a tab; the recording plays at 40–100 % with the same pitch |
| Load a tab | address for the phone's browser (same Wi-Fi): paste a text tab, copy the saved ones |

## Controls

With the ring:

| Input | Action |
|---|---|
| Wheel press | action / OK |
| Right ring button | menu of the screen |
| Wheel turn | change, move |
| Back | back |

With the temple alone the bottom row of the screen holds the controls, the menu among them: **swipe** to
choose one, **tap** to run it. Controls such as the tempo or the string then take the swipes until the next
tap. Every menu has an item to leave the screen. The row gives way to the ring hints as soon as the ring is used.

## How it listens

Capture as in Navigation (8 channels, channel 0 = main mic). “Glasses audio” takes channel 6, the playback
reference. Pitch: YIN; chords: pitch-class levels against all major and minor chords; transcription:
harmonic sum + YIN, Viterbi path, then fingering with the least hand movement. A single melody comes out
well; a solo over a band is a draft (“solo from …” ignores everything lower), correct it with “Edit notes”.

Metronome clicks are above 3 kHz, outside the band used for detection.
