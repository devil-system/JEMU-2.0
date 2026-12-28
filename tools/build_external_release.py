"""Create the portable JEMU release with firmware external to code and JAR."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]

def copy_bundled_media(out, root):
    """Include only explicitly permitted, pristine distribution images."""
    catalogue = root / 'tools/bundled_media.json'
    if not catalogue.is_file():
        return
    data = json.loads(catalogue.read_text(encoding='utf-8'))
    exceptions = []
    for item in data['files']:
        relative = Path(item['path'])
        if relative.is_absolute() or '..' in relative.parts or relative.parts[:1] != ('system',):
            raise ValueError('Invalid bundled-media path: ' + item['path'])
        source = root / relative
        contents = source.read_bytes()
        if len(contents) != item['size'] or hashlib.sha256(contents).hexdigest() != item['sha256']:
            raise ValueError('Bundled image changed; restore the unmodified official NC package: ' + item['path'])
        target = out / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        if source.resolve() != target.resolve():
            target.write_bytes(contents)
        exceptions.append('!/' + relative.as_posix())
    (out / 'tools').mkdir(exist_ok=True)
    target = out / 'tools/bundled_media.json'
    if catalogue.resolve() != target.resolve():
        shutil.copy2(catalogue, target)
    ignore = out / '.gitignore'
    existing = ignore.read_text(encoding='utf-8') if ignore.is_file() else ''
    missing = [line for line in exceptions if line not in existing.splitlines()]
    if missing:
        ignore.write_text(existing.rstrip() + '\n# Explicitly permitted original distribution media.\n' + '\n'.join(missing) + '\n', encoding='utf-8')

CHANGED = [
    "jemu/system/gbc/GBCPPU.java",
    "jemu/system/cpc/CPCPlusASIC.java",
    "jemu/system/n64/N64State.java",
    "jemu/system/n64/N64SoundPlayer.java",
    "jemu/system/n64/N64RDP.java",
    "jemu/system/n64/N64Memory.java",
    "jemu/system/n64/N64RSP.java",
    "jemu/core/cpu/MC68000.java",
    "jemu/core/cpu/MC68020.java",
    "jemu/system/n64/N64Video.java",
    "jemu/system/n64/R4300i.java",
    "jemu/system/cpc/CPCV9990.java",
    "jemu/tools/plusvideo/V9990Video.java",
    "jemu/tools/plusvideo/V9990PatternVideo.java",
    "jemu/tools/plusvideo/V9990VideoPlayer.java",
    "jemu/tools/plusvideo/ClassicVideoPalette.java",
    "jemu/tools/plusvideo/PlusVideoPlayer.java",
    "jemu/tools/plusvideo/PlusVideoM4Player.java",
    "jemu/tools/plusvideo/PlusVideoCodec.java",
    "jemu/tools/plusvideo/PlusVideoM4.java",
    "jemu/tools/plusvideo/PlusVideoConverter.java",
    "jemu/tools/plusvideo/PlusVideoFrame.java",

    "jemu/system/pc486/PC486AudioWorker.java",
    "jemu/system/pc486/PC486SoundBlaster.java",
    "jemu/ui/DisplayFrame.java",
    "jemu/ui/DisplayFramePipeline.java",
    'jemu/core/cpu/I386.java',
    'jemu/core/cpu/I486Base.java',
    'jemu/core/cpu/I486.java',
    'jemu/system/pc486/PC386CPU.java',
    'jemu/system/pc486/PC486CPU.java',
    'jemu/system/pc486/PC486CMOS.java',
    'jemu/system/pc486/PC486Memory.java',
    'jemu/system/pc486/PC486PCI.java',
    'jemu/system/pc486/PC486SaveState.java',

    "jemu/system/cbm2/IEEE488Bus.java",
    "jemu/system/cbm2/IEEE488DriveService.java",
    "jemu/system/cbm2/MOS653x.java",
    "jemu/system/cbm2/C2031.java",
    "jemu/system/cbm2/C8050.java",
    "jemu/core/device/io/VIA6522.java",

    "jemu/system/pet/PETIEEE.java",
    "jemu/system/c64/VICII.java",
    "jemu/core/cpu/MC6502.java",
    "jemu/system/cbm2/CBM2Serial.java",
    "jemu/core/cpu/MC6509.java",
    "jemu/system/cbm2/CBM2.java",
    "jemu/system/cbm2/CBM2Memory.java",
    "jemu/system/cbm2/CBM2TPI.java",
    "jemu/system/cbm2/CBM2Keyboard.java",
    "jemu/system/cbm2/CBM2Disk.java",

    "jemu/system/osborne/Osborne.java",
    "jemu/system/osborne/OsborneMemory.java",
    "jemu/system/osborne/OsbornePIA.java",
    "jemu/system/osborne/OsborneKeyboard.java",
    "jemu/system/osborne/OsborneSerial.java",
    "jemu/system/osborne/OsborneDisk.java",
    "jemu/system/osborne/OsborneFDC.java",

    "jemu/system/nc/NC.java",
    "jemu/system/nc/NCColorKeys.java",
    "jemu/system/nc/NCSerialMouse.java",
    "jemu/system/nc/NCMemory.java",
    "jemu/system/nc/NCKeyboard.java",
    "jemu/system/nc/NCRTC.java",
    "jemu/system/nc/NCSound.java",
    "jemu/system/nc/NCDisk.java",

    "jemu/system/nkc/NKC.java",
    "jemu/system/nkc/NKCGDP.java",
    "jemu/system/nkc/NKCMemory.java",
    "jemu/system/nkc/NKCSound.java",
    "jemu/system/nkc/NKCCassette.java",
    "jemu/system/nkc/NKCCharset.java",

    "jemu/system/ace/AceTape.java",
    "jemu/system/lynx/LynxTape.java",

    "jemu/core/device/tape/TapeDeck.java",
    "jemu/ui/TapeControlsDialog.java",
    "jemu/system/cpc/CPCTapeDrive.java",
    "jemu/system/c64/Datasette.java",
    "jemu/system/vic20/VIC20Datasette.java",
    "jemu/system/bbc/BBCTape.java",
    "jemu/system/electron/ElectronTape.java",
    "jemu/system/enterprise/EnterpriseTape.java",
    "jemu/system/oric/OricTape.java",
    "jemu/system/mtx/MTXTape.java",

    "jemu/system/mz/MZ.java", "jemu/system/mz/MZMemory.java", "jemu/system/mz/MZVideo.java", "jemu/system/mz/MZSound.java", "jemu/system/mz/MZKeyboard.java", "jemu/system/mz/MZPIT.java", "jemu/system/mz/MZTape.java", "jemu/system/mz/MZDisk.java", "jemu/system/mz/MZFDC.java",
    "jemu/util/RomProfiles.java",
    "jemu/util/assembler/MOS6502Assembler.java", "jemu/util/assembler/MOS6502Expression.java", "jemu/ui/MOS6502AssemblerFrame.java", "jemu/ui/MOS6502SyntaxEditor.java",
    'jemu/util/RomOverrides.java', 'jemu/ui/RomSelectorDialog.java',
    'jemu/ui/DisplayEffects.java', 'jemu/ui/CrtProfile.java', 'jemu/ui/CrtSettingsDialog.java',
    'jemu/ui/StartupOptions.java', 'jemu/ui/StartupBoot.java', 'jemu/ui/FloppyMedia.java', 'jemu/system/vz/VZ.java', 'jemu/system/cpc/CPCAutotype.java', 'jemu/system/archimedes/Archimedes.java', 'jemu/system/enterprise/Enterprise.java', 'jemu/system/msx2/MSX2.java', 'jemu/system/pcw/PCW.java', 'jemu/system/pc486/PC486.java', 'jemu/ui/JEMULauncher.java', 'jemu/ui/Settings.java',
    'jemu/ui/ApplicationRestart.java',
    'jemu/system/cpc/M4Network.java',
    'jemu/system/cpc/CPCPSG.java',
    'jemu/core/device/sound/SP0256.java', 'jemu/system/samcoupe/SamSp0256.java',
    'jemu/system/cpc/CPCSpeech.java', 'jemu/system/cpc/CPCExtensions.java',
    'jemu/core/device/storage/floppy/Drive.java',
    'jemu/ui/ClassicMenuHost.java',
    'jemu/ui/EmulatorMenuHost.java',

    'jemu/core/renderer/MonitorRenderer.java',
    'jemu/core/device/WarpTiming.java',
    'jemu/core/device/sound/JavaSound.java',
    'jemu/core/device/storage/floppy/C1541.java',
    'jemu/core/cpu/Z80.java',
    'jemu/core/device/storage/floppy/UPD765A.java',
    'jemu/system/pcw16/PCW16FDC.java',
    'jemu/core/device/sound/SoundPlayer.java',
    'jemu/core/device/sound/JavaSound16.java',
    # Applet-free constructors and their callers must be rebuilt together.
    'jemu/system/a1200/Amiga1200.java',
    'jemu/system/a5105/A5105.java',
    'jemu/system/a520ex/Aleste520EX.java',
    'jemu/system/ace/Ace.java',
    'jemu/system/amiga/Amiga1200_040.java',
    'jemu/system/aquarius/Aquarius.java',
    'jemu/system/archimedes/Archimedes.java',
    'jemu/system/atari2600/Atari2600.java',
    'jemu/system/atari_st/AtariST.java',
    'jemu/system/axl/Atari800XL.java',
    'jemu/system/bbc/BBC.java',
    'jemu/system/c128/C128D.java',
    'jemu/system/c16/C16.java',
    'jemu/system/c64/C64.java',
    'jemu/system/cobra2/Cobra2.java',
    'jemu/system/coco/Coco.java',
    'jemu/system/cpc/CPC.java',
    'jemu/system/cpc/CPC6845.java',
    'jemu/system/cpc/GateArray.java',
    'jemu/system/cpc/CPCPlus.java',
    'jemu/system/einstein/Einstein.java',
    'jemu/system/electron/Electron.java',
    'jemu/system/enterprise/Enterprise.java',
    'jemu/system/gba/GBA.java',
    'jemu/system/gbc/GBC.java',
    'jemu/system/genesis/Genesis.java',
    'jemu/system/hc85/HC85.java',
    'jemu/system/iie/AppleIIe.java',
    'jemu/system/iigs/AppleIIGS.java',
    'jemu/system/intellivision/Intellivision.java',
    'jemu/system/jaguar/Jaguar.java',
    'jemu/system/lynx/Lynx.java',
    'jemu/system/msx/MSX.java',
    'jemu/system/msx2/MSX2.java',
    'jemu/system/mtx/MTX.java',
    'jemu/system/nes/NES.java',
    'jemu/system/next/SpectrumNext.java',
    'jemu/system/pc486/PC486.java',
    'jemu/system/pcw/PCW.java',
    'jemu/system/pcw16/PCW16.java',
    'jemu/system/pet/PET.java',
    'jemu/system/plus4/Plus4.java',
    'jemu/system/riscpc/RiscPC.java',
    'jemu/system/sega/SMS.java',
    'jemu/system/sg1000/SG1000.java',
    'jemu/system/snes/SNES.java',
    'jemu/system/spectrum/Spectrum.java',
    'jemu/system/spectrum128k/Spectrum128k.java',
    'jemu/system/to8/TO8.java',
    'jemu/system/trs80/TRS80.java',
    'jemu/system/vic20/VIC20.java',
    'jemu/system/vz/VZ.java',
    'jemu/system/z9001/Z9001.java',
    'jemu/system/zx/ZX.java',
    'jemu/system/archimedes/ArchimedesVideo.java',
    'jemu/system/a500/Amiga500.java',
    'jemu/ui_retro/RetroMenuTheme.java',
    'jemu/ui/JEMUMenuBar.java',
    'jemu/ui/LauncherDialog.java', 'jemu/ui_retro/RetroPalette.java', 'jemu/ui_retro/RetroButton.java', 'jemu/ui_retro/RetroSmallButton.java', 'jemu/ui_retro/RetroMenu.java', 'jemu/ui_retro/RetroMenuBar.java', 'jemu/ui_retro/RetroMenuItem.java', 'jemu/ui_retro/RetroSubMenu.java', 'jemu/ui_retro/RetroLEDMenuItem.java', 'jemu/ui_retro/StyledToggleButton.java',
    'jemu/ui/ToolTheme.java', 'jemu/ui_retro/RetroPowerLED.java', 'jemu/ui_retro/RetroFloppyLED.java',
    'jemu/tools/basic/BasicTokens.java', 'jemu/tools/basic/BasicCodec.java',
    'jemu/tools/basic/BasicMachine.java', 'jemu/tools/basic/BasicWorkbench.java',
    'jemu/tools/basic/Petscii.java',
    'jemu/tools/basic/BasicRemote.java',
    'jemu/system/cpc/CPCMemory.java', 'jemu/system/cpc/CPCPlusMemory.java',
    'jemu/system/atom/Atom.java', 'jemu/system/atom/AtomMemory.java',
    'jemu/system/atom/AtomKeyboard.java', 'jemu/system/atom/AtomVideo.java',
    'jemu/system/atom/AtomFDC.java', 'jemu/system/atom/AtomDiscImage.java', 'jemu/system/atom/AtomFont.java', 'jemu/system/atom/AtomTape.java', 'jemu/ui/MachineExtras.java',
    'jemu/tools/sid2cpc/Studio.java',
    'jemu/util/RomFiles.java', 'jemu/core/device/Computer.java', 'jemu/ui/Display.java', 'jemu/ui/JEMU.java', 'jemu/ui_retro/RetroJEMU.java',
    'jemu/system/pc486/PC486EGA.java', 'jemu/system/amiga/Amiga500.java',
    'jemu/system/amiga/Amiga600.java', 'jemu/system/amiga/Amiga1200.java',
    'jemu/system/amiga/SaveStateManager.java', 'jemu/system/amiga/ModuleRipper.java',
    'jemu/system/cpc/M4Board.java', 'jemu/system/cpc/CPCDos.java',
    'jemu/system/jaguar/java/JavaJaguarCore.java', 'jemu/system/ngp/NeoGeoPocket.java',
    'jemu/system/n64/N64.java', 'jemu/system/ti99/TI99.java',
    'jemu/system/intellivision/IntellivoiceSynthesizer.java',
    'jemu/system/oric/Oric.java', 'jemu/system/atarilynx/AtariLynx.java',
    'jemu/system/samcoupe/SamCoupe.java', 'jemu/system/dragon/Dragon.java', 'jemu/system/zx/Z80.java',
]
UNUSED_FILE = ROOT / 'tools/excluded_unused.json'
UNUSED = set(json.loads(UNUSED_FILE.read_text(encoding='utf-8'))) if UNUSED_FILE.is_file() else set()

DOCS = {'.txt', '.md', '.py', '.asm', '.s', '.c', '.h'}
MEDIA = {'file', 'files', 'state', 'save', 'saves', 'hdd', 'modules'}
DIAGNOSTICS_FILE = ROOT / 'tools/excluded_diagnostics.json'
DIAGNOSTICS = set(json.loads(DIAGNOSTICS_FILE.read_text(encoding='utf-8'))) if DIAGNOSTICS_FILE.is_file() else set()


def binary_text(data):
    if data.startswith((b'\xff\xfe', b'\xfe\xff')):
        try:
            data.decode('utf-16')
            return False
        except UnicodeError:
            pass
    return (data.startswith((b'PK\x03\x04', b'RIFF', b'7z\xbc\xaf\x27\x1c', b'Rar!', b'\x1f\x8b'))
            or b'\0' in data
            or (bool(data) and sum(b < 32 and b not in (9,10,12,13,27) for b in data) / len(data) > .02))


def unused_resource(name, data):
    path = Path(name)
    normalized = path.as_posix()
    if normalized in DIAGNOSTICS or normalized in UNUSED:
        return True
    if path.suffix == '.class':
        outer = normalized.split('$', 1)[0].removesuffix('.class') + '.java'
        if outer in DIAGNOSTICS or outer in UNUSED:
            return True
    if '.java.' in path.name or path.suffix.lower() in {'.before', '.bak', '.backup', '.works', '.last', '.gpt', '.orig', '.rej', '.tmp', '.old'}:
        return True
    if path.name.lower() == 'rom.key' or path.suffix.lower() in {'.py', '.pyc', '.zip', '.7z', '.rar'}:
        return True
    if path.suffix.lower() == '.txt' and binary_text(data):
        return True
    return len(path.parts) == 1 and 'Probe' in path.name and path.suffix in {'.java', '.class'}


def canonical(name):
    return re.sub(r'^a(500|600|1200)(.*)$', r'amiga\1\2', name)


def firmware_target(name):
    parts = Path(name).parts
    if len(parts) < 4 or parts[:2] != ('jemu', 'system'):
        return None
    system, rest = canonical(parts[2]), list(parts[3:])
    if rest[0] in ('rom', 'roms'):
        return Path('system', system, 'rom', *rest[1:])
    if rest == ['bios_hle.bin'] or rest == ['M4ROM.ROM']:
        return Path('system', system, 'rom', *rest)
    return None


def skip_media(name):
    parts = Path(name).parts
    return len(parts) > 3 and parts[:2] == ('jemu', 'system') and any(p.lower() in MEDIA for p in parts[3:-1])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / 'release')
    parser.add_argument('--jdk', type=Path, default=Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Foundation\jdk-8.0.302.8-hotspot')))
    args = parser.parse_args()
    out = args.output.resolve();out.mkdir(parents=True, exist_ok=True)
    work = ROOT / 'build/release-work';classes = work / 'classes';classes.mkdir(parents=True, exist_ok=True)
    empty = work / 'empty-source';empty.mkdir(exist_ok=True)
    # Constructor migrations must never pick up stale classes from an older build.
    for path in classes.rglob('*.class'):
        path.unlink()
    javac = args.jdk / 'bin' / ('javac.exe' if os.name == 'nt' else 'javac')
    subprocess.run([str(javac), '-encoding', 'UTF-8', '-source', '8', '-target', '8',
        '-sourcepath', str(empty), '-cp', str(ROOT/'JEMU.jar'), '-d', str(classes),
        *[str(ROOT/'src'/p) for p in CHANGED]], check=True)

    firmware = {};conflicts = [];excluded = []
    def collect(name, data, origin, priority):
        target = firmware_target(name)
        if target is None or unused_resource(name, data) or Path(name).name.startswith('.') or Path(name).suffix.lower() in {'.mdv', '.old'}:
            return
        key = target.as_posix().casefold()
        old = firmware.get(key)
        if old and old['data'] != data:
            conflicts.append({'path': target.as_posix(), 'previous': old['origin'], 'candidate': origin})
        if not old or priority >= old['priority']:
            firmware[key] = dict(path=target, data=data, origin=origin, priority=priority)

    with ZipFile(ROOT/'JEMU.jar') as jar:
        compiled_entries = set(jar.namelist())
        compiled_entries.update(p.relative_to(classes).as_posix() for p in classes.rglob("*.class"))
        for entry in jar.infolist():
            if not entry.is_dir():collect(entry.filename, jar.read(entry), 'JAR:'+entry.filename, 0)
        for base, prefix, priority in [(ROOT/'src/jemu/system', 'jemu/system', 1), (ROOT/'system', 'jemu/system', 2)]:
            for path in base.rglob('*'):
                if path.is_file() and not any(p.startswith('.') for p in path.relative_to(base).parts):
                    name = prefix+'/'+path.relative_to(base).as_posix()
                    if firmware_target(name):collect(name, path.read_bytes(), str(path.relative_to(ROOT)), priority)

        for item in firmware.values():
            target = out/item['path'];target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(item['data'])

        systems = {canonical(p.name) for p in (ROOT/'src/jemu/system').iterdir() if p.is_dir()}
        # Published source exports omit alias-only source folders. Keep their
        # external runtime/media directories (Plus, ZX80/81, SMS, etc.) too.
        systems.update(p.name for p in (ROOT/'system').iterdir() if p.is_dir())
        systems.discard('mz')
        systems.discard('nc')
        systems.update({'mz700', 'mz800', 'amiga600', 'amiga1200_030', 'amiga1200_040'})
        for name in sorted(systems):
            for folder in ('rom', 'file', 'state', 'save'):(out/'system'/name/folder).mkdir(parents=True, exist_ok=True)
            if name.startswith('amiga') or name == 'pc486':(out/'system'/name/'hdd').mkdir(exist_ok=True)

        # A fresh JAR, not an update that could leave old firmware entries behind.
        tmp = out/'JEMU.jar.tmp'
        with ZipFile(tmp, 'w', compression=ZIP_DEFLATED, compresslevel=6) as result:
            patched = {p.relative_to(classes).as_posix():p for p in classes.rglob('*.class')}
            rebuilt_outers = {name.split('$', 1)[0].removesuffix('.class') for name in patched}
            for entry in jar.infolist():
                if entry.is_dir():continue
                name = entry.filename
                if name == 'jemu/ui/rom-catalog.properties':continue
                if name.endswith('.class') and name.split('$', 1)[0].removesuffix('.class') in rebuilt_outers and name not in patched:
                    continue
                if unused_resource(name, jar.read(entry)) or firmware_target(name) or skip_media(name) or name.startswith('jemu/system/jaguar/native/') or (name.startswith('jemu/system/') and Path(name).suffix.lower() == '.mdv'):
                    excluded.append(name);continue
                result.writestr(entry, patched.pop(name).read_bytes() if name in patched else jar.read(entry))
            for name,path in patched.items():result.writestr(name,path.read_bytes())
            result.writestr('jemu/ui/rom-catalog.properties', (ROOT/'src/jemu/ui/rom-catalog.properties').read_bytes())
    os.replace(tmp, out/'JEMU.jar')
    with ZipFile(out/'JEMU.jar') as check:
        obsolete_api = [n for n in check.namelist() if n.endswith('.class') and
                        (b'java/applet/' in check.read(n) or b'javax/swing/JApplet' in check.read(n))]
        if obsolete_api:
            raise RuntimeError('Obsolete Applet API in compiled classes: ' + ', '.join(obsolete_api))

    copied = 0
    copied_paths = set()
    for path in (ROOT/'src').rglob('*'):
        if not path.is_file():continue
        relative = path.relative_to(ROOT/'src');name = relative.as_posix()
        if unused_resource(name, path.read_bytes()):continue
        if path.suffix == '.java' and relative.with_suffix('.class').as_posix() not in compiled_entries:continue
        if path.name.lower() == 'rom.key' or any(p.startswith('.') for p in relative.parts) or skip_media(name) or path.suffix.lower() in {'.class','.dll','.exe','.old','.7z','.zip','.pyc'}:continue
        if firmware_target(name):
            if path.suffix.lower() not in DOCS:continue
            try:path.read_bytes().decode('utf-8')
            except UnicodeDecodeError:continue
            if b'\x00' in path.read_bytes():continue
        dest = out/'src'/relative
        if dest.resolve()!=path.resolve():dest.parent.mkdir(parents=True, exist_ok=True);shutil.copy2(path,dest)
        copied_paths.add(relative.as_posix())
        copied += 1
    # Remove stale generated source exports that no longer belong to the build.
    for path in (out/'src').rglob('*'):
        if path.is_file() and path.relative_to(out/'src').as_posix() not in copied_paths:
            path.unlink()
    (out/'tools').mkdir(exist_ok=True)
    script = out/'tools'/Path(__file__).name
    if script.resolve()!=Path(__file__).resolve():shutil.copy2(__file__,script)
    if DIAGNOSTICS_FILE.is_file() and DIAGNOSTICS_FILE.resolve() != (out/'tools/excluded_diagnostics.json').resolve():
        shutil.copy2(DIAGNOSTICS_FILE, out/'tools/excluded_diagnostics.json')
    if UNUSED_FILE.is_file() and UNUSED_FILE.resolve() != (out/'tools/excluded_unused.json').resolve():
        shutil.copy2(UNUSED_FILE, out/'tools/excluded_unused.json')
    for name in ('LICENSE','LICENSE.txt','LICENSE.TXT','COPYING','COPYING.txt','NOTICE.txt'):
        if (ROOT/name).is_file() and (ROOT/name).resolve()!=(out/name).resolve():shutil.copy2(ROOT/name,out/name)
    (out/'Start_JEMU.bat').write_text('@echo off\ncd /d "%~dp0"\njava -jar JEMU.jar %*\n', encoding='ascii')
    (out/'start_jemu.sh').write_text('#!/bin/sh\ncd -- "$(dirname -- "$0")" || exit 1\nexec java -jar JEMU.jar "$@"\n',encoding='utf-8')
    (out/'README.txt').write_text('''JEMU - Release mit externen ROMs

Start: Start_JEMU.bat (Windows), sh start_jemu.sh (Linux/macOS), oder
       java -jar JEMU.jar aus diesem Ordner. Java 8 oder neuer.

JEMU.jar: Programm ohne eingebettete ROM-Dateien oder Spielmedien.
src/: Java-Sourcen und Programmressourcen ohne ROM-Dateien und Medien.
system/<system>/rom/: externe ROMs; Unterordner, z.B. pc486/rom/video,
muessen erhalten bleiben. ROMs werden zuerst neben dem JAR gesucht.
system/<system>/file/: eigene Programme/Spiele und freigegebene NC-Karten.
state/, save/ und ggf. hdd/: leer; keine persoenlichen Daten uebernommen.

Amiga: Kickstarts liegen gemeinsam in system/amiga/rom/.
Medien: system/amiga500/file/, system/amiga600/file/, system/amiga1200/file/.
Speicherstaende und Festplatten werden unter diesen vollstaendigen
Modellnamen abgelegt; 68030/68040 behalten eigene State-Ordner.
Die alten Entwicklungsordner a500/a1200 bleiben im Arbeitsprojekt erhalten.

Es wird keine persoenliche jemu.ini ausgeliefert; Einstellungen entstehen
beim ersten Verwenden. ROM-manifest.json dokumentiert Dateien und Pruefsummen.
Die ROMs sind absichtlich separat, nicht im Programm oder den Sourcen.

Erneuter Release-Build aus dem vollstaendigen Entwicklungsprojekt:
python tools/build_external_release.py --output release --jdk "Pfad zum JDK"
Die portable Kopie allein ist kein eigenstaendiges Build-System.
''',encoding='utf-8')
    for name in ('.editorconfig', 'SOURCE_STYLE_EN.md', 'SYSTEMS.md', 'CPC_SPEECH_EN.md', 'M4_NETWORK_EN.md', 'COMMAND_LINE_EN.md', 'ROM_SELECTOR_EN.md', 'ASSEMBLER_6502_EN.md', 'ASSEMBLER_Z80_EN.md', 'CASSETTE_EN.md', 'SHARP_MZ_EN.md', 'NKC_EN.md', 'AMSTRAD_NC_EN.md', 'PC386_EN.md', 'PLUS_VIDEO_EN.md', 'X86_DEBUG_EN.md', 'CBM2_EN.md', 'IEEE_DRIVES_EN.md', 'OSBORNE_EN.md', 'BASIC_WORKBENCH.md'):
        if (ROOT / name).is_file() and (ROOT / name).resolve() != (out / name).resolve():
            shutil.copy2(ROOT / name, out / name)
    for name in ('CloantoRomTest.java', 'RELEASE_README.md', 'JavaSourceFormatter.java',
                 'format_java_sources.py', 'java_file_descriptions.json'):
        source = ROOT / 'tools' / name
        target = out / 'tools' / name
        if source.is_file() and source.resolve() != target.resolve():
            shutil.copy2(source, target)
    for model in systems:
        for name in ('README.md', 'ATOMULATOR-LICENSE.txt'):
            source = ROOT / 'system' / model / name
            target = out / 'system' / model / name
            if source.is_file() and source.resolve() != target.resolve():
                shutil.copy2(source, target)
    manifest = {'source_files':copied,'systems':sorted(systems),'excluded_jar_entries':excluded,'conflicts':conflicts,
        'roms':[dict(path=i['path'].as_posix(),size=len(i['data']),sha256=hashlib.sha256(i['data']).hexdigest(),origin=i['origin']) for i in sorted(firmware.values(),key=lambda i:i['path'].as_posix())]}
    (out/'ROM-manifest.json').write_text(json.dumps(manifest,indent=2),encoding='utf-8')
    from release_rom_setup import prepare_release
    prepare_release(out, ROOT)
    copy_bundled_media(out, ROOT)
    for notice in (ROOT / "licenses").glob("*.txt"):
        target = out / "licenses" / notice.name
        if target.resolve() != notice.resolve(): shutil.copy2(notice, target)
    print('Release:',out,'ROM resources:',len(firmware),'source files:',copied,'excluded JAR entries:',len(excluded))


if __name__ == '__main__':main()
