# Cassette controls

Open **File > Cassette controls...** (also available in **Extras**).
The same window is used by every currently implemented cassette-image reader.
CPC CDT/TZX insertion opens this window automatically as before.

## Controls

- **Insert...** selects an image using the active machine's supported formats.
- **Play / Pause** engage or pause playback without rewinding. On devices with a
  software-controlled motor, Play arms the transport; the guest still controls
  when the motor actually runs. Sharp cassette insertion is already armed.
- **Rewind** returns to the beginning.
- **Eject** removes the native cassette and clears its remembered startup medium.
  An unrelated remembered disk is retained.
- The status and progress displays update live. Percentage may refer to pulses,
  bytes, segments or blocks depending on the native image reader.
- **Block / Go** appears for readers that support block positioning (CPC and
  Spectrum). Selecting a block in the list does not seek until Go is pressed.

Closing the window leaves the cassette and emulation running. It closes
when its machine is disposed or replaced, and its update timer stops as well.
The window follows JEMU's auxiliary-window theme. Opening it does not change
the emulator window's position. Actions preserve whether the emulator was paused.

## Implemented readers

| Machine family | Image formats | Transport |
|---|---|---|
| CPC 464 / 664 / 6128 and CRTC variants | CDT, TZX | Play/Pause, rewind, eject, block selection; motor remains software-controlled |
| C64, C128D, VIC-20 | TAP | Datasette Play/Pause, rewind, eject; motor remains software-controlled |
| Sharp MZ-700 / MZ-800 | MZF, MZT, WAV | Play/Pause, rewind, eject; native PC3 motor control |
| BBC Model B | UEF, CSW, compressed UEF/CSW | Play/Pause, rewind, eject; motor remains software-controlled |
| Acorn Electron | UEF, CSW | Play/Pause, rewind, eject; motor remains software-controlled |
| Acorn Atom | UEF, CSW, compressed UEF/CSW, WAV | Play/Pause, rewind, eject |
| Enterprise | WAV | Play/Pause, rewind, eject; motor remains software-controlled |
| Camputers Lynx | TAP, WAV | Play/Pause, rewind, eject |
| Memotech MTX | MTX | Play/Pause, rewind, eject; motor remains ROM-controlled |
| Jupiter Ace | TAP | Play/Pause, rewind, eject |
| Mattel Aquarius | CAQ, TAQ | Automatic poll-driven reader, rewind, eject |
| Oric | TAP | ROM byte loader, rewind, eject |
| ZX Spectrum 48K / 128K families | TAP | ROM instant loader, rewind, eject, block selection |
| CoCo / Dragon | CAS | Existing direct-to-RAM loader |
| TRS-80 | CAS | Existing direct-to-RAM loader |

Unsupported buttons are disabled with an explanation. This dialog does not add
new tape decoders to models that currently have none. Models that load cassette
images directly into RAM have an Insert action and an explicit direct-loader
status, rather than a simulated playback counter or nonfunctional transport.
Existing model-specific quick-load, instant-loader settings and recording tools
remain available separately. No system ROMs or test media are bundled by this UI.
