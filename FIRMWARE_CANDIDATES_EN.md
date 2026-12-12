# Additional redistributable firmware candidates

Review: 12 December 2026. JEMU being free/open source does not grant rights to third-party firmware. Match the exact component, license, binary provenance and accompanying source/notices; test hardware compatibility separately.

| Candidate | Redistribution basis | Integration caveat |
|---|---|---|
| MSX C-BIOS | BSD-2-Clause; explicitly intended for emulator distribution: https://cbios.sourceforge.net/ | Cartridge games; upstream states no BASIC, cassette or disk support. Not equivalent to the original MSX ROM set. |
| MEGA65 Open ROMs for C64 | Open replacement project, component licenses included: https://github.com/MEGA65/open-roms | Use C64 target and verify BASIC/KERNAL/character images and program compatibility. Does not license original Commodore ROM dumps. |
| Microsoft 6502 BASIC 1.1 | MIT: https://github.com/microsoft/BASIC-M6502 | Only the published source and derivatives are covered, not arbitrary Apple/Commodore/Microsoft ROMs or Z80 MBASIC. |
| CP/M | DRDOS redistribution grant, updated 2022: https://www.cpm.z80.de/license.html | Not a ROM set. Does not automatically cover an OEM BIOS, Osborne HELP/utilities or third-party applications on a disk. |
| AROS m68k | APL and component licenses; see https://aros.sourceforge.io/license.html | Already identified in the firmware review; extension-ROM mapping and actual classic-Amiga boot compatibility still need implementation/testing. |
| SeaBIOS | Open-source BIOS, project and component licenses: https://seabios.org/SeaBIOS | A possible PC replacement, not a drop-in promise for JEMU's current chipset/VGA implementation. |

Already documented in JEMU: Amstrad/Spectrum firmware under the specific redistribution permission, EmuTOS, Open80/Open81, SAM Coupe and the explicitly permitted NKC/NC material. Preserve their existing license notices. A permission for emulator use is not necessarily an open-source license for that ROM.

## Osborne media decision

The checked archive https://github.com/BrettHallen/Osborne_1 supplies the ROMs and historical disks, but no applicable blanket redistribution grant was verified for the Osborne BIOS/character set or complete application images. Public availability alone is not permission. Therefore this update publishes the emulator, hashes, setup instructions and screenshots, but not these binaries/images. The local test installation retains its files.

CP/M's grant is useful for constructing a separately audited disk in future, but the tested images also contain Osborne-specific software, and the BASIC/WordStar/SuperCalc images contain separate third-party works.
