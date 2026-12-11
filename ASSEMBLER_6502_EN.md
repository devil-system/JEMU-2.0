# 6502 / 6510 assembler

Open **Tools → 6502 Assembler…** on a supported 6502-family machine.
The existing Z80 editor remains available on Z80 machines. The assembler runs
entirely in Java, without external executables.

## CPU and instruction coverage

All 151 documented NMOS 6502 opcode/addressing combinations are supported,
including branches, interrupts, decimal-mode instructions, accumulator shifts,
stack instructions and every documented addressing mode. The same instruction
encoding applies to 6510, 6507, 7501/8501 and 8502 processors.

The default is `!cpu 6510`, which also enables undocumented NMOS instructions.
`!cpu 6502` rejects undocumented instructions; `!cpu 6510` enables them again.
Other NMOS family names are accepted. This is not a 65C02/65816 assembler.
Undocumented unstable instructions are encoded; their hardware-dependent
execution is a separate responsibility of the emulator's CPU implementation.

The full NMOS opcode matrix is accessible, including undocumented NOP forms,
SLO, RLA, SRE, RRA, SAX, LAX, DCP, ISC/ISB, ANC, ALR, ARR, AXS/SBX,
XAA, AHX, TAS, SHY, SHX, LAS and KIL/JAM. Mnemonics use canonical bytes when
several opcodes have the same meaning. `!opcode $eb,$42`, for example, selects
an exact alternate immediate SBC encoding.

## Editor and transfer

The editor provides highlighting, line numbers, undo/redo, a byte listing and
symbols. **Assemble / F9** assembles without changing the machine.
**Load into RAM** transfers emitted segments through the selected machine's
memory mapping and verifies the bytes. The processor remains paused if it was
paused before loading. Choose a writable RAM address for the target machine;
ROM overlays and memory-mapped hardware are not ordinary RAM.

**Load and run / F5** loads and invokes the entry as a subroutine: the current
PC is saved on the existing 6502 stack so `RTS` returns to the interrupted
program. It starts the processor. Registers are passed through, not restored.
The entry defaults to the first physical output address; `!entry address`
changes it. This is a direct machine-code call, not a BASIC interpreter command.

Binary export writes a flat image, filling gaps between origins with zero.
PRG export adds a two-byte little-endian load address. A machine-code PRG
without a BASIC stub is started using `SYS entry` on Commodore BASIC, not RUN.
For a RUN-able C64 PRG, include a BASIC loader stub pointing to the code entry.
**Save listing…** exports addresses, bytes and source locations;
**Save symbols…** exports VICE-style `al C:xxxx .label` entries.

## Source syntax

Syntax is ACME-oriented, with the following supported directives. Bare directive
names and a leading dot are also accepted. This is not a promise of complete
compatibility with every ACME extension or every other assembler dialect.

```asm
!cpu 6510
* = $1000                 ; also !org $1000
!entry start
SCREEN = $0400
start:
    ldx #0
.loop:
    lda message,x
    beq .done
    sta SCREEN,x
    inx
    bne .loop
.done:
    rts
message:
    !scr "HELLO FROM JEMU"
    !byte 0
```

Global labels start a scope; `.local` labels belong to that scope.
`!zone name` / `!zn name` explicitly starts a scope. Anonymous `+` / `-`
labels support forward/backward references, including `++` and `--`.
Labels use a colon. Constants/assembly variables use `name = expression` or
`name equ expression`; variables may be updated by assembly-time loops.

Numbers: decimal, `$hex`, `%binary`, `0xhex`, `0bbinary`, and single-character
literals. `*` is the current logical PC. Arithmetic, comparisons, bitwise and
logical operators, parentheses, `low(value)` / `high(value)`, and `<value` /
`>value` byte extraction are supported. Logical AND/OR short-circuit.
Integer expressions are 32-bit; invalid arithmetic and address/operand ranges
are errors. Explicitly extract the low byte to truncate a larger value.

Zero-page encoding is selected automatically, including forward references.
Use `lda !$0010` to force an absolute operand. Branches must fit -128..127 bytes;
long branches are not silently rewritten into different instructions.

| Directive | Purpose |
| --- | --- |
| `!byte`, `!db` | Bytes or byte strings |
| `!word`, `!dw` | Little-endian words |
| `!text` | Byte/ASCII strings |
| `!pet`, `!petscii` | PETSCII text; Latin lowercase maps to uppercase |
| `!scr`, `!screen` | Commodore screen codes |
| `!null` | Data followed by a zero byte |
| `!fill count[,value]`, `!res`, `!ds`, `!skip` | Reserve/fill output |
| `!align boundary[,value]` | Pad to a byte boundary |
| `!assert condition` | Fail if a condition is false |
| `!source "file"`, `!include "file"` | Include UTF-8 source |
| `!binary "file"[,length,offset]` | Include binary bytes (ASM64 ordering) |
| `!incbin "file"[,offset,length]` | Include binary bytes (offset first) |
| `!pseudopc address`, `!realpc` | Change logical PC while output remains contiguous |

Source and binary includes resolve relative to the including file, then search
**Include paths…** directories in order. These directories are remembered.

```asm
!macro write address,value
    lda #value
    sta address
.done:                     ; private to each expansion
!endmacro
+write $0200,42

!ifdef DEBUG
    !byte 1
!else
    !byte 0
!endif
!ifndef RELEASE
    !assert 1
!endif
!if 3 > 2
    !byte 3
!endif

!for i,0,7                 ; inclusive; optional fourth argument is step
    !byte i*2
!end
counter = 0
!while counter < 3
    !byte counter
    counter = counter+1
!end

!repeat 4                  ; additional compact repeat syntax
    nop
!endrepeat
```

Macro calls accept plain parameter names and `{parameter}` substitution.
Local labels are unique per invocation. Nested source expansion is limited to
64 levels; a one-million-line expansion limit stops runaway loops.
The assembler iterates symbol/layout resolution and reports nonconvergence.

Pseudo-PC changes label values and branch calculations, but binary/PRG and
RAM transfer use physical output addresses. The program must copy relocated
code to its logical address before running it there. Nested pseudo-PC regions
are supported. Close each region with `!realpc`.

## Command-line assembler

```text
java -cp JEMU.jar jemu.util.assembler.MOS6502Assembler -I include --listing program.lst --symbols program.sym program.asm program.prg
```

Choose `.bin` instead of `.prg` for raw binary output. Repeat `-I` to add paths.
Compilation errors include the source file, line and offending source text.

## References used for validation

- [MOS instruction/addressing reference](https://www.masswerk.at/6502/6502_instruction_set.html)
- [py65 opcode table](https://github.com/mnaberez/py65/blob/master/py65/devices/mpu6502.py)
- [ASM64 syntax and examples](https://github.com/fredrikpaulin/ASM64)

The JEMU implementation is Java source. External reference/test downloads are
not packaged as emulator dependencies.

## Related guide

[Z80 assembler](ASSEMBLER_Z80_EN.md) describes the separate Z80 backend.
