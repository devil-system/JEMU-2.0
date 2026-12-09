# Atari ST / EmuTOS (atari_st) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Atari ST | `system/atari_st/rom/` | `emutos.img` — included free replacement, selected when no original TOS is installed; optional original `TOS100UK.IMG` / `TOS.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Atari original TOS; EmuTOS contributors and historical GEM authors for the independent replacement.

emutos.img is exactly the official EmuTOS 1.0 512K image and is included under GPL-2.0-or-later with its full version-matched source and license. Original Atari TOS images remain withheld; the EmuTOS permission does not apply to them.

Sources: ../../firmware_sources/emutos-1.0-source/. License: ../../licenses/EmuTOS-GPL-2.0.txt. If no original TOS is installed, JEMU tries emutos.img automatically. Compatibility with all software written for Atari TOS is not guaranteed.
## Evidence / further information

- https://emutos.sourceforge.io/
- https://github.com/emutos/emutos/tree/VERSION_1_0

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `TOS v1.04 (1989)(Atari Corp)(Mega ST)(DE)[a][Rainbow TOS].img` | 196608 | Not bundled | Permission not verified; excluded from public release |
| `TOS v4.04 (1993)(Atari Corp)[a].img` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `TOS.ROM` | 196608 | Not bundled | Permission not verified; excluded from public release |
| `TOS100UK.IMG` | 196608 | Not bundled | Permission not verified; excluded from public release |
| `TOSB.ROM` | 196608 | Not bundled | Permission not verified; excluded from public release |
| `TOSC.ROM` | 196608 | Not bundled | Permission not verified; excluded from public release |
| `emutos.img` | 524288 | Included | EmuTOS 1.0 GPL-2.0-or-later; exact official image matched; source and license in firmware_sources/ and licenses/ |
| `st.img` | 196608 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
