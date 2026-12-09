"""Conservative, checksum-based firmware packaging and English installation guide."""
from pathlib import Path
import hashlib
import json
import shutil


def sha(data):
    return hashlib.sha256(data).hexdigest()


def prepare_release(out, root):
    policy_path = root / 'tools/rom_redistribution_policy.json'
    policy = json.loads(policy_path.read_text(encoding='utf-8'))
    manifest_path = out / 'ROM-manifest.json'
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    public = private = 0
    for entry in manifest['roms']:
        rel = Path(entry['path'])
        permitted = policy['permitted'].get(entry['sha256'])
        entry['redistribution'] = permitted or 'Permission not verified; excluded from public release'
        entry['included'] = bool(permitted)
        source = out / rel
        archived = out / 'system_copyrighted' / Path(*rel.parts[1:])
        if permitted:
            if not source.exists() and archived.exists():
                source.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(archived, source)
            public += 1
            entry.pop('private_archive', None)
        else:
            if source.exists():
                assert sha(source.read_bytes()) == entry['sha256'], source
                archived.parent.mkdir(parents=True, exist_ok=True)
                if archived.exists():
                    if sha(archived.read_bytes()) != entry['sha256']:
                        raise RuntimeError('Refusing to overwrite different private ROM: ' + str(archived))
                    source.unlink()
                else:
                    source.rename(archived)
            assert archived.exists() and sha(archived.read_bytes()) == entry['sha256'], archived
            entry['private_archive'] = archived.relative_to(out).as_posix()
            private += 1

    # Firmware sometimes carries a misleading .txt suffix in the development tree.
    hashes = {e['sha256'] for e in manifest['roms']}
    for path in (out / 'src').rglob('*'):
        if path.is_file() and sha(path.read_bytes()) in hashes:
            path.unlink()  # only exact firmware duplicates, inside generated release/src
    manifest['source_files'] = sum(p.is_file() for p in (out / 'src').rglob('*'))
    manifest['public_resources'] = public
    manifest['private_resources'] = private
    manifest_path.write_text(json.dumps(manifest, indent=2), encoding='utf-8')

    for name in ('release_rom_setup.py', 'rom_redistribution_policy.json'):
        target = out / 'tools' / name
        if target.resolve() != (root / 'tools' / name).resolve():
            shutil.copy2(root / 'tools' / name, target)
    licenses = out / 'licenses'
    licenses.mkdir(exist_ok=True)
    shutil.copy2(root / 'native/ngp/vendor/LICENSE', licenses / 'NGP-HLE-MIT.txt')
    (out / 'ROM_SETUP_EN.txt').write_text(GUIDE + catalogue(manifest), encoding='utf-8')
    shutil.copy2(root / 'tools/ROM_LIST_EN.md', out / 'ROM_LIST_EN.md')
    if (out / 'tools').resolve() != (root / 'tools').resolve():
        shutil.copy2(root / 'tools/ROM_LIST_EN.md', out / 'tools/ROM_LIST_EN.md')
    (out / 'ROM_RIGHTS_EN.txt').write_text(RIGHTS, encoding='utf-8')
    from release_rom_docs import write_system_docs
    write_system_docs(out, root, manifest)
    (out / 'system_copyrighted/PRIVATE_ONLY.txt').write_text(
        'PRIVATE ARCHIVE - DO NOT DISTRIBUTE\n\n'
        'Dieser gesamte Ordner muss vor einer Veroeffentlichung entfernt werden.\n'
        'JEMU sucht hier keine ROMs. Die Arbeitskopien im Entwicklungsprojekt bleiben erhalten.\n'
        'Ungeklaerte Weitergaberechte sind kein Nachweis eines allgemeinen Verbots.\n'
        'Installation fuer eigene berechtigte Nutzung: siehe ../ROM_SETUP_EN.txt.\n', encoding='utf-8')
    with (out / 'README.txt').open('a', encoding='utf-8') as f:
        f.write('\nDefault computer / Standardcomputer: Amstrad CPC 6128 Plus (6128PLUS).\n'
                'Eine gespeicherte Computerauswahl hat weiterhin Vorrang.\n'
                'English installation guide: ROM_SETUP_EN.txt\n'
                'Quick system / files / folder list: ROM_LIST_EN.md\n'
                'Firmware redistribution notes: ROM_RIGHTS_EN.txt\n'
                'PRIVATE: system_copyrighted/ NICHT mit veroeffentlichen!\n'
                'Dort liegen zurueckgehaltene Dateien, die JEMU nicht automatisch laedt.\n')
    print('Firmware partition:', public, 'public resources;', private, 'private resources')


GUIDE = '''JEMU - EXTERNAL ROM INSTALLATION GUIDE (ENGLISH)
================================================
Prepared for this release on 9 December 2026.

1. QUICK START
--------------
Keep JEMU.jar, system/ and the launch scripts together in one writable folder.
Run Start_JEMU.bat on Windows, or sh start_jemu.sh on Linux/macOS.
Java 8 or newer is required. The initial computer is Amstrad CPC 6128 Plus.
Original CPC firmware is supplied externally; no ROM is embedded in JEMU.jar.
On the Plus system cartridge, press F1 / the emulated keypad-1 key for BASIC.
Use the Computer menu to select another machine after installing its firmware.
A previously saved COMPUTER setting overrides the initial default.

2. INSTALLING MISSING FIRMWARE
----------------------------
1) Close JEMU before installing/replacing firmware.
2) Obtain a compatible ROM image you are entitled to use. Examples are a licensed
   firmware product or your own lawful hardware dump, where permitted. A ROM
   found in another emulator package is not automatically licensed for reuse.
3) Extract the actual firmware bytes from any ZIP/7z download. Renaming a ZIP to
   .rom does not extract it. JEMU expects raw bytes unless noted (Plus uses CPR).
4) Find the destination below and create it if necessary. Paths are relative to
   the folder containing THIS release's JEMU.jar, not the Java installation.
5) Copy the image using the exact filename and subfolder shown. Preserve case:
   Linux/macOS filesystems can distinguish BASIC.ROM from basic.rom.
6) Start JEMU, select the matching computer and reset it. Install only firmware
   for that model; a different ROM revision may have different requirements.

Example layout (do not add an extra jemu/ or src/ directory):
  JEMU.jar
  system/
    amiga/rom/kick13.rom
    pc486/rom/sis496-1.awa
    pc486/rom/video/86c764x1.bin
    pc486/rom/video/ibm_ega.bin

Firmware normally belongs in system/<name>/rom/ (singular). The release loader
translates internal legacy roms/ references to this location. Files beside the
JAR are checked before working-directory/legacy locations. Launching with the
supplied scripts also keeps settings and user media in the release directory.
Do not install firmware into JEMU.jar, Java's classpath or release/src/.

3. AMIGA 500 / 600 / 1200 (INCLUDING CPU VARIANTS)
------------------------------------------------
All active Amiga models share system/amiga/rom/ for Kickstart firmware:
  A500:  kick13.rom  - 262144 bytes (Kickstart 1.3, preferred).
  A600:  kick205.rom - 524288 bytes (Kickstart 2.05, preferred).
  A1200: kick30.rom  - 524288 bytes (Kickstart 3.0, default A1200 setup).
The A500 loader also tries kick20.rom, kick30.rom and kick31.rom in that order
after kick13.rom. A600 alternatives are kick20.rom then kick13.rom. These are
fallbacks, not additional files that every machine needs. The A1200 loader can
request kick13/kick205 with its model settings; match the selected configuration.
A 68030/68040 CPU selection does not require another copy of Kickstart.

Raw, correct-order ROM images and encoded Cloanto AMIROMTYPE1 Kickstart images
are supported (256/512 KiB decoded size). For official Amiga Forever files,
copy the appropriate file(s), plus your own rom.key if encoded, into
system/amiga/rom/. You can KEEP these official filenames:
  amiga-os-130.rom        -> A500 (alias for kick13.rom)
  amiga-os-204.rom        -> Kickstart 2.04 (alias for kick20.rom)
  amiga-os-205-a600.rom   -> A600 (alias for kick205.rom)
  amiga-os-300-a1200.rom  -> A1200 (alias for kick30.rom)
  amiga-os-310-a1200.rom  -> kick31.rom fallback; not the A1200 default selection
The normal kick*.rom filename takes precedence if both names exist in that
folder. To use the official alias instead, move the older kick*.rom elsewhere.
The usual Windows installation has these files under
  C:/Users/Public/Documents/Amiga Files/Shared/rom/
or open File > Open Folder > Amiga Files in Amiga Forever, then Shared/rom.
For encoded files, rom.key must be in the SAME directory as the selected ROM.
Raw files do not need a key. The 11-byte AMIROMTYPE1 header makes encoded files
11 bytes larger than their decoded sizes above. JEMU checks the decoded
Kickstart checksum and reports a missing/empty/mismatched key or damaged image.
Decoding happens only in memory. Original ROM files are not changed and no
decoded copies are saved. The key is never bundled by the release builder.
Do not use CD32 extended ROMs, PPC expansion ROMs, split or byte-swapped data
as replacements for the A500/A600/A1200 system ROM. Those are different images.
Official licensed product information: https://www.amigaforever.com/
Official key/file information: https://www.amigaforever.com/kb/16-128

Games, HDDs and states are separate from firmware:
  system/amiga500/file/ and system/amiga500/hdd/
  system/amiga600/file/ and system/amiga600/hdd/
  system/amiga1200/file/ and system/amiga1200/hdd/
State folders use the full model names, including amiga1200_030/state/ and
amiga1200_040/state/. Old development names a500/a1200 are not the release layout.
The catalogue also contains historical duplicate Amiga ROM folders/resources;
they do not replace the shared system/amiga/rom/ location above.
Workbench/HDD images are not included. Installing Kickstart alone does not
install Workbench, an HDD filesystem or an operating-system disk.

4. PC 486: THREE FIRMWARE FILES FOR THE DEFAULT CONFIGURATION
-----------------------------------------------------------
  system/pc486/rom/sis496-1.awa          - motherboard BIOS
  system/pc486/rom/video/86c764x1.bin    - default S3 VGA BIOS
  system/pc486/rom/video/ibm_ega.bin     - IBM EGA ROM, 16384 bytes
The current VGA implementation constructs the EGA component too, so supply the
EGA ROM even when using VGA. The EGA image must start with bytes 55 AA.
The other video BIOS files in the catalogue are alternatives, not all required.
Advanced users overriding jemu.pc486.videoBios must supply the matching file
under system/pc486/rom/video/. Do not mix a random video BIOS with the emulated
card. BIOS.MEM, .nvr and backup files in the historical inventory are saved
configuration data, not replacements for the motherboard firmware.
No DOS or Windows image is included. Put your own images in pc486/file/ or hdd/
and select them in the emulator. No ROM needs to be put back inside the JAR.

5. OTHER COMMON SYSTEMS
----------------------
Use the exact per-system destinations in section 8 for all filenames and sizes.
Commodore C64: BASIC, KERNAL and character ROMs; disk-drive ROMs are additional
  components for drive emulation. C128/PET/VIC20 use their own model ROM sets.
  Licensed product information: https://www.c64forever.com/
Atari Jaguar: system/jaguar/rom/jagboot.rom (131072 bytes) and jagwave.rom
  (4096 bytes). jagboot_m.rom is an alternative boot image, not a second chip.
Atari Lynx: optional system/atarilynx/rom/lynxboot.img (512 bytes); the current
  implementation can start through its built-in fallback without this image.
Neo Geo Pocket: the supplied system/ngp/rom/bios_hle.bin is an MIT-licensed
  replacement. Optional original ngp_bios.bin / ngpc_bios.bin images are 65536
  bytes and belong in that same folder; they are not included.
Nintendo 64: system/n64/rom/pif_ntsc.bin or pif_pal.bin, 1984 bytes, for the
  relevant region. These are PIF images, not game cartridges.
GBA: system/gba/rom/gba_bios.bin, 16384 bytes. GB/GBC boot images are different
  firmware and must not be renamed to act as a GBA BIOS.
Tatung Einstein: system/einstein/rom/; Memotech MTX: system/mtx/rom/;
  Jupiter Ace: system/ace/rom/ace.rom, 8192 bytes. See the catalogue for chip sets.
TI-99/4A: console ROM/GROM are the base set; Extended BASIC, speech and disk
  controller ROMs are separate optional components for their respective devices.
MSX/MSX2: select the firmware set matching the emulated generation and machine;
  extension/disk ROMs depend on the enabled hardware.
Spectrum 128/+3: split 16384-byte banks are listed below. The loader also accepts
  combined ZX128.ROM (32768 bytes) / PLUS3.ROM (65536 bytes) in the appropriate
  model folder. Third-party interfaces have independent firmware rights.
PCW: printer/bootstrap firmware and operating-system disks are different things.
  LocoScript/CP/M boot disks are not supplied as part of the permitted ROM set;
  provide your own compatible licensed system disks to boot the machine.
Extensions: original Amstrad ROM permission does not automatically cover M4,
  third-party expansion ROMs, cartridges, CP/M or applications. Enable an
  extension only after installing its separately permitted firmware if required.

6. CHECKS AND TROUBLESHOOTING
---------------------------
File not found / black screen: check the exact requested path, filename case,
  selected machine, extracted bytes and restart. Windows may hide an extra .txt
  or .bin extension. Also check that you launched release/JEMU.jar.
Wrong size / corrupt display: compare the byte size below, not the download's
  compressed size. A matching size alone does not establish a correct ROM.
SHA-256: ROM-manifest.json records the reference images used during preparation.
  A different legitimate revision can have another hash; do not overwrite or
  pad/truncate firmware just to make a size/hash check pass.
Windows examples (PowerShell, from the JAR folder):
  (Get-Item .\\system\\amiga\\rom\\kick13.rom).Length
  Get-FileHash .\\system\\amiga\\rom\\kick13.rom -Algorithm SHA256
Linux/macOS: use sha256sum or shasum -a 256 on the installed file.
No automatic ROM download is performed. Installing a game's image or loading a
state does not supply missing system firmware. Some consoles do not need a
separate original BIOS in their current JEMU implementation.

7. PRIVATE ARCHIVE AND DISTRIBUTION
---------------------------------
system_copyrighted/ is a PRIVATE maintainer archive. It is not a ROM search path.
Exclude the ENTIRE directory from every public ZIP, installer and source bundle.
For your own authorized use, copy only the needed files from
  system_copyrighted/<machine>/rom/<file>
to
  system/<machine>/rom/<file>
Preserve nested subfolders. Do not copy all of the archive into a public release.
Being archived means no suitable redistribution permission was verified for
this release; it does not assert that every file is legally forbidden to use.
See ROM_RIGHTS_EN.txt and licenses/ for the retained permissions and notices.

8. PER-SYSTEM FILE CATALOGUE
---------------------------
This is the preparation inventory, NOT a checklist requiring every listed file.
It includes alternate revisions, add-ons and historical support/media files.
Install the base set described above and the components your chosen model uses.
For less common models the matching source under src/jemu/system/ documents the
model-specific ROM selection (getRom / RomFiles / setRomBasePath calls).
Each section gives the exact destination and byte sizes. "Included" means the
file is already present; "Not bundled" means you must provide it if needed.
Files tagged support/media are historical auxiliary inventory, not boot ROMs.
An empty model folder alone does not mean that an external BIOS is required.

'''


def catalogue(manifest):
    groups = {}
    for entry in manifest['roms']:
        groups.setdefault(entry['path'].split('/')[1], []).append(entry)
    lines = []
    for model, entries in sorted(groups.items()):
        lines += [model.upper(), '  Destination: system/' + model + '/rom/']
        for e in entries:
            name = '/'.join(e['path'].split('/')[3:])
            status = 'Included' if e['included'] else 'Not bundled'
            if Path(name).suffix.lower() in {'.txt', '.md', '.emj', '.dsk', '.nvr', '.bak', '.py', '.ppf'} or name == 'BIOS.MEM':
                status += '; support/media, not a required boot ROM'
            lines.append('  ' + name + ' | ' + str(e['size']) + ' bytes | ' + status)
        lines.append('')
    lines += ['System folders without inventory entries (no additional ROM requirement is',
              'implied by their existence):', ', '.join(sorted(set(manifest['systems']) - set(groups))), '']
    return '\n'.join(lines)


RIGHTS = '''JEMU FIRMWARE DISTRIBUTION NOTES - 9 December 2026
=================================================
Firmware and emulator code have separate permissions. Copyright is retained
even where redistribution is allowed. No blanket public-domain claim is made.
The exact retained file hashes and reasons are recorded in
tools/rom_redistribution_policy.json; ROM-manifest.json records each decision.
Unlisted hashes default to the private archive when rebuilding.

ORIGINAL AMSTRAD CPC FIRMWARE
Original CPC firmware is retained under the documented Amstrad/Locomotive
redistribution permissions. Preserve all original copyright notices.
Amstrad has kindly given permission for its copyrighted material to be
redistributed; Amstrad retains its copyright. Locomotive copyright is retained.
Evidence and historical conditions:
https://cpc-emu.org/docu_e.html (acknowledgments / ROM permissions)
https://www.freetimeweb.nl/home/computer/alt/lawsons-amstrad-computer_site/web.ukonline.co.uk/cliff.lawson/cpchomec.htm
The release also retains the original Plus system cartridge and original PCW
bootstrap/printer firmware. The permission is not extended to third-party M4
firmware, applications or operating-system disks merely because they run on CPC.

COMPLETE PLUS CARTRIDGE - MAINTAINER-REQUESTED EXCEPTION
The full SYSTEM.CPR includes Burnin' Rubber, copyright 1990 Ocean Software.
It is supplied at the maintainer's explicit request. The game is not open source
or public domain. No independent general redistribution grant for the game was
verified; the Amstrad firmware grant is not asserted to cover it. JEMU's GPL
does not apply to the game, and binary-only distribution does not remove its
copyright. The packaging hash allowlist records this inclusion decision,
not an independently verified license for the game.

ORIGINAL SPECTRUM FIRMWARE
Retained original Sinclair/Amstrad system firmware follows Amstrad's permission;
third-party devices require their own permissions.
The Amstrad letter does not cover Interface 1/2 or ZX80/ZX81. Interface 1
is withheld. The supplied ZX80/ZX81 images instead use the separate GPL
Open80/Open81 release, with matching firmware source supplied.
https://github.com/maziac/DeZog/blob/main/documentation/amstrad-rom-permissions.txt
https://www.spectaculator.com/docs/spectaculator/9.0/getting_started/legal.html

REPLACEMENT FIRMWARE
Turbo Spectrum ts_boot.bin: Copyright 2022 The Cismas Foundation, MIT.
See system/cobra2/rom/LICENSE.txt and README.txt, https://cobrasov.org/download/.
ts_spectrum.bin matches the original permitted ZX48 system ROM.
NGP HLE bios_hle.bin: Copyright (c) 2026 tixul, MIT; full notice is in
licenses/NGP-HLE-MIT.txt. This is replacement software, not the original SNK BIOS.
CPCDOS.ROM: JEMU/Devil-System project component, retained for this release.

ADDITIONAL VERIFIED FREE FIRMWARE
SAM Coupe ROM: Andrew Wright's express free redistribution grant of
16 April 2008 covers his SAM titles, including ROMs. See licenses/SAM-ROM.txt.
This does not cover SAMDOS or General Instrument speech ROMs.
EmuTOS 1.0: GPL-2.0-or-later; byte-identical to the official 512K image.
Open80/Open81: GPL-2.0-or-later, Nine Tiles Networks; images match sz81 2.1.7.
Full firmware sources and licenses accompany these files in firmware_sources/
and licenses/. They remain separate from JEMU.jar and are not public domain.
For all systems, consult ROM_REVIEW_EN.md and system/<name>/ROM_SETUP_EN.md.
AROS is an APL-licensed Amiga replacement, but JEMU's current E00000 ROM mirror
does not provide its separate extension-ROM mapping. It is documented as a
future option, not included or advertised as a working drop-in replacement.

WITHHELD ORIGINAL/THIRD-PARTY FIRMWARE
No suitable permission has been verified for redistributing the remaining
images with this release. They are in the PRIVATE system_copyrighted archive.
This conservative packaging decision is not a claim that all such images are
unusable or that none can ever be licensed for redistribution.
In particular, C64 ROMs are not covered by Amstrad's permission. Cloanto's
published policy covers CBM 8-bit and Amiga ROM/OS files and requires licensing:
https://www.c64forever.com/kb/13-122
An emulator's GPL/MIT license is not automatically a license for manufacturer
ROM dumps shipped with it. An open-hardware announcement is likewise not proof
of a boot ROM copyright waiver. Do not distribute system_copyrighted/.
'''


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=Path(__file__).resolve().parents[1] / 'release')
    args = parser.parse_args()
    prepare_release(args.output.resolve(), Path(__file__).resolve().parents[1])
