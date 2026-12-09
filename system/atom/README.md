# Acorn Atom

[BASIC and gameplay screenshots](../../screenshots/atom/README.md).

Select **Computer → Acorn → Atom**. The original Atom ROM boots to `ACORN ATOM` and `>`.

## Programs

Use **Load...** or **Extras → Load Atom program / cassette...**.

- **ATM:** Native 22-byte header (16-byte name, little-endian load address, execution address and length). The program loads at its original address and starts at its original entry point. `.tap` files with this same header and extensionless Atom archive files can also be opened. Programs with additional files still need their original disk/tape or an appropriate filing-system expansion; there is no invented host-file trap.
- **BAS:** ASCII Atom BASIC listing, typed through the real keyboard matrix, then `RUN`.
- **UEF / CSW / WAV:** Cassette input through the real ROM decoder. Gzip-compressed UEF/CSW is accepted. A newly inserted cassette is paused. Type `LOAD""` or `*CAT`, press Return, then **Space** at `PLAY TAPE`. Enable **Extras → Play cassette**. Rewind before retrying. Loading is at original tape speed.
- **SSD:** Raw, single-sided Atom DOS disk, ten 256-byte sectors per track, up to 80 tracks. Loading a disk inserts it into drive 0. For the original DOS ROM, enter `*DOS` after reset, then `*CAT` (or `*.`), and `LOAD"NAME"` / `RUN`. Drive 1 is available in Extras.

Inserted disk writes remain in memory. Use **Extras → Atom drive N → Save SSD as...** to persist them. **New blank SSD** creates a 40-track disk. The original selected host file is not silently rewritten.

## Example programs (not included)

`ASTEROID.atm`, `BREAKOUT.atm`, `INVADERS.atm` and `FROGGER.atm` were used for local compatibility tests. These games are not distributed with JEMU; their copyright remains with their original authors.

- Breakout: follow the title screen; **Ctrl** starts/serves, **Shift** left, **Alt** (REPT) right.
- Invader Force: wait for the skill prompt, enter `1` + Return, then `N` + Return at the previous-high-score prompt. The game has been tested beyond these prompts.
- Frogger: **T/B/F/H** for up/down/left/right, as displayed by the game.

## Keyboard and options

The Atom keyboard has its original layout. Letters/digits work directly; `"` is Shift+2, `=` is Shift+Minus, `*` is Shift+the physical quote/colon key, `@` is the physical equals key. Use **End** for COPY, **Alt** for REPT, **Tab** for the Atom up-arrow character, **F12** for BREAK/reset. Cursor keys map to the original two cursor keys, with Shift automatically added for left/up. Ctrl and Shift remain independent matrix inputs.

Extras offers **2 / 12 / 28 / 38 KB** RAM configurations, the colour board, the optional 8271 disc pack, cassette transport and captured Centronics printer output. Default: 28 KB (12 KB machine plus 16 KB expansion); the disc pack supplies its additional 3 KB workspace. The 38 KB expanded configuration maps additional lower RAM, with the controller window reserved when enabled. RAM and hardware choices are saved in JEMU settings.

Display: all MC6847 text/semigraphics and eight bitmap modes, 256×192 active pixels inside a 320×240 buffer, displayed at 2× scale. Original approximately 60 Hz field timing; 1 MHz CPU; one-bit speaker with DC blocking. The 6522 provides user/printer I/O and timer interrupts.

## Scope and verification

Verified locally: original ROM boot, integer and floating-point BASIC, graphics drawing, all bitmap decoder modes, text/SG6, real-ROM disk catalogue and file SAVE, UEF waveform decoding of real tape headers, cassette sample clocks, keyboard/8255/VIA behaviour, ROM protection and controller reset. WAV/CSW parsing and timing have automated tests; arbitrary tape recordings and copy-protected releases are not all verified.

Cassette recording, AtoMMC/RAMROM/Econet expansions, analogue video snow/artifact emulation and full-machine savestates are not implemented. Multi-file AtoMMC-only releases therefore need further expansion work. This is a working initial Atom implementation, not a claim of exhaustive compatibility.

## Sources and firmware

Hardware references: [Atomulator](https://github.com/hoglet67/Atomulator), [jsbeeb](https://github.com/mattgodbolt/jsbeeb) and the original Atom documentation. The MC6847 font bitmap is derived from Tom Walker's Atomulator, GPL-2.0-or-later; its license is supplied as `ATOMULATOR-LICENSE.txt`.

Original Acorn ROMs are not included. Install your own compatible firmware under `system/atom/rom/`, outside the application JAR. See [ROM installation and copyright](ROM_SETUP_EN.md) for exact filenames and sizes.
