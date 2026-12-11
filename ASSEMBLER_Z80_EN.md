# Z80 assembler

Open **Tools → Z80 Assembler…** while a supported Z80 machine is selected.
The assembler is written in Java and needs no external compiler. The Tools menu
uses the machine's exposed processor type; this does not automatically expose
secondary Z80s hidden behind a machine-specific CPU dispatcher.

## Editor workflow

1. Select the target machine and let its firmware finish booting.
2. Open the assembler, enter source or use **Open…** for a UTF-8 `.asm`/`.z80` file.
3. Choose **Assemble** or press **F9**. This produces a byte listing and symbols
   without changing the emulated machine.
4. Use **Load into RAM**, **Load and run**, or **Save binary…** as appropriate.

The editor has syntax highlighting, line numbers, undo/redo, automatic newline
indentation and a split source/listing view. Assemblies run in the background;
if source changes before completion, assemble it again before loading/exporting.
Source file dialogs remember their directory using Java user preferences.

| Shortcut | Action |
| --- | --- |
| Ctrl+O | Open source |
| Ctrl+S | Save source |
| Ctrl+Shift+S | Save source under another name |
| F9 | Assemble |
| F5 | Load and run, when a valid assembly/target is available |
| Ctrl+Z | Undo |
| Ctrl+Y / Ctrl+Shift+Z | Redo |

## Quick start

This example stores decimal 42 at address `#9000` and loops:

```asm
org #8000
run start
start:
    ld a,42
    ld (#9000),a
.wait:
    jr .wait
```

Choose addresses that are writable RAM on the selected machine. The same Z80
instruction set does not imply the same memory map, peripherals or firmware.

## Loading and executing

**Load into RAM** stops the processor, writes the assembled regions through the
machine's current memory mapping and verifies the bytes. A running machine is
resumed; a paused machine remains paused. CPC/Plus verification reads mapped RAM
rather than a ROM overlay. This does not automatically select RAM banks or
configure hardware. Avoid placing code in ROM, I/O or RAM used by the firmware.

**Load and run** also starts execution:

- On CPC and computer-mode Plus, the editor queues BASIC `CALL &address`. For a
  first region in `&0400..&A1FF`, it precedes the call with
  `MEMORY &first_region_minus_one` to reserve space above BASIC. BASIC must be
  ready to accept the commands; on Plus, first enter BASIC from its startup menu.
  A routine called this way can finish with `RET`.
- On other supported Z80 targets, including GX4000, the editor sets the CPU's PC
  directly. It does not construct a CALL frame or initialise SP/registers.
  Use a self-contained program or establish your own stack/return path.

**F5 / Load and run** starts a previously paused processor. `run address` selects
an entry address; it does not execute anything during assembly. Without `run`,
the entry defaults to the assembly's origin.

A small CPC subroutine that returns to BASIC:

```asm
org #8000
run start
start:
    ld a,42
    ld (#9000),a
    ret
```

## Instruction coverage

The backend implements the standard Z80 instruction families, including:

| Family | Instructions / examples |
| --- | --- |
| Transfer | `ld`, `push`, `pop`, `ex`, `exx`; IX/IY addressing and transfers to/from I/R |
| Arithmetic / logic | `add`, `adc`, `sub`, `sbc`, `and`, `xor`, `or`, `cp`, `inc`, `dec`, `daa`, `neg` |
| Shifts / rotates | `rlc`, `rrc`, `rl`, `rr`, `sla`, `sra`, `srl`, `rla`, `rra`, `rlca`, `rrca`, `rld`, `rrd` |
| Bits | `bit`, `res`, `set` |
| Control flow | `jp`, `jr`, `djnz`, `call`, `ret`, `rst` |
| Flags / CPU | `ccf`, `scf`, `cpl`, `nop`, `halt`, `di`, `ei`, `im`, `retn`, `reti` |
| Block transfer / search | `ldi`, `ldir`, `ldd`, `lddr`, `cpi`, `cpir`, `cpd`, `cpdr` |
| I/O | `in`, `out`, `ini`, `inir`, `ind`, `indr`, `outi`, `otir`, `outd`, `otdr` |

Selected undocumented forms are supported: `ixh`/`ixl`/`iyh`/`iyl`, `sll`,
indexed rotate/shift and RES/SET forms with a destination register,
`in f,(c)` and `out (c),0`. Invalid mixed index-half combinations are rejected.
This is not a Z180, eZ80 or Z80N assembler.

`shl`/`shr` are instruction aliases for `sla`/`srl`.
`oti`/`otd` alias `outi`/`outd`. `nop count` emits repeated zero bytes.

Indexed displacement must fit -128..127. Relative branch targets must fit
-128..127 from the end of the instruction. `jr` conditional forms accept only
NZ, Z, NC and C; `jp`, `call` and `ret` also accept PO, PE, P and M.
Long relative branches are not expanded automatically. `rst` accepts
0, 8, 16, 24, 32, 40, 48 or 56; `im` accepts 0, 1 or 2.

## Source conventions

Instructions, directives and symbols are case-insensitive. Semicolon comments
end at the newline; quoted data may contain semicolons. Colons can separate a
label and instruction, or multiple statements. Labels may also precede an
instruction without a colon, but explicit colons make intent clearer.

Global labels establish the scope of `.local` labels. Identifiers use letters,
digits, underscore, dot and `@`, and cannot start with a digit. Reserve mnemonic
and directive names for their intended use.

```asm
org #8000
COUNT equ 4
buffer = #9000
start:
    ld b,COUNT
.loop:
    djnz .loop
    ld hl,buffer
    ret
```

### Numbers and expressions

| Syntax | Meaning |
| --- | --- |
| `42` | Decimal |
| `#2A`, `&2A`, `0x2A` | Hexadecimal |
| `%101010`, `0b101010` | Binary |
| `$` | Current logical assembly address, **not** a hexadecimal prefix |
| `'A'`, `"A"` | A character in expressions |

Z80 immediate values have no separate immediate prefix: `ld a,42` is immediate;
`ld a,(#9000)` reads memory. Do not copy 6502 `#$value` syntax into Z80 source.

Arithmetic: `+ - * / %`; shifts: `<< >>`; bitwise: `& | ^ ~`; comparisons:
`= == != <> < > <= >=`; logical: `! && ||`. Parentheses control grouping.
`mod`, `and`, `or`, `xor`, `shl`, `shr` are expression operator aliases.

Functions: `low`/`lo`, `high`/`hi`, `abs`, `min`, `max`, `defined`.
Boolean constants are `true` and `false`. Low/high extraction uses functions,
not the 6502 unary `<`/`>` convention.

The evaluator uses Java 32-bit integer arithmetic. It does not provide checked
arithmetic overflow or short-circuit logical evaluation: both operands of
`&&`/`||` are evaluated. Do not rely on a condition to hide a division by zero.
For case-sensitive character values in instruction operands, define an `equ`
constant or use a numeric character code; instruction-operand normalisation in
this version folds text to lowercase. `db` strings retain their original case.

### Constants, variables and modules

Use `name equ expression` for constants or `name = expression` for assembly-time
variables. `let name = expression` and compound assignments such as
`counter += 1`, `mask |= 4`, `value <<= 1` are supported. `undef name` removes a
symbol or macro definition.

`module name` prefixes global symbols with `name_`; `endmodule` or `module off`
returns to the unprefixed namespace. This is a prefix mechanism, not a linker.

## Data and address directives

| Directive | Behaviour |
| --- | --- |
| `org logical[,physical]` | Set logical PC and optional physical output address, each 0..65535 |
| `run address` | Set execution entry address |
| `db`, `defb`, `dm`, `defm` | Emit bytes and byte strings |
| `dw`, `defw` | Emit little-endian 16-bit words |
| `defi` | Emit a 32-bit value, least-significant byte first |
| `ds count[,value]`, `defs` | Emit reserved/fill bytes; default fill is zero |
| `align boundary[,value]` | Advance to a multiple of boundary; explicit fill emits bytes |
| `confine length` | Advance to the next 256-byte page if the requested 0..256 bytes would cross it |
| `limit address` | Fail if the current logical PC already exceeds the address; place after the region to check |
| `assert expression` | Fail on a false expression during the final pass |
| `fail message` | Abort assembly with a diagnostic |
| `print`, `list`, `nolist` | Accepted, but have no output/control effect in this backend |

Byte values accept -128..255; words accept -32768..65535. Strings contain byte
characters (0..255), not automatic UTF-8 encoding. Quoted strings are simple
literal data; no general escape-sequence language is provided.

```asm
org #8000
bytes: db 1,2,-1,"OK",0
words: dw #1234,words
wide:  defi #12345678
space: ds 4,#AA
align 16,0
end:
limit #9000
assert end < #9000
```

### Origins, gaps and relocation

For ordinary, non-relocated output, the binary spans the lowest through highest
emitted physical addresses and fills internal holes with zero. Leading/trailing
address advances without emitted data do not create extra file padding.
RAM loading uses that flat region, including its internal zero padding.

With `org logical,physical`, labels refer to the logical address. Relocated raw
binary output follows byte-emission order; it is not padded into a full physical
address-space image. Keep the emitted blocks contiguous in the intended file.
The editor's RAM loader uses the logical segments in this mode. This differs
from the 6502 backend's physical-segment transfer behaviour.

```asm
org #8000,#1000
run routine
routine:
    ld a,42
    ret
```

This produces the routine's bytes without a header. Labels and entry are based
at `#8000`; the editor transfers the routine to its logical address. An external
loader using the binary is responsible for placing/copying it appropriately.

### Character maps

`charset` changes the byte mapping used by `db` strings and character expressions.
An empty `charset` restores the identity map. Forms include:

```asm
org #8000
charset "ABC",1
mapped: db "ABC"
letter equ 'B'
db letter
charset
original: db "ABC"
```

The mapped bytes are 1,2,3; the character constant becomes 2. Additional forms
are `charset "source","target"`, `charset code,newcode`, and
`charset first,last,newfirst`. Remapped values wrap to a byte.

## Macros

Define a macro using `macro name parameter1,parameter2` and finish with
`endm` or `mend`. Invoke it by name followed by comma-separated arguments.
Parameters may appear as plain tokens or `{parameter}`. `{#}` expands to the
argument count. `@label` names are made unique per expansion; use these for
macro-private labels. The surrounding local-label scope is restored afterwards.

```asm
org #8000
macro counted value
    ld b,2
@again:
    djnz @again
    ld a,{value}
endm
counted 10
counted 20
```

Expansion is text-based; avoid using parameter names inside unrelated quoted
text. Macro definitions must be available before invocation.

## Conditional assembly

Supported blocks are `if`, `ifnot`, `ifdef`, `ifndef`, optional `elseif`,
`elseifnot`, `else`, and a closing `endif`. `ifdef`/`ifndef` also recognise macro
names. Inactive branches do not load included files or execute their directives.

```asm
org #8000
DEBUG equ 1
if DEBUG
    db 1
elseifnot DEBUG
    db 2
else
    db 3
endif
ifndef RELEASE
    db 4
endif
```

`switch expression` / `case value` / `default` / `break` / `endswitch` are also
supported. Cases can fall through until a `break`.

## Assembly-time loops

Use `repeat count[,counter]` / `rend`, `while condition` / `wend`, or a post-tested
`repeat` / `until condition`. `startingindex start[,step]` selects the initial
value and increment for subsequent repeat counters; the default is 1,1.
A named repeat counter is advanced once more after the last iteration.

```asm
org #8000
startingindex 0,1
repeat 4,index
    db index
rend
counter = 0
while counter < 3
    db counter
    counter += 1
wend
repeat
    counter += 1
    db counter
until counter >= 5
```

Nesting is limited to 64 levels; expansion is limited to one million statements,
with an additional loop-iteration guard. Interrupted assemblies can be cancelled.

## Source and binary includes

`include "file.asm"` loads UTF-8 source. `incbin "file.bin"[,offset,count]` embeds
binary bytes. Both resolve paths relative to the file containing the directive;
absolute paths are also accepted. This Z80 editor currently has no configurable
include-search-path list. Save the main source first so relative paths resolve
where expected; unsaved buffers use the remembered source directory.

Example project layout:

```text
project/
  main.asm
  constants.inc
  assets/
    sprite.bin
```

`constants.inc` can define `VALUE equ 42`; `main.asm` can then use
`include "constants.inc"` and `ld a,VALUE`. For a binary of at least 16 bytes,
`incbin "assets/sprite.bin",0,16` includes its first 16 bytes. Recursive includes
are rejected and source locations are retained in diagnostics.

## Two-pass assembly and diagnostics

This backend makes two passes, rather than iterating layout to convergence.
Ordinary forward label references in instructions/data are supported. Define
values controlling `org`, reserved sizes, conditional layout and loop expansion
before using them; changing label positions between passes is an error.

Errors report the source filename, line and offending text. Typical problems
are an unknown symbol, duplicate label, changed layout, wrong operand count,
relative/index displacement overflow, a data range error or missing block end.
Address generation is limited to the 64K Z80 address space. Syntax highlighting
is an editing aid: a highlighted directive is not proof that it is implemented.

This is a RASM-oriented subset, not a complete RASM replacement. Image/container
builders, crunchers, structs, bank builders and arbitrary external-assembler
extensions are not implemented. In particular, do not assume `buildcpr`,
`buildsna`, `save`, `bank`, `struct`, `df` or `df24` work because they are known to
the editor/source scanner. Output is raw binary, not a DSK/CPR/SNA or a firmware-
loadable file with a machine-specific header.

## Binary export and command-line use

**Save binary…** writes raw bytes without a load-address header. Keep the origin
and entry with the file or provide a loader for the destination machine.
The editor displays a hex dump and symbols, but currently has no dedicated
listing/symbol export buttons like the 6502 editor.

The standalone assembler entry point accepts exactly a source and output path:

```text
java -cp JEMU.jar jemu.util.assembler.Z80Assembler program.asm program.bin
```

It also writes `program.bin.sym` with lines such as `START #8000`.
The editor/CLI symbol display formats values as 16-bit hexadecimal; the internal
expression values may be wider. Output directories must already exist. There
are no `-I`, `--listing`, `--cpu` or container-format options on this entry point.
No running emulator or system ROMs are needed to assemble a source file.

## Related guide

[6502 / 6510 assembler](ASSEMBLER_6502_EN.md) documents the separate backend and
its different source, transfer and export behaviour.
