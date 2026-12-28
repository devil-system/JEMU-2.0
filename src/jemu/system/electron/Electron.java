/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Acorn Electron computer using the reusable JEMU MC6502 and a dedicated Electron
 *               ULA/memory path.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import jemu.core.cpu.MC6502;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.WD1770;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.Diss6502;

/**
 * Acorn Electron computer using the reusable JEMU MC6502 and a dedicated Electron ULA/memory path.
 * It is intentionally not registered in Computer.COMPUTERS; callers may add their own system entry.
 */
public class Electron extends Computer {

    public static final int CPU_CLOCK = 2_000_000;
    private static final int FRAME_IRQ = 1;

    // Loading a disk through the JEMU UI stops the machine briefly.  After it
    // resumes, type the matching filing-system command through the normal
    // Electron keyboard matrix instead of changing MOS workspace directly.
    // This keeps DFS/ADFS selection on the same event path as real hardware.
    private static final int AUTO_COMMAND_DELAY = 1000000;
    private static final int AUTO_KEY_HOLD = 100000;
    private static final int AUTO_KEY_GAP = 60000;
    private String autoCommand;
    private int autoCommandIndex;
    private int autoCommandPhase;
    private int autoCommandCounter;
    private int autoKeyCode;
    private boolean autoShiftHeld;

    protected final MC6502 cpu = (MC6502) addDevice(new MC6502(CPU_CLOCK));
    protected final ElectronMemory memory = (ElectronMemory) addDevice(new ElectronMemory());
    protected final ElectronKeyboard keyboard =
            (ElectronKeyboard) addDevice(new ElectronKeyboard());
    protected final ElectronSound sound = (ElectronSound) addDevice(new ElectronSound());
    protected final ElectronVideo video = (ElectronVideo) addDevice(new ElectronVideo(memory));
    protected final ElectronULA ula = (ElectronULA) addDevice(new ElectronULA());
    protected final ElectronTape tape = new ElectronTape();
    protected final ElectronJoystick joystick = new ElectronJoystick();
    protected final WD1770 floppy = (WD1770) addDevice(new WD1770());
    // The Plus 3 drive mechanism is double-sided.  A single-sided image
    // simply exposes no sectors on head 1; keeping the drive itself
    // double-sided is necessary for DSD/ADL images.
    protected final Drive[] floppies = {new Drive(2), new Drive(2)};
    protected int floppyControl;
    protected final Disassembler disassembler = new Diss6502();
    private boolean cartridgeBootPending;

    public Electron(String name) {
        super(name);
        // Connect the public Electron drives to the WD1770.  Without this
        // registration the controller can be selected and addressed, but it
        // always reports an empty drive to the filing-system ROM.
        floppy.setDrive(0, floppies[0]);
        floppy.setDrive(1, floppies[1]);
        ula.connect(
                memory,
                keyboard,
                video,
                sound,
                new Runnable() {
                    @Override
                    public void run() {
                        if (ula.isIRQ()) cpu.setIRQ(FRAME_IRQ);
                        else cpu.clearIRQ(FRAME_IRQ);
                    }
                });
        tape.connect(ula);
        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);
        setBasePath("electron");
    }

    /** Convenience constructor for focused, headless tests. */
    public Electron() {
        this("ELECTRON");
    }

    @Override
    public void initialise() {
        memory.setOSROM(getRom(romPath + "os100.rom"));
        byte[] basic = getRom(romPath + "Basic2.rom");
        // ElectronFpga's ROM image places BASIC in both slots 10 and 11.
        memory.loadSidewaysROM(10, basic);
        memory.loadSidewaysROM(11, basic);
        // Plus 3 disk ROM layout used by the Electron/Elkulator references:
        // ACP 1770 DFS in slot 3 and Plus 3 ADFS in slot 15.
        memory.loadSidewaysROM(3, getRom(romPath + "acp_dfs_2_20.rom"));
        // The Plus 1 ROM supplies the OS ADVAL/analogue interface used by
        // joystick-aware Electron software.  Its hardware registers are
        // emulated by ElectronJoystick at FC70/FC72.  AP2 advertises both a
        // service and a language entry (type C0); this expansion is a service
        // device in JEMU, so suppress only its language flag.  Otherwise the
        // Plus 1 ROM at slot 12 would win the Electron's highest-language-ROM
        // selection and hide a language cartridge in slot 0/1.
        byte[] plus1 = getRom(romPath + "pres_ap2_v1_23.rom");
        plus1[6] &= (byte) 0xbf;
        memory.loadSidewaysROM(12, plus1);
        // ACP DFS uses expansion workspace in its sideways bank (B400+).
        // Match Elkulator's writable DFS bank; BASIC/ADFS remain read-only.
        memory.setSidewaysWritable(3, true);
        memory.loadSidewaysROM(15, getRom(romPath + "plus3_adfs.rom"));
        // DFS is the default expansion.  ADFS is enabled only when an
        // ADFS image is inserted, so its higher ROM priority cannot take
        // over the normal SSD/DSD startup.
        memory.setSidewaysROMEnabled(15, false);
        setTimer(sound.getSoundPlayer());
        super.initialise();
        SoundPlayer player = sound.getSoundPlayer();
        if (player != null) player.play();
    }

    @Override
    public void reset() {
        releaseAutoKey();
        if (memory.hasCartridge()) {
            memory.setSidewaysROMEnabled(12, false);
            memory.setSidewaysROMEnabled(15, false);
            cartridgeBootPending = true;
        } else {
            memory.setSidewaysROMEnabled(12, true);
            cartridgeBootPending = false;
        }
        if (autoCommand != null) {
            autoCommandIndex = 0;
            autoCommandPhase = 0;
            autoCommandCounter = AUTO_COMMAND_DELAY;
        }
        memory.reset();
        keyboard.reset();
        sound.reset();
        joystick.reset();
        floppy.reset();
        floppyControl = 0;
        ula.reset();
        super.reset();
    }

    @Override
    public void dispose() {
        releaseAutoKey();
        // Stop WD1770 motor/seek loops before the host audio device closes.
        floppy.reset();
        super.dispose();
        sound.dispose();
    }

    @Override
    public void cycle() {
        // Keep the Plus 1 service ROM out of the MOS reset/language scan so
        // that a cartridge language ROM can start.  Once the CPU has entered
        // the cartridge language entry, restore the fitted service ROM; the
        // Plus 1 ADC/ADVAL support is then available during the game.
        if (cartridgeBootPending
                && memory.hasCartridge()
                && cpu.getPC() >= 0x8000
                && cpu.getPC() < 0xc000
                && (memory.getRomLatch() & 0x0f) < 2) {
            memory.setSidewaysROMEnabled(12, true);
            cartridgeBootPending = false;
        }
        // One nominal 2 MHz CPU cycle corresponds to eight ULA pixel clocks.
        // Advance the tape at the same granularity so a cassette edge cannot
        // be skipped between two larger ULA tick calls.
        for (int i = 0; i < 8; i++) {
            tape.tick(1);
            ula.tick(1);
        }
        sound.cycle();
        sound.setTape(tape.getNoise());
        joystick.tick(8);
        floppy.cycle();
        serviceAutoCommand();
        if (ula.consumeFrameReady()) {
            video.fillBorder();
            vSync();
        }
    }

    public void vSync() {
        if (display != null) {
            if (frameSkip == 0) updateDisplay(false);
            syncProcessor();
        }
    }

    @Override
    public final int readByte(int address) {
        address &= 0xffff;
        if (ula.isKeyboardWindow(address)) {
            return ula.readKeyboard(address);
        }
        if (isFloppyRegister(address)) {
            return readFloppy(address);
        }
        if (address == 0xfc70 || address == 0xfc72) {
            return joystick.read(address);
        }
        if (address >= 0xfc00 && address < 0xff00) {
            return ula.read(address);
        }
        int result = memory.readByte(address);
        if (ula.needsBusWait(address)) {
            // The CPU bus is nominally 2 MHz, but standard Electron RAM and
            // FCxx-FExx I/O are serviced on its 1 MHz path.  Count the lost
            // phase as a genuine CPU cycle so ULA/video/audio stay aligned.
            cpu.cycle();
        }
        return result;
    }

    @Override
    public final int writeByte(int address, int value) {
        address &= 0xffff;
        if (isFloppyRegister(address)) {
            writeFloppy(address, value);
            if (ula.needsBusWait(address)) cpu.cycle();
            return value & 0xff;
        }
        if (address == 0xfc70) {
            joystick.write(value);
            if (ula.needsBusWait(address)) cpu.cycle();
            return value & 0xff;
        }
        if (address >= 0xfc00 && address < 0xff00) {
            ula.write(address, value);
            if (ula.needsBusWait(address)) cpu.cycle();
            return value & 0xff;
        }
        int result = memory.writeByte(address, value);
        if (ula.needsBusWait(address)) cpu.cycle();
        return result;
    }

    private boolean isFloppyRegister(int address) {
        return (address & 0xfff8) == 0xfcc0;
    }

    private int readFloppy(int address) {
        // FCC0 is the Plus 3 control latch and is write-only.  The WD1770
        // register file occupies FCC4-FCC7.
        if (address < 0xfcc4) return 0xfe;
        return floppy.readPort(address - 0xfcc4);
    }

    private void writeFloppy(int address, int value) {
        if (Boolean.getBoolean("electron.diskTrace"))
            System.out.printf(
                    "ELK FDC %04X=%02X pc=%04X slot=%d%n",
                    address, value & 255, cpu.getProgramCounter(), memory.getRomLatch());
        if (address == 0xfcc0) {
            floppyControl = value & 0xff;
            // Plus 3 FCC0: bit 0 selects drive 0, bit 1 drive 1,
            // bit 2 selects the side and bit 3 selects density.  The
            // remaining control bits are not used by the Plus 3's WD1770
            // data path; in particular, do not reset the controller merely
            // because bit 5 is clear while the ROM is selecting a drive.
            int drive = (floppyControl & 0x02) != 0 ? 1 : 0;
            int head = (floppyControl & 0x04) != 0 ? 1 : 0;
            floppy.selectDrive(drive, head);
            floppies[drive].setHead(head);
        } else if (address >= 0xfcc4) {
            floppy.writePort(address - 0xfcc4, value);
        }
    }

    @Override
    public void setDisplay(Display display) {
        super.setDisplay(display);
        video.setDisplay(display);
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        video.setRendering(value == 0);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize();
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1X2;
    }

    @Override
    public void updateDisplay(boolean wait) {
        if (display != null) {
            display.setStretchToScale(true);
            display.setSourceRect(null);
            // The normal JEMU B/fake-border path surrounds the 640x256
            // Electron raster.  Keep its colour synchronized with ULA ink 0
            // before every frame (the colour can be reprogrammed via FE08).
            getBorderColor();
            display.updateImage(wait);
        }
    }

    @Override
    public int getBorderColor() {
        int color = video.getPalette(0);
        if (display != null) display.setBorderColor(color);
        return color;
    }

    @Override
    public void setPalette(int index) {
        // Electron palette is programmed by ULA writes at FE08-FE0F.
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    public ElectronMemory getElectronMemory() {
        return memory;
    }

    public ElectronKeyboard getKeyboard() {
        return keyboard;
    }

    public ElectronULA getULA() {
        return ula;
    }

    public ElectronVideo getVideo() {
        return video;
    }

    public ElectronSound getSound() {
        return sound;
    }

    public ElectronJoystick getJoystick() {
        return joystick;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        if (joystick.keyPressed(e.getKeyCode())) return;
        keyboard.keyPressed(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (joystick.keyReleased(e.getKeyCode())) return;
        keyboard.keyReleased(e.getKeyCode(), e.getKeyLocation());
    }

    /**
     * Queue the MOS command needed to select the filing system for a newly inserted image. The
     * command is entered through the keyboard matrix so the ROM performs its normal service-call
     * and workspace initialisation.
     */
    private void queueFilingSystemCommand(String formatName, int imageLength) {
        String lower = formatName.toLowerCase(java.util.Locale.ROOT);
        String command;
        if (lower.endsWith(".ssd") || lower.endsWith(".dsd")) {
            command = "*FX143,18,4";
        } else if (lower.endsWith(".adf") || lower.endsWith(".adl")) {
            command = "*ADFS";
        } else if (imageLength == 640 * 1024 || imageLength == 800 * 1024) {
            command = "*ADFS";
        } else if (imageLength <= 400 * 1024) {
            command = "*FX143,18,4";
        } else {
            return;
        }

        releaseAutoKey();
        // Never unmap a filing-system ROM while MOS may still execute it.
        // Explicit selection avoids the ambiguous *DISC command when both
        // extensions are present.
        if (command.equals("*ADFS")) {
            memory.setSidewaysROMEnabled(3, false);
            memory.setSidewaysROMEnabled(15, true);
        } else {
            memory.setSidewaysROMEnabled(3, true);
            memory.setSidewaysROMEnabled(15, false);
        }
        autoCommand = command + "\r";
        autoCommandIndex = 0;
        autoCommandPhase = 0;
        autoCommandCounter = AUTO_COMMAND_DELAY;
        autoKeyCode = 0;
        autoShiftHeld = false;
        System.out.println("Electron filing system: scheduling " + command);
    }

    private void serviceAutoCommand() {
        if (autoCommand == null) return;
        if (autoCommandCounter > 0) {
            autoCommandCounter--;
            return;
        }

        if (autoCommandPhase == 0) {
            autoCommandPhase = 1;
        } else if (autoCommandPhase == 1) {
            char value = autoCommand.charAt(autoCommandIndex);
            autoKeyCode = keyCodeForCommand(value);
            if (value == '*') {
                keyboard.keyPressed(KeyEvent.VK_SHIFT, KeyEvent.KEY_LOCATION_UNKNOWN);
                autoShiftHeld = true;
            }
            keyboard.keyPressed(autoKeyCode, KeyEvent.KEY_LOCATION_UNKNOWN);
            autoCommandPhase = 2;
            autoCommandCounter = AUTO_KEY_HOLD;
        } else if (autoCommandPhase == 2) {
            boolean commandEnded = autoKeyCode == KeyEvent.VK_ENTER;
            releaseAutoKey();
            autoCommandPhase = 3;
            // A filing-system command can continue paging ROMs and updating
            // MOS vectors after RETURN has been released.  Do not start the
            // next automatic command while that service call is still live.
            autoCommandCounter = commandEnded ? AUTO_COMMAND_DELAY : AUTO_KEY_GAP;
        } else {
            autoCommandIndex++;
            if (autoCommandIndex >= autoCommand.length()) {
                autoCommand = null;
                autoCommandPhase = 0;
                autoCommandCounter = 0;
            } else {
                autoCommandPhase = 1;
            }
        }
    }

    private int keyCodeForCommand(char value) {
        // On the Electron matrix '*' is produced with SHIFT+quote.  It is
        // not the PC-style SHIFT+8 combination.
        if (value == '*') return KeyEvent.VK_QUOTE;
        if (value == '\r') return KeyEvent.VK_ENTER;
        switch (value) {
            case 'A':
                return KeyEvent.VK_A;
            case 'C':
                return KeyEvent.VK_C;
            case 'D':
                return KeyEvent.VK_D;
            case 'F':
                return KeyEvent.VK_F;
            case 'I':
                return KeyEvent.VK_I;
            case 'S':
                return KeyEvent.VK_S;
            case 'X':
                return KeyEvent.VK_X;
            case ' ':
                return KeyEvent.VK_SPACE;
            case ',':
                return KeyEvent.VK_COMMA;
            case '0':
                return KeyEvent.VK_0;
            case '1':
                return KeyEvent.VK_1;
            case '2':
                return KeyEvent.VK_2;
            case '3':
                return KeyEvent.VK_3;
            case '4':
                return KeyEvent.VK_4;
            case '8':
                return KeyEvent.VK_8;
            default:
                throw new IllegalArgumentException(
                        "Unsupported Electron auto-command key: " + value);
        }
    }

    private void releaseAutoKey() {
        if (autoKeyCode != 0) {
            keyboard.keyReleased(autoKeyCode, KeyEvent.KEY_LOCATION_UNKNOWN);
            autoKeyCode = 0;
        }
        if (autoShiftHeld) {
            keyboard.keyReleased(KeyEvent.VK_SHIFT, KeyEvent.KEY_LOCATION_UNKNOWN);
            autoShiftHeld = false;
        }
    }

    /** Load an Electron DFS/ADFS raw disc into drive 0. */
    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] image = getFile(name);
        if (image == null || image.length == 0) {
            throw new java.io.IOException("Cannot load Electron image: " + name);
        }
        String lowerName = name.toLowerCase(java.util.Locale.ROOT);
        if (lowerName.endsWith(".bin") || lowerName.endsWith(".rom")) {
            byte[] pairedImage = combineTwoPartCartridge(name, image);
            memory.loadCartridge(pairedImage);
            // A fitted Plus 1 is a service ROM.  Its MOS service startup
            // claims the reset/language pass before a cartridge language ROM
            // can start.  Hide only the ROM service during this boot pass;
            // cycle() restores it after the cartridge language entry has
            // started, so Plus 1 ADC/ADVAL support remains available during
            // the game.  The cartridge mapping itself is unchanged.
            memory.setSidewaysROMEnabled(12, false);
            memory.setSidewaysROMEnabled(15, false);
            cartridgeBootPending = true;
            System.out.println(
                    "Electron cartridge: "
                            + pairedImage.length
                            + " bytes loaded into ROM slot(s) 2/3");
            reset();
            return;
        }
        if (lowerName.endsWith(".uef") || lowerName.endsWith(".csw")) {
            memory.clearCartridge();
            memory.setSidewaysROMEnabled(12, true);
            cartridgeBootPending = false;
            tape.load(image, name);
            System.out.println(
                    "Electron tape: "
                            + name
                            + " loaded (UEF/CSW pulse playback; type *TAPE then CHAIN\"\")");
            reset();
            return;
        }
        memory.clearCartridge();
        memory.setSidewaysROMEnabled(12, true);
        cartridgeBootPending = false;
        ImageData loaded = unwrapZipImage(image, name);
        ElectronDiscImage disc = createDiscImage(name, loaded.data, loaded.formatName);
        Drive drive = floppies[0];
        drive.setDisc(disc.getHeads() == 1 ? Drive.HEAD_0 : Drive.BOTH_HEADS, disc);
        drive.setHead(0);
        // Keep disk images passive on insertion.  They boot correctly without
        // an automatic filing-system command; callers may type commands.
        // queueFilingSystemCommand(loaded.formatName, loaded.data.length);
    }

    /**
     * Combine the standard two-file cartridge form used by Electron software lists. The files named
     * *_1 and *_2 are the upper and lower ROMs respectively; the cartridge bus presents the lower
     * ROM first (slot 2) and the upper ROM second (slot 3). Thus the combined order is _2 + _1. If
     * the sibling is absent, the selected file remains a normal raw ROM.
     */
    private byte[] combineTwoPartCartridge(String name, byte[] selected)
            throws java.io.IOException {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot < 0 || !(lower.endsWith(".rom") || lower.endsWith(".bin"))) {
            return selected;
        }
        int suffix = lower.lastIndexOf("_1", dot);
        int suffix2 = lower.lastIndexOf("_2", dot);
        int marker = Math.max(suffix, suffix2);
        if (marker < 0 || marker + 2 != dot) {
            return selected;
        }

        String first = name.substring(0, marker) + "_1" + name.substring(dot);
        String second = name.substring(0, marker) + "_2" + name.substring(dot);
        byte[] upper = getFile(first);
        byte[] lowerRom = getFile(second);
        if (upper == null || lowerRom == null || upper.length == 0 || lowerRom.length == 0) {
            return selected;
        }
        if ((upper.length & 0x1fff) != 0
                || (lowerRom.length & 0x1fff) != 0
                || upper.length + lowerRom.length > 0x8000) {
            throw new java.io.IOException("Invalid two-part Electron cartridge ROM size");
        }

        byte[] combined = new byte[upper.length + lowerRom.length];
        System.arraycopy(lowerRom, 0, combined, 0, lowerRom.length);
        System.arraycopy(upper, 0, combined, lowerRom.length, upper.length);
        System.out.println("Electron cartridge pair: " + first + " + " + second);
        return combined;
    }

    private static final class ImageData {
        final byte[] data;
        final String formatName;

        ImageData(byte[] data, String formatName) {
            this.data = data;
            this.formatName = formatName;
        }
    }

    private ImageData unwrapZipImage(byte[] image, String formatName) throws java.io.IOException {
        if (image.length < 4
                || (image[0] & 0xff) != 0x50
                || (image[1] & 0xff) != 0x4b
                || (image[2] & 0xff) != 0x03
                || (image[3] & 0xff) != 0x04) {
            return new ImageData(image, formatName);
        }
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(image));
        ZipEntry entry;
        do {
            entry = zip.getNextEntry();
        } while (entry != null && entry.isDirectory());
        if (entry == null) {
            zip.close();
            return new ImageData(image, formatName);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = zip.read(buffer)) != -1) out.write(buffer, 0, count);
        String entryName = entry.getName();
        zip.close();
        return new ImageData(out.toByteArray(), entryName);
    }

    private ElectronDiscImage createDiscImage(String name, byte[] image, String formatName)
            throws java.io.IOException {
        String lower = formatName.toLowerCase(java.util.Locale.ROOT);
        int heads;
        int sectors;
        int sectorSize;
        if (lower.endsWith(".ssd")) {
            heads = 1;
            sectors = 10;
            sectorSize = 256;
        } else if (lower.endsWith(".dsd")) {
            heads = 2;
            sectors = 10;
            sectorSize = 256;
        } else if (lower.endsWith(".adl")) {
            heads = 2;
            sectors = 16;
            sectorSize = 256;
        } else if (lower.endsWith(".adf")) {
            if (image.length > 700 * 1024) {
                heads = 2;
                sectors = 5;
                sectorSize = 1024;
            } else {
                heads = 1;
                sectors = 16;
                sectorSize = 256;
            }
        } else {
            // Match Elkulator's size-based fallback for images without a
            // conventional extension.
            if (image.length == 800 * 1024) {
                heads = 2;
                sectors = 5;
                sectorSize = 1024;
            } else if (image.length == 640 * 1024) {
                heads = 2;
                sectors = 16;
                sectorSize = 256;
            } else if (image.length <= 200 * 1024) {
                heads = 1;
                sectors = 10;
                sectorSize = 256;
            } else if (image.length <= 400 * 1024) {
                heads = 2;
                sectors = 10;
                sectorSize = 256;
            } else {
                throw new java.io.IOException("Unknown Electron disc image size: " + image.length);
            }
        }
        ElectronDiscImage disc = new ElectronDiscImage(name, image, heads, sectors, sectorSize);
        System.out.println(
                "Electron disc geometry: "
                        + disc.getTracks()
                        + " tracks, "
                        + heads
                        + " head(s), "
                        + sectors
                        + " sectors/track, "
                        + sectorSize
                        + " bytes/sector"
                        + " ("
                        + image.length
                        + " bytes loaded)");
        return disc;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return floppies;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, tape::isInserted, "uef", "csw")
                .transport(
                        () -> tape.setPaused(false),
                        () -> tape.setPaused(true),
                        tape::rewind,
                        tape::eject)
                .name(tape::getImageName)
                .progress(tape::getProgress)
                .status(
                        () ->
                                tape.isPaused()
                                        ? "Paused"
                                        : ula.isMotorOn()
                                                ? "Playing / motor on"
                                                : "Ready / software-controlled motor");
    }
}
