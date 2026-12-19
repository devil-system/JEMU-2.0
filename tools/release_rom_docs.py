"""Generate per-system firmware instructions and a Git-safe allowlist."""
from pathlib import Path
import json
import re
import shutil


def write_system_docs(out, root, manifest):
    review = json.loads((root / 'tools/rom_rights_review.json').read_text(encoding='utf-8'))
    quick = (root / 'tools/ROM_LIST_EN.md').read_text(encoding='utf-8')
    rows = [line for line in quick.splitlines() if line.startswith('| ') and not line.startswith('| System') and not line.startswith('| Add-on')]
    groups = {}
    for entry in manifest['roms']:
        groups.setdefault(entry['path'].split('/')[1], []).append(entry)
    index = ['# JEMU firmware review and installation index', '',
             'Reviewed 2026-12-11. Firmware rights are separate from the emulator license.',
             'A withheld file means no applicable redistribution grant was verified; it is not a legal finding that all use is prohibited.',
             'Only exact allowlisted hashes are bundled, including documented maintainer-requested exceptions. Author names below describe historical attribution, not an assertion about every present-day rights transfer.', '',
             '## Additional verified firmware', '',
             '- SAM Coupe ROM 3.1: Andrew Wright redistribution grant; documented variant of ROM30.',
             '- EmuTOS 1.0: exact match to the official 512K release; GPL source and notices included.',
             '- Open80 / Open81: exact matches to the GPL images in sz81 2.1.7; firmware sources included.',
             '- Interface 1 was removed from the public set: Amstrad explicitly excludes it from its grant.', '',
             'The complete Plus cartridge, including Burnin\' Rubber, is retained at the maintainer\'s explicit request as a separately documented inclusion exception. The game remains copyright 1990 Ocean Software; its redistribution permission was not independently verified. The packaging allowlist is not a blanket license grant.', '',
             'AROS is freely redistributable under its APL and applicable component licenses. Its m68k ROMs target classic Amigas, including the A500/A600/A1200 families. JEMU currently mirrors the main ROM into the E00000 window and has no separate AROS extension-ROM selection. It is not bundled as a tested working replacement.',
             'See [AROS licensing and compatibility notes](system/amiga/ROM_SETUP_EN.md).', '',
             '| System folder | Included inventory files | Withheld inventory files | Instructions and copyright notes |',
             '|---|---:|---:|---|']
    for model in manifest['systems']:
        info = review['systems'][model]
        entries = groups.get(model, [])
        inc = sum(e['included'] for e in entries)
        index.append('| '+model+' | '+str(inc)+' | '+str(len(entries)-inc)+' | [Open](system/'+model+'/ROM_SETUP_EN.md) |')
        lines = ['# '+info['title']+' — ROM installation and copyright', '',
                 '## Installation', '', 'All paths are relative to the folder containing JEMU.jar.', '']
        relevant = [row for row in rows if '`system/'+model+'/rom/' in row or (model.startswith('amiga') and '`system/amiga/rom/' in row)]
        relevant = [re.sub(r'\]\(([A-Za-z0-9_-]+\.md)\)', r'](../../\1)', row) for row in relevant]
        if relevant:
            lines += ['| Model / component | Destination | Files |', '|---|---|---|'] + relevant + ['']
        else:
            lines += [info.get('installation', 'This is a support/legacy folder. Use the actual model and destination listed in ../../ROM_LIST_EN.md; an empty folder is not a request for a BIOS.'), '']
        lines += ['1. Close JEMU and obtain a matching image you are entitled to use.',
                  '2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.',
                  '3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.',
                  '4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.',
                  '5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.', '',
                  '## Copyright and redistribution assessment', '',
                  '**Historical attribution:** '+info['copyright'], '', info['assessment'], '']
        lines += info.get('notes', [])
        if model.startswith('amiga'):
            lines += ['', '### Cloanto / Amiga Forever', '',
                      'All active models share system/amiga/rom/. Encoded AMIROMTYPE1 images need your own rom.key beside the chosen ROM. Official amiga-os-130.rom, amiga-os-205-a600.rom and amiga-os-300-a1200.rom filenames work without renaming. Raw kick*.rom names take precedence if both exist. No key is supplied or written into a release.', '',
                      '### AROS free alternative', '',
                      'AROS Development Team, AROS Public License 1.1 (MPL-derived), plus any licenses attached to individual components. Redistribution requires retaining notices and meeting source-availability obligations; open source does not mean public domain.',
                      'The classic m68k-amiga target is relevant to A500/A600/A1200, unlike x86/ARM AROS builds. Typical emulator ROM sets contain a main 512K image at F80000 and a separate 512K extension at E00000. JEMU currently uses that E00000 window as a mirror of the main Kickstart and does not load a separate extension. Merely renaming an AROS main ROM to kick13.rom/kick30.rom is therefore not a supported installation method.',
                      'AROS is reviewed as license-permitted in principle, but not included as a working automatic fallback. No new compatibility claim is made for games, demos or disk drivers.',
                      'License: https://aros.sourceforge.io/license.html',
                      'Project/source: https://github.com/aros-development-team/AROS',
                      'ROM layout reference: https://dirkwhoffmann.github.io/vAmiga/docs/References/Configuration/Roms.html', '']
        lines += ['## Evidence / further information', ''] + ['- '+url for url in info['sources']]
        lines += ['', '## Reference inventory', '',
                  'Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.', '',
                  '| Relative file in rom/ | Bytes | Release status | Basis |', '|---|---:|---|---|']
        for e in entries:
            name='/'.join(e['path'].split('/')[3:])
            lines.append('| `'+name+'` | '+str(e['size'])+' | '+('Included' if e['included'] else 'Not bundled')+' | '+e['redistribution'].replace('|','/')+' |')
        if not entries:lines.append('| No firmware in preparation inventory | — | — | Check model instructions above |')
        lines += ['', 'SHA-256 reference hashes are in ../../ROM-manifest.json.', '']
        (out/'system'/model/'ROM_SETUP_EN.md').write_text('\n'.join(lines), encoding='utf-8')
    (out/'ROM_REVIEW_EN.md').write_text('\n'.join(index)+'\n', encoding='utf-8')
    for folder in ('rom_licenses', 'firmware_sources'):
        shutil.copytree(root/'tools'/folder, out/('licenses' if folder=='rom_licenses' else folder), dirs_exist_ok=True)
        shutil.copytree(root/'tools'/folder, out/'tools'/folder, dirs_exist_ok=True)
    for name in ('release_rom_docs.py', 'rom_rights_review.json'):
        shutil.copy2(root/'tools'/name, out/'tools'/name)
    # Git tracks only the reviewed firmware hashes, even after users add private ROMs.
    ignore=['# Generated public firmware allowlist. Do not remove private-file exclusions.',
            '/system_*/', '**/rom.key', '**/ROM.KEY', '/jemu.ini', '/build/',
            '__pycache__/', '*.py[cod]', '*.zip', '*.7z', '*.rar', '/src/**/*.py', '/src/*.py', '/src/*Probe*.java',
            '/system/**/file/**', '/system/**/state/**', '/system/**/save/**', '/system/**/hdd/**',
            '!/system/**/.gitkeep', '/system/**/rom/**', '!/system/**/rom/', '!/system/**/rom/**/',
            '!/system/**/rom/.gitkeep']
    for e in manifest['roms']:
        if e['included']:ignore.append('!/'+e['path'])
    (out/'.gitignore').write_text('\n'.join(ignore)+'\n', encoding='utf-8')
    for path in (out/'system').rglob('*'):
        if path.is_dir() and path.name in {'file','state','save','hdd','rom'}:
            (path/'.gitkeep').touch()
