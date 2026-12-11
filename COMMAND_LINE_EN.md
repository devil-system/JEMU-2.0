# Command-line startup

Run `java -jar JEMU.jar --help` for the supported options. `Start_JEMU.bat` and
`start_jemu.sh` also forward their arguments. The scripts change to JEMU's folder;
direct Java invocations resolve relative paths against the current directory.
Quote paths containing spaces.

## Examples

```text
java -jar JEMU.jar --system CPC6128 --theme retro-dark --disk "Demo.dsk" --boot DISC
java -jar JEMU.jar --system CPC6128 --disk "CPM.dsk" --boot CPM
java -jar JEMU.jar --system C64 --theme terminal --disk "Programs.d64" --boot DISC
java -jar JEMU.jar --system C64 --disk "Programs.d64" --boot "*"
java -jar JEMU.jar --system 6128PLUS --theme retro-bright --paused
java -jar JEMU.jar --system AMIGA1200 --disk "Disk 1.adf" --disk-b "Disk 2.adf"
java -jar JEMU.jar --system CPC6128 --disk-c "Third.dsk" --disk-d "Fourth.dsk"
```

System IDs are case insensitive. `--list-systems` lists every registered ID,
including configuration variants. `cpc6128plus` is accepted as an alias for
`6128PLUS`. A single unnamed file can be supplied instead of a named media option;
it uses the selected system and does not guess the machine.

## Options

| Option | Meaning |
| --- | --- |
| `--help`, `-h` | Show help without starting the GUI. |
| `--version` | Print the application version. |
| `--list-systems` | Print system IDs and descriptions. |
| `--system ID` | Select a system. |
| `--config FILE` | Read and write a different INI. A new file can be created in an existing directory. |
| `--theme NAME` | `classic`, `retro-dark`, `retro-bright`, or `terminal`. Bypasses the chooser. |
| `--disk FILE`, `--disk-a FILE` | Insert a disk in the first floppy drive. |
| `--disk-b FILE`, `--disk-c FILE`, `--disk-d FILE` | Insert disks in slots 1, 2, or 3. On Amiga these are DF1–DF3; on C64/C128 slot 1 is device 9. |
| `--tape FILE` | Load a cassette image through the machine's tape loader. |
| `--cartridge FILE` | Load a cartridge through the machine's file loader. |
| `--hdd FILE` | Mount HDD0 using a supported native mount API, including Amiga and PC. |
| `--cdrom FILE` | Mount a CD using a supported native mount API. |
| `--state FILE` | Explicitly load a snapshot, after the other media. |
| `--boot NAME` | Queue the system-specific start command described below. |
| `--boot-command TEXT` | Queue a literal command; `\n` separates lines. Mutually exclusive with `--boot`. |
| `--boot-delay SECONDS` | Minimum emulated time before typing, 0–300 seconds; default 5. |
| `--fullscreen` | Enter fullscreen once the main window is ready. |
| `--scale N` | Use an integer scale of the source pixel buffer, 1–4, in windowed mode. This overrides normal display sizing for the session. |
| `--paused` | Start with the emulated CPU stopped. Pending boot commands wait until it resumes. |
| `--no-restore-media` | Skip automatic last-medium restoration. |
| `--save-config` | Persist explicit settings and media preferences instead of applying them only for this session. |

Both `--option value` and `--option=value` are accepted. Use `--` before an
unnamed filename beginning with `-`. Unknown options, missing files and unsupported
mount operations report errors on stderr. Startup errors return exit code 2;
help, version and system listing return 0.

## Boot commands

- **CPC/Plus:** `--boot DISC` types `RUN"DISC"`; `--boot CPM` types `|CPM`.
  The Plus system cartridge's F1 BASIC entry is selected automatically.
- **Commodore:** `--boot DISC` types `LOAD"DISC",8,1`, then waits for a new
  READY prompt before sending `RUN`. `--boot "*"` loads the first matching file
  with `LOAD"*",8,1`, then sends `RUN`. Quote the star to prevent shell wildcard
  expansion. `--boot=*` is an alternative, including for Windows Java launchers.
  C64 disk loading and RUN were tested together.
- **BBC:** `CHAIN"DISC"`.
- **MSX:** `RUN"DISC"`.
- **Spectrum family:** `LOAD"DISC"` is selected; keyboard/token modes and startup
  menus still depend on the machine and ROM.
- **Other keyboard-based guests:** the name is sent as a command. Use
  `--boot-command` for the exact BASIC or operating-system syntax required by that guest.

The shared mechanism is available across keyboard-based systems, but that does
not imply every ROM's startup menu, keyboard token mode, or loader is automatically
handled. CPC, Plus and C64 were tested by loading and executing an original test
program from disk. Other profiles and the generic key-typing fallback need testing
with their respective guest software. Consoles boot their cartridges directly and
reject `--boot`.

Delays are measured using CPU cycles, not host wall time. Pause therefore delays
commands and warp does not make their timing depend on the host's speed. CPC/C64
startup additionally waits for BASIC readiness. A guest that never becomes ready
gets a console diagnostic rather than unconditional command injection. On systems
with slow operating-system booting, increase `--boot-delay`. Literal commands do
not automatically insert waits between separate guest programs.

## Media and saved settings

Explicitly supplied media suppress automatic last-medium restoration. Existing
native device configuration (for example a configured HDD) is otherwise retained.
The original per-system last-medium feature stores one most recently inserted
medium, not a complete multi-drive launch profile; use a script to repeat a full
A/B/C/D setup.

Command-line system, theme and pause selections are session overrides unless
`--save-config` is supplied. Startup disk mounts and any automatically enabled
extra drives also stay temporary by default. Normal unrelated GUI preferences
continue to save. Selecting a theme explicitly through the menu still saves that
user choice. A theme-triggered restart retains the startup arguments except for
the old theme override and `--save-config`.

## Selecting drives in the GUI

Open **File → Disk drives → A:/B:/C:/D: → Insert disk…**. Amiga entries use DF0–DF3,
Commodore entries use device numbers, and Acorn entries use numbered drives. Only
activated floppy drives are shown; PC IDE/CD indicators are excluded. The menu
updates after changing the drive count in Extras. Insertion pauses and resumes the
machine while preserving an already paused state. Each drive also has an **Eject**
action, disabled when empty. Eject removes only that disk and clears its saved
restart entry when applicable; it does not reset the computer. Native eject
routines are used where the controller maintains its own disk state.

Addressed mounting uses native APIs for CPC/Plus, Amiga, C64/C128/VIC-20, Apple IIe, VZ, BBC, MSX2,
PCW/PcW16, Enterprise, Einstein, Atom, Archimedes/Risc PC and PC floppy A. Other
machines retain their first-drive loader; additional slots without an adapter are
disabled with a tooltip rather than silently loading into A. Native image-format
restrictions still apply. The generic **Open emulator file…** action remains
available for snapshots, cartridges, tapes and other system-specific files.
