/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation of the Mattel Aquarius home computer (1983).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.aquarius;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import jemu.core.cpu.Processor;
import jemu.core.cpu.Z80;
import jemu.core.device.Computer;
import jemu.core.device.DeviceMapping;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissZ80;

/**
 * Emulation of the Mattel Aquarius home computer (1983).
 *
 * <p>Technical specs: - Zilog Z80A CPU @ 3.5 MHz (NTSC), 3.5469 MHz PAL-ish - 8 KB on-board
 * Microsoft BASIC ROM - 4 KB on-board RAM (screen/colour/system + user) - Memory-mapped character +
 * colour RAM at 0x3000-0x3FFF - TEA1002 colour encoder -> 40x25 text (320x200), 16 colours,
 * semigraphics - 1-bit software-driven sound on cassette/sound output (port $FC bit 0) - 6x8
 * keyboard matrix read via port $FF (high address byte = column select) - Vertical sync flag
 * readable on port $FD bit 0 - Optional 16K cartridge at 0xC000-0xFFFF (external bus, scrambled by
 * the "software lock" byte written to port $FF)
 *
 * <p>ROM expected at: jemu/system/aquarius/rom/aquarius.rom (8192 bytes).
 *
 * @author JEMU
 */
public class Aquarius extends Computer {

    // NTSC master-derived Z80 clock. A frame consists of 262 scan lines.
    protected static final int CYCLES_PER_SECOND = 3_579_545;
    protected static final int FRAMES_PER_SECOND = 60;
    protected static final int CYCLES_PER_FRAME = CYCLES_PER_SECOND / FRAMES_PER_SECOND;
    protected static final int LINES_PER_FRAME = 262;

    protected static final int AUDIO_TEST = 0x40000000;

    protected Z80 z80 = new Z80(CYCLES_PER_SECOND);
    protected AquariusMemory memory = new AquariusMemory();
    protected AquariusVideo video = new AquariusVideo(memory);
    protected AquariusKeyboard keyboard = new AquariusKeyboard();
    protected Disassembler disassembler = new DissZ80();

    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected int audioAdd;
    protected int audioCount;
    protected int soundBit = 0; // current level of port $FC D0 (1 = high)
    protected int soundByte = 0; // unsigned 8-bit PCM level (0 or 255 for 1-bit beeper)

    // Frame/vsync state
    protected int frameCycles = 0;
    protected boolean vsync = false; // D0 of port $FD (true during VBLANK)

    // Port state
    protected int lockPattern = 0x00; // port $FF (software lock)
    protected int printerBit = 1; // port $FE D0 (printer data, starts at 1 per spec)
    protected int mapperBit = 0; // port $FD D0 write (memory swap)

    // Virtual cassette: .CAQ images replayed bit-accurately through port $FC
    // bit 0, so the ROM's own CLOAD / CLOAD* routines parse them.
    protected AquariusTape tape = new AquariusTape();
    protected long totalCycles = 0; // absolute Z80 cycle counter for the tape

    public Aquarius(String name) {
        super(name);

        addDevice(video);
        addDevice(keyboard);

        // Register this computer as the catch-all for I/O ports so we can
        // handle $FC..$FF (and ignore all others by returning 0xFF).
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));

        z80.setMemoryDevice(this);
        z80.setCycleDevice(this);

        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
        player.setFormat(SoundUtil.UPCM8);

        setBasePath("aquarius");
    }

    // ---------------------------------------------------------------
    // Computer abstracts
    // ---------------------------------------------------------------
    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        try {
            if (display != null) {
                display.setBorderColor(0xFF000000);
            }
        } catch (Throwable t) {
            /* headless / no-display mode */ }
        return 0xFF000000;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize();
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    // ---------------------------------------------------------------
    // Init / reset
    // ---------------------------------------------------------------
    @Override
    public void initialise() {
        byte[] rom = getRom(romPath + "aquarius.rom");
        memory.setROM(rom);

        // Load the 2K character ROM. Accepted names: aqfont.rom or chars.rom.
        // If neither is found we still boot, but no glyphs will be visible.
        byte[] font = null;
        try {
            font = getRom(romPath + "chars.rom");
        } catch (RuntimeException re) {
            System.out.println(
                    "Aquarius: character ROM not found (aqfont.rom / chars.rom)"
                            + " - screen will be blank: "
                            + re.getMessage());
        }
        if (font != null) {
            video.setFontData(font);
        }

        // Provide the standard 16K RAM pack at 0x4000-0x7FFF. The ROM probes
        // RAM at every boot and sets MEMSIZ accordingly, so BASIC simply has
        // more memory available. Most tape games (CLOAD* machine code blocks
        // stored in a BASIC array) require this expansion.
        memory.setRamExpansion(16 * 1024);

        setTimer(player);
        super.initialise();

        showMessage("Mattel Aquarius\nZ80 @ 3.5 MHz\n20K RAM (16K pack)\nREADY");
    }

    @Override
    public void reset() {
        super.reset();
        frameCycles = 0;
        audioCount = 0;
        soundBit = 0;
        soundByte = 0;
        vsync = false;
        lockPattern = 0x00;
        printerBit = 1;
        mapperBit = 0;
        memory.reset();
        keyboard.reset();
        player.resync();
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }

    // ---------------------------------------------------------------
    // Emulation loop - called once per Z80 T-state
    // ---------------------------------------------------------------
    // Volume of the tape loading noise mixed into the audio output,
    // comparable to the CPC tape audio in JEMU (there: level >> 3 into PSG).
    protected static final int TAPE_VOLUME = 0x7f;

    @Override
    public void cycle() {
        frameCycles++;
        totalCycles++;

        // Audio: push sample at clock derived rate. The 1-bit beeper level
        // (port $FC writes) is mixed with the cassette input signal while a
        // tape is playing, so loading is audible like on the CPC.
        audioCount += audioAdd;
        if ((audioCount & AUDIO_TEST) != 0) {
            audioCount -= AUDIO_TEST;
            int sample = soundByte;
            if (tape.isPlaying(totalCycles)) {
                int level = tape.getCurrentLevel() * TAPE_VOLUME;
                sample -= level;
            }
            final int s = sample;
            try {
                player.writeMono(s);
            } catch (Throwable t) {
                /* ignore headless */ }
        }

        int line = (int) ((long) frameCycles * LINES_PER_FRAME / CYCLES_PER_FRAME);
        // The $FD input is low during blanking. Active video is lines 16..215.
        vsync = line < 16 || line >= 216;

        if (frameCycles >= CYCLES_PER_FRAME) {
            frameCycles -= CYCLES_PER_FRAME;
            if (frameSkip == 0) {
                video.renderFrame();
            }
            getBorderColor();
            if (timer != null) {
                syncProcessor();
            }
        }
    }

    // ---------------------------------------------------------------
    // Memory mapping (Computer is set as Z80's memory device)
    // ---------------------------------------------------------------
    @Override
    public int readByte(int address) {
        return memory.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        return memory.writeByte(address, value);
    }

    // ---------------------------------------------------------------
    // I/O ports
    // ---------------------------------------------------------------
    @Override
    public int readPort(int port) {
        // A8..A15 (the B register for IN r,(C)) select keyboard columns.
        int lo = port & 0xFF;
        int hi = (port >> 8) & 0xFF;
        switch (lo) {
            case 0xFC:
                // Cassette input on D0; D1-D7 not driven -> pull up (1).
                // The tape signal is generated from the queued .CAQ images.
                return tape.getLevel(totalCycles) | 0xFE;
            case 0xFD:
                return (vsync ? 0x00 : 0x01) | 0xFE;
            case 0xFE:
                // Printer CTS on D0. Pretend printer is always ready.
                return 0x01 | 0xFE;
            case 0xFF:
                // Keyboard rows D0-D5, selected by HIGH byte (B register).
                return keyboard.readRows(hi);
            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        int lo = port & 0xFF;
        value &= 0xFF;
        switch (lo) {
            case 0xFC:
                // Cassette/sound out on D0.
                soundBit = value & 0x01;
                soundByte = soundBit != 0 ? 0xFF : 0x00;
                break;
            case 0xFD:
                // Memory mapper (CP/M 16K swap) on D0.
                mapperBit = value & 0x01;
                memory.setCpmRemap(mapperBit != 0);
                break;
            case 0xFE:
                // Printer serial output on D0.
                printerBit = value & 0x01;
                break;
            case 0xFF:
                // Software-lock scrambler pattern.
                lockPattern = value;
                memory.setLock(value);
                break;
        }
        // 0xF0-0xF7 (low byte) are reserved for the Mini Expander
        // AY-3-8910 sound chip; for now we ignore writes there.
    }

    // ---------------------------------------------------------------
    // Keyboard
    // ---------------------------------------------------------------
    @Override
    public void keyPressed(KeyEvent e) {
        int k = e.getKeyCode();
        switch (k) {
            case KeyEvent.VK_F12:
                reset();
                return;
            case KeyEvent.VK_F11:
                // Reserved for future: toggle colour/bw
                return;
            case KeyEvent.VK_LEFT:
            case KeyEvent.VK_RIGHT:
            case KeyEvent.VK_UP:
            case KeyEvent.VK_DOWN:
                // Aquarius originally had no cursor keys; map to CTRL combos
                // by simulating them. Leave for now.
                return;
        }
        keyboard.keyPressed(k);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    public void emulate(int mode) {
        player.play();
        super.emulate(mode);
        player.stop();
    }

    // ---------------------------------------------------------------
    // UI helper (safe in headless mode)
    // ---------------------------------------------------------------
    protected void showMessage(String message) {
        try {
            if (display != null) {
                display.showMessage(10, 10, message);
            }
        } catch (Throwable t) {
            /* headless / no display */ }
    }

    // ---------------------------------------------------------------
    // File (.caq / .bin / .rom cartridge) loading
    // ---------------------------------------------------------------
    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        byte[] data = getFile(name);
        if (data == null) {
            return;
        }
        if (lower.endsWith(".rom") || lower.endsWith(".bin")) {
            // Assume cartridge ROM loaded at 0xC000
            memory.setCartridge(data);
            showMessage("Cartridge loaded (" + data.length + " bytes)\nReset to start");
            return;
        }
        if (lower.endsWith(".caq") || lower.endsWith(".taq")) {
            // A CAQ is the raw byte stream of the cassette, not a memory
            // image: it is queued on the virtual tape drive and replayed
            // through port $FC. The ROM's CLOAD / CLOAD* routines parse it,
            // exactly like on a real machine (and like MAME does it).
            String shortName = name;
            int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
            if (slash >= 0 && slash < name.length() - 1) {
                shortName = name.substring(slash + 1);
            }
            tape.insert(data, shortName);
            String msg =
                    "Tape inserted: "
                            + shortName
                            + "\n"
                            + (tape.getImageCount() > 1
                                    ? "queued as file #" + tape.getImageCount() + "\n"
                                    : "")
                            + "type CLOAD, then RUN";
            showMessage(msg);
            System.out.println(
                    "Aquarius: tape image '"
                            + shortName
                            + "' queued ("
                            + data.length
                            + " bytes, position #"
                            + tape.getImageCount()
                            + ")");
            return;
        }
        // Generic raw binary: load at 0x3901 (start of BASIC)
        int addr = 0x3901;
        for (byte b : data) {
            memory.writeByte(addr++, b & 0xFF);
        }
        player.resync();
    }

    /**
     * The virtual cassette with the queued .CAQ images. Multiple images are played back one after
     * another, like files recorded consecutively on a real tape: load the BASIC part first (CLOAD),
     * then the machine code part; the program picks it up itself via CLOAD* while running.
     */
    public AquariusTape getTape() {
        return tape;
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, tape::hasTape, "caq", "taq")
                .transport(null, null, tape::rewind, tape::clear)
                .status(
                        () ->
                                "Automatic cassette reader; queued files: "
                                        + String.join(", ", tape.getImageNames()));
    }
}
