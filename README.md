# Doppler locator (UK proof of concept)

**Made public as doppler curves are not audible in many real world videos so usage is limited. I take no responsibility for usage or modification to this code base**

Works out where and when a video was recorded from its sound: aircraft passing by, and mains hum.

```powershell
.\build.ps1 find video.mp4 --date 2026-06-14
```

It prints a verdict and writes a report with a UK map, a close-up, the heard and predicted pitch, and a ranked table.
Give `--from` and `--to` (UTC) instead of `--date` when the time is roughly known: a shorter window is faster and surer.

## How it decides

1. **Scan** (`tone`, `hum`): traces propeller tones, counts Doppler passes, spots likely cuts, and tests for mains hum.
2. **Hum** (`hum`): if audible, slides the hum's frequency along the NESO grid record to time the recording.
   Hum gives a time only; the whole of Great Britain shares one grid.
3. **Search** (`locate`): lays points beside every low, non-jet flight at the distance the pitch curve implies,
   predicts the pitch there from the real flight path and ground height, and keeps places that explain all tones at once.
   Two or more passes need no hum.
4. **Verdict** (`locate.Verdict`): *strong* needs a good fit and a clear lead over every other place. Otherwise it says so.

## Code

`Main` runs a command from `cli`. The rest of `src/main/java/doppler` is one package per subject:

| Package | What it does |
|---|---|
| `geo` | Positions, map projections and ground heights |
| `flight` | Reads flight data and gives an aircraft's position and velocity at any moment |
| `acoustics` | The Doppler shift, and sound blocked by hills |
| `audio` | Decodes recordings and measures their spectrum |
| `tone` | Traces propeller tones, and finds passes and cuts |
| `hum` | Measures mains hum and matches it to the grid record |
| `locate` | The `find` command's work, from recording to ranked places. Start at `RecordingLocator` |
| `search` | The `search` and `locate` commands, which match one tone to given flights |
| `report` | The HTML report. The page itself is in `src/main/resources/doppler/report` |
| `simulation` | Made-up recordings, for tests and for the `simulate` command |

Every limit and setting is a named constant at the top of the class that uses it.
`.\build.ps1 test` runs the tests.

## Data (`doppler-data/uk`, beside this folder)

| What | File | Source |
|---|---|---|
| Flights, one file per day | `uk-YYYY-MM-DD.flights` | adsb.lol daily archive, then `.\build.ps1 import` |
| Mains frequency, one file per month | `neso\fnew-YYYY-M.csv` | NESO system frequency data |
| Ground heights | `terrain.bin.gz` | fetched on first run |

ffmpeg decodes the video; without it, Windows' own codecs are used through `decode.ps1`.

## Limits

- An aircraft that did not broadcast its position cannot be found.
- One short pass usually fits many places. A known time or a second aircraft settles it.
- The lead and fit limits come from simulated clips and few real ones; they are not calibrated probabilities.
