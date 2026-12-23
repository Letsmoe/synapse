<p align="center">
  <img src="app/shared/src/commonMain/composeResources/drawable/logo.png" alt="Synapse: Rhythm Protocol" width="640">
</p>

<p align="center">
  <b>Any song. Any device. A level built for it in seconds.</b>
</p>

<p align="center">
  <img src="docs/gameplay.png" alt="Synapse gameplay: the scanline crossing a note for a Perfect" width="800">
</p>

---

Every rhythm game has the same problem: you can only play what someone else
charted. Your favourite track isn't on the list, and it won't be unless you do
it yourself.

**Synapse throws the list away.** Pick a song you love, and a few seconds later
you're playing it. Every beat, every drop, every chorus becomes something you
hit with your fingers. No more waiting for a community charter.

A rhythm game inspired by Cytus II. Start on **Easy** and let a song teach you
its rhythm. When you know it by heart, take it to **Chaos**.

## Why you'll keep playing

| | |
| --- | --- |
| **Your library is the song list** | Whatever you listen to, you can play. Every track becomes a level. |
| **Levels that feel like the song** | The heavy hits land where you feel them, quiet parts breathe, and the drop hits like a drop. |
| **A chorus you can learn** | When the chorus comes back, it plays the way you remember it. |
| **Charted like a human would** | Synapse learned from levels made by real players, so it puts notes where your hands expect them. |

## Project layout

| Path | Purpose |
| --- | --- |
| `app/` | Compose Multiplatform game: `shared/` (engine, UI, audio) and `androidApp/` (Oboe audio, JNI bridge). |
| `generator/` | Native C++ chart generator, its C API and CTest suite. |
| `training/` | Chart model: data preparation, training, evaluation, ONNX export. |
| `viewer/` | Svelte web viewer: import a song, chart it on this PC and inspect the result. |
| `scraper/` | osu! beatmap scraper feeding the model. |
| `art/` | Blender scripts that render the menu scenes. |
| `patterns.json` | Charting vocabulary. Reference for pattern design, not read at runtime. |
| `playground/` | Native audio-analysis experiments (aubio). Reference only. |
| `audios/` | Local test audio. Untracked; nothing here ships. |

## Getting started

Everything runs through [go-task](https://taskfile.dev). Run `go-task` with no
arguments to list every task.

### Android app

Requires the Android SDK and **JDK 21**. Newer JDKs fail with
`Unsupported class file major version`, because Gradle 8.14 does not support
them.

```sh
go-task model:export        # export the trained chart model to ONNX
go-task model:app           # copy it into the app's assets
go-task app:android:run     # build, install and launch on a connected device
```

### Chart model

```sh
go-task scrape:osu -- --sets 500   # download beatmap sets into data/osu
go-task model:prepare              # cache audio features, index the charts
go-task model:train                # each run lands in data/model/runs/<timestamp>
go-task model:generate -- song.mp3 --difficulty expert
go-task model:export               # ONNX for the phone
```

### Chart viewer

```sh
go-task viewer    # http://127.0.0.1:8770
```

Import a song in the browser and the latest trained model charts it at every
difficulty. The viewer plays the chart next to the model's own placement and
shows timing, model confidence, rhythm per bar and pattern shapes. Imported
songs are kept in `data/viewer/`.

### Tests

```sh
go-task test
```

Runs every suite: the scraper's and viewer's checks, the C++ generator's CTest suite, the
Kotlin app's unit tests and the chart model's Python tests.

## Chart format

Times are in ticks. `time_base` ticks make one beat:

```
seconds = 60 * tick / (bpm * time_base)
```

`x` is normalised across the playfield, `0` to `1`. `scan_line_direction` is
`-1` for a top-to-bottom sweep and `1` for bottom-to-top. A note's vertical
position is not stored: the scanline position *is* the time axis.

```json
{
  "bpm": 174.0,
  "time_base": 480,
  "start_offset_time": 0,
  "length": 212.5,
  "page_list": [
    { "start_tick": 0,    "end_tick": 1920, "scan_line_direction": -1 },
    { "start_tick": 1920, "end_tick": 3840, "scan_line_direction": 1 }
  ],
  "note_list": [
    { "type": 0, "id": 0, "tick": 480, "x": 0.42, "duration": 0 },
    { "type": 2, "id": 1, "tick": 960, "x": 0.42, "duration": 240 },
    {
      "type": 3,
      "id": 2,
      "nodes": [
        { "tick": 2400, "x": 0.42, "duration": 0 },
        { "tick": 2520, "x": 0.69, "duration": 0 }
      ]
    }
  ]
}
```

Note types: `0` tap, `1` flick, `2` hold, `3` chain (nested nodes).

This is *not* the Cytoid chart format. Cytoid numbers its types differently,
flattens chains into head/child notes linked by `next_id`, and carries a
`tempo_list` instead of a single `bpm`. Charts are not interchangeable.

## On the roadmap

- **Rhythmic context in charting.** The same sound should keep the same shape
  across a section, and a pattern should resolve rather than stop.
- **Sibling connectors.** Two notes on the same tick, joined by a line.
- **Scanline-tied approach.** Note approach timed to scanline distance instead
  of a fixed window, so it reads right when page speed varies.
- **Normalised scoring.** A 1,000,000-point scale with a Great tier between
  Perfect and Good.

## References

- [Cytoid charting patterns](https://sites.google.com/site/cytoidcommunity/charting/extra-information-on-charting/patterns)
- [Cytus combo and scoring](https://cytus.fandom.com/wiki/Combo)
- [Phira](https://github.com/TeamFlos/phira), an open-source scanline rhythm game
