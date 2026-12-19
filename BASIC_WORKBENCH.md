# BASIC Workbench (first version)

With contributions from Logiker.

Choosing **Retro-Dark** or **Terminal** at emulator startup enables a shared dark
theme for tool windows and dialogs, including editor syntax and PETSCII glyphs.
Classic mode retains its normal appearance. **Retro Bright** uses a light
beige emulator shell and the normal light tool appearance.

Open **Extras → BASIC Workbench…** after selecting a supported computer.
The workbench docks to the right of JEMU by default and follows its position
and height, with a one-pixel visible gap on Windows. While the workbench is
open, changing machines can resize JEMU but keeps its top-left position fixed.
Opening the workbench never moves or resizes the main window. Disable
**Dock right** to position the workbench freely. If space is insufficient on
the right, move JEMU manually or undock the workbench.
Currently supported: CPC 464, CPC 6128, 464 Plus, 6128 Plus and C64/SX-64.
On a Plus system cartridge, enter BASIC first (F1 on the guest keypad).
VIC-20, PET, C16/Plus/4 and their different BASIC dialects are not enabled yet.

## Editing and execution

- **Open / Save:** UTF-8 BASIC source. Line numbers are required. Duplicate line
  numbers and malformed tokenized records are rejected.
- **Send** (Ctrl+Enter): tokenize and transfer directly to emulated RAM, updating
  the model's BASIC pointers. The listing is not typed through the keyboard.
- **Get** (Ctrl+L): read and detokenize the program currently in RAM.
- **RUN** (F5): send the editor program, then queue RUN through the existing
  machine input mechanism. Only this short command uses the BASIC input path.
- **Stop:** guest Esc / RUN-STOP. CPC BASIC may require a second press.
- **Inspect:** refresh scalar variables, including integers, reals and strings.
- **Export binary:** C64 PRG (including load address), or raw tokenized CPC BASIC
  without an AMSDOS header. Open also accepts these formats and CPC BASIC files
  with an AMSDOS header.
- **Program history:** up to 100 transferred/read program versions in this window.
  Restore replaces the BASIC program; it does not restore variables, execution
  position or the entire machine. History is kept in memory, not on disk.
- Ctrl+Z / Ctrl+Y undo and redo editor changes.

**Transfer programs at the BASIC Ready prompt.** Stop a running program first.
Sending clears the old variable area. Boot initialization and memory bounds are
checked, but this version does not automatically detect every possible BASIC
execution state. It is not intended for injecting programs into games or machine
code. Memory operations pause the CPU and resume its previous run state.

## C64 PETSCII

In strings, DATA and REM use readable escapes, for example:

```basic
10 PRINT "{CLR}{HOME}{RED}HELLO {RVS ON}C64{RVS OFF}"
20 PRINT "{DOWN}{GREEN}{#A1}{#A2}{#A3}"
```

`{#XX}` and `{$XX}` specify hexadecimal bytes; `{147}` specifies a decimal byte.
Names include CLR/CLEAR, HOME, UP, DOWN, LEFT, RIGHT, RETURN, DELETE, INSERT,
RVS ON/OFF, LOWER, UPPER, colors, SHIFT SPACE, PI and function keys.
PETSCII zero is rejected because it terminates a BASIC line.
Write a literal opening brace as `{#7B}`.

**PETSCII…** opens a 256-byte character picker, rendered from your own C64
character ROM, with upper/graphics and lower/upper character sets. A click
inserts a source escape at the editor cursor. Control characters are shown in the
ROM's quote-mode representation. Normal lowercase ASCII source is converted to
uppercase PETSCII, as in JAMSI. Explicit byte escapes preserve other letter and
graphic codes exactly. The editor also accepts £, ↑, ←, π, JAMSI's $E000 PETSCII
private-use characters and Style64 $EE00 screen-code characters.

## Optional local remote control

Enable **Local TCP :65021** in the workbench. It listens only on
`127.0.0.1:65021`, and closes with the workbench. It is disabled at startup.
Read-only is the default; check **Allow remote changes** for writes, RUN, Stop
or reset. No remote filesystem access is exposed.

Transport: UTF-8, one JSON object per line, one JSON response per line.
This is a JEMU protocol, **not** the VICE binary-monitor protocol or ZEsarUX ZRCP.
Existing vwb/zwb programs need a JEMU transport adapter.

| Request | Result |
|---|---|
| `{"cmd":"status"}` | Model, emulation running state, support and write permission |
| `{"cmd":"put","text":"10 PRINT 42\n20 END\n"}` | Direct program transfer; returns byte count |
| `{"cmd":"get"}` | BASIC listing in `text` |
| `{"cmd":"run"}` | Queue RUN |
| `{"cmd":"stop"}` | Send BASIC break |
| `{"cmd":"vars"}` | Scalar variables in `text` |
| `{"cmd":"peek","addr":2049,"len":16}` | RAM bytes in `data` |
| `{"cmd":"poke","addr":2049,"data":[1,2,3]}` | Write RAM bytes |
| `{"cmd":"reset"}` | Reset the selected machine |

Responses have `"ok":true`, or `"ok":false` and an `error` message.
Memory requests are limited to 4096 bytes; addresses and values are validated.
Requests are limited to 262144 characters. One client is served at a time.
`status.running` means the emulator CPU is running, not that BASIC is executing
a program.

Example Python client (standard library only):

```python
import json, socket
with socket.create_connection(("127.0.0.1", 65021)) as connection:
    stream = connection.makefile("rw", encoding="utf-8", newline="\n")
    for request in [
        {"cmd": "status"},
        {"cmd": "put", "text": '10 PRINT "HELLO"\n20 END\n'},
        {"cmd": "run"},
    ]:
        stream.write(json.dumps(request) + "\n")
        stream.flush()
        print(json.loads(stream.readline()))
```

## Current limits

This first version has no automatic BASIC error breakpoints, array inspector,
automatic editor synchronization, persistent history, or VICE-compatible server.
Source escapes are deliberately explicit; not every petcat/Style64 macro is
implemented. Modified BASIC ROMs and unusual memory configurations need separate
adapters. The friend's Windows/C implementation is a reference for the workflow;
its executables are not used by JEMU.

### Character-set labels

The character button follows the active machine: **PETSCII...** for C64,
**AMSCII...** for CPC/Plus. The C64 PETSCII picker is unchanged. CPC character
bytes can be entered in strings with hexadecimal escapes such as `{#A0}`;
the CPC button explains this notation.
