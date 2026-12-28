# 386DX / OPTi 495 preview

Select **Computer -> PC -> 386DX/33 + 387 (OPTi 495, preview)**.

## Firmware

Install `opt495sx.ami` (65536 bytes, AMI 386DX / OPTi 495) in
`system/pc386/rom/`, or select it through Settings -> ROM selector.
During POST press **Delete** to enter AMI setup. **AUTO DETECT HARD DISK**
reads the attached IDE drive geometry; review and accept the suggested parameters,
then save setup. This menu was tested with a private copy of the DOS image and
reported type 47, 1040 cylinders, 16 heads and 63 sectors. It is an interactive
setup utility, not necessarily automatic detection on every boot.

The VGA ROM is shared with the 486: `system/pc486/rom/video/86c764x1.bin`.
The optional EGA ROM uses `system/pc486/rom/video/ibm_ega.bin`.
These original firmware files are external; they are not in JEMU.jar.

## Automatic BIOS setup and disks

A fresh installation now starts with an AMI-specific CMOS setup template.
RAM size, floppy presence and primary-channel disk geometry are filled from
JEMU's actual hardware/media configuration. The former empty 386 template is
repaired automatically on load; established user setup is retained. There is
no need to delete BIOS.MEM or press F1 after an ordinary fresh start.

With JEMU's default hard-disk INT 13h services, attached HDDs receive contiguous
BIOS numbers in controller order: primary master, primary slave, secondary
master, secondary slave, skipping empty slots and CD-ROMs. Thus primary master
plus secondary master work as the first and second BIOS disk even with no
primary slave. DOS can discover partitions on both after rebooting. DOS drive
letters depend on partition layout, not solely on IDE slot names.

The original AMI POST/setup only configures the primary IDE channel. Secondary
channel access uses JEMU's existing BIOS disk services; it is not a new feature
inside the original ROM. If the diagnostic `jemu.pc486.int13.interceptHardDisk`
option is set to false, the original firmware's limitations still apply.
Attach the desired disk images before resetting/booting DOS.

## Use

Load an existing DOS hard-disk image into the primary master slot. Disk files
may be selected from any local folder; use a copy when experimenting.
Media and BIOS settings for this model live under `system/pc386/file/`.
Ctrl+F5 / Ctrl+F9 use `system/pc386/state/slot_0.p4s` by default.
386 and 486 states are deliberately rejected by the other CPU family, before
any media is mounted or guest memory is changed. Existing 486 states remain 486.
The model has its own ROM profiles and last-media identity.

## Implemented / checked

- 386DX reset identity and reserved CR0 readback; protected mode, VM86 and 4 KB paging
  share the x86 interpreter. Reserved bits do not enable 486 supervisor WP.
- 486-only instructions (including CPUID, BSWAP, XADD, CMPXCHG, INVD, WBINVD,
  INVLPG and CR4 access) raise invalid-opcode faults. AC and ID flags are unavailable.
- Basic OPTi indexed configuration at 22h/24h and F-segment ROM/shadow control;
  the 386 profile does not expose a SiS PCI host bridge.
- External 387 using the existing x87 implementation.
- Separate AMI CMOS setup/checksum layout, and keyboard-controller A20 control.
- Cold boot from the original AMI ROM to an interactive MS-DOS prompt; HIMEM's
  extended-memory test completes. BIOS setup uses the original firmware UI.
- State roundtrip, CPU-family mismatch rejection, BIOS-shadow writes, A20 control
  and preservation of POST RAM test patterns checked.

This is a **preview**, not a fully cycle-exact 386 motherboard. Full prefetch,
external cache/DRAM wait-state modelling and every 386 corner case are not
implemented/verified. The shared x87 still computes
mainly with binary64 intermediates; full 80-bit precision is not claimed.
Documented DIV/IDIV latencies are modelled; other timing retains the shared
PC execution model. The optional 486 DX/DX2 timing experiment does not apply.

## Windows 3.1 Enhanced Mode

The existing Windows installation can be started with `WIN`; reinstalling it
for the 386 is not required. Tested with the S3 Trio driver and confirmed by
WINVER displaying **386 Enhanced Mode Windows Version 3.10**, including keyboard
interaction and a save/load-state roundtrip.

The shared 386/486 core also checks the full nine-dword monitor return frame
before entering VM86, rejects out-of-range VM86 return addresses instead of
truncating them, and restores IRETD's resume flag and model-specific high flags.
I/O permission checks accept a valid TSS at linear address zero and consult
the bitmap terminator for word/dword accesses crossing port FFFFh, rather than
wrapping the permission check to port zero. `tools/I486Win31MonitorTest.java`
covers these cases without requiring Windows files or firmware.

Cold boots to Enhanced Mode, WINVER, keyboard input in a Windows-managed DOS
session (`COMMAND.COM`, `VER`), and the return to Program Manager were checked
on both the 386DX/33 and 486/50 profiles using a private DOS/Windows disk copy.

The DOS image used in testing has a FAT BPB with 32 logical heads, while the
AMI firmware's native ATA geometry uses 16 physical heads. JEMU's existing
INT 13h services already account for this translation. The 386 now applies the
same services when resident drivers or Windows VMM far-call the original ROM
handler, instead of executing a software INT instruction. It tracks the final
BIOS entry after POST changes the interrupt vector. VM86 buffers and return
stacks use guest paging, and an actual guest IRET preserves VMM handling of
interrupt flags. Modified guest ROM copies are allowed to execute their own
hooks. Neither the system ROM nor the image/partition geometry is patched.

This is part of the default JEMU BIOS-service compatibility layer. Disabling
`jemu.pc486.int13.interceptHardDisk` still uses the original ROM's disk services
and geometry limitations. The ROM far-call extension is enabled for the 386;
the 486 retains its previous interception behaviour.

## TR6/TR7 and 386 TLB testing

MOV to/from TR6/TR7 now implements the 386 test-register protocol, backed by
a shared 32-entry, four-way/eight-row TLB bank. Page walks populate this bank;
test-register writes influence live translations and page protection checks.
Dirty updates, CR3 invalidation, explicit-way replacement, supervisor accesses
and save/load-state preservation are covered by tests. A20 bus gating does not
clear the architectural bank. The host lookup cache is invalidated as needed.

TR6 uses V at bit11, D/D# at10/9, U/U# at8/7, W/W# at6/5 and command C at0.
TR7 uses physical page address31:12, HT at4 and REP way3:2. Use complementary
attribute pairs (10 or01); the documented undefined cases are not a supported
software interface. MOV TR is privileged outside real mode and remains a
32-bit transfer regardless of operand-size prefixes.

Normal fills prefer an invalid way and otherwise use deterministic round-robin
replacement. This does not claim an exact model of Intel's undocumented
physical replacement circuitry or bus timing. The 486's distinct cache/test
register model is not implemented by exposing the 386-only protocol.

CR3 readback now masks reserved low bits: the 386 retains only the page base;
the 486 additionally retains PWT/PCD. LMSW preserves the 386 ET selection.

Validation: `tools/I386TestRegistersTest.java` and
`tools/PC386TestRegisterStateTest.java`.
Reference: [Intel 386 TLB testing](https://www.scs.stanford.edu/05au-cs240c/lab/i386/s10_06.htm).

## Debugging support (386 and 486)

The shared interpreter now evaluates DR0-DR3/DR6/DR7: instruction-address faults,
write/read-write data traps, single stepping, RF retry behaviour and general
register-access detection. Data comparisons use linear addresses before paging.
MOV/POP SS debug inhibition, per-iteration REP traps, DR reserved bits and
32-bit task-switch debug state are covered by regression tests. Ordinary fault
frames also acquire RF. The Windows 3.1 Enhanced Mode / WINVER / savestate check
still passes after these changes.

See [x86 debug implementation and limits](X86_DEBUG_EN.md). This does not make
the entire processor or motherboard cycle-exact; 486-specific cache/test-register facilities,
16-bit hardware-task details and further exception-priority corner cases remain
open, together with the existing FPU precision/timing limitations.

## Selector validation accuracy (386 and 486)

LAR, LSL and group-6 system instructions reject real-address and VM86 execution.
Selector validation preserves actual operand and descriptor page faults instead
of converting them into ZF=0. Null/out-of-table selectors still report ZF=0.
LSL expands page-granular limits before truncating a 16-bit destination and
rejects gates/reserved system descriptor types. These cases are checked for both
CPU families by `tools/I486SelectorValidationTest.java`.
The 386 also rejects Pentium WRMSR/RDMSR/RDTSC instructions. The existing 486
compatibility behaviour for these opcodes remains unchanged in this update.

Reference: [Intel 386 instruction set](https://www.scs.stanford.edu/05au-cs240c/lab/i386/c17.htm).

## Shared 486 improvements

Register-only ALU/MOV/TEST/XCHG operations avoid unnecessary full rollback
snapshots. Memory forms still capture state before a possibly faulting write.
Arithmetic flags are updated together, preserving control flags. An unsigned
32-bit DIV overflow with a high-bit unsigned quotient now correctly raises #DE.
Host mouse metadata no longer overwrites the BIOS data area during POST RAM tests.

Alternating local before/after runs measured modest improvements, approximately
4% in a Windows workload and 5% in an Albion 3D workload. Guest cycles and full
RAM/VRAM/output checksums matched within each workload. These measurements do
not guarantee the same gain on other hosts or programs. The slower experimental
block decoder remains opt-in; emulated clocks were not raised to fake speedups.

References: Intel 80386 Programmer's Reference Manual; Geardox's CPU model
configuration; PCem's OPTi 495 reference and the user's AMI ROM. Geardox remains
an external reference; no native emulator executable was added to JEMU.
