/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Atari XL/XE hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import java.awt.*;
import java.awt.event.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.Drive;
import jemu.ui.*;
import jemu.util.diss.*;

public class Atari800XL extends Computer {
    public static final int PIXELS_PER_LINE = 456;
    public static final int LINES_PER_SCREEN = 312;
    public static final int CYCLES_PER_LINE = 114;
    public static final int CYCLES_PER_SECOND = 1773447;
    public static final int AUDIO_TEST = 0x40000000;

    public static final int VIEW_W = 336;
    public static final int VIEW_H = 240;
    public static final int VIEW_X = 88;
    public static final int VIEW_Y = 8;

    public static final int FIRST_VISIBLE_LINE = 8;
    public static final int LAST_VISIBLE_LINE = 247;

    public static final int NMI_DLI = 0x80;
    public static final int NMI_VBI = 0x40;
    public static final int NMI_RESET = 0x20;

    public static final int IRQ_TIMER_1 = 0x01;
    public static final int IRQ_TIMER_2 = 0x02;
    public static final int IRQ_TIMER_4 = 0x04;
    public static final int IRQ_SERIAL_OUT_DONE = 0x08;
    public static final int IRQ_SERIAL_OUT_NEED = 0x10;
    public static final int IRQ_SERIAL_IN_READY = 0x20;
    public static final int IRQ_OTHER_KEY = 0x40;
    public static final int IRQ_BREAK_KEY = 0x80;

    // WSYNC release bei Cycle 105 der Scanline
    protected static final int WSYNC_RELEASE_CYCLE = 105;

    protected MC6502 cpu = new MC6502(CYCLES_PER_SECOND);
    protected AtariMemory memory;
    protected ANTIC antic;
    protected GTIA gtia;
    protected POKEY pokey;
    protected PIA pia;
    protected AtariKeyboard keyboard;
    protected Disassembler disassembler = new Diss6502();
    protected SoundPlayer player;
    protected int audioAdd;
    protected int audioCount = 0;

    protected long nextScanlineCycle = CYCLES_PER_LINE;
    protected long scanlineStartCycle = 0;
    protected int currentScanline = 0;
    protected long wsyncReleaseCycle = Long.MAX_VALUE;

    public Atari800XL(String name) {
        super(name);
        keyboard = new AtariKeyboard();
        memory = new AtariMemory(this);
        gtia = new GTIA(this);
        pokey = new POKEY(this);
        pia = new PIA(this);
        antic = new ANTIC(this);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        player = SoundUtil.getSoundPlayer(false);
        if (player != null) {
            player.setFormat(SoundUtil.UPCM8);
            audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
        }
        setBasePath("axl");
    }

    @Override
    public void initialise() {
        byte[] osRom = getRom(romPath + "ATARIXL.ROM", 0x4000);
        memory.loadOsRom(osRom);
        byte[] basicRom = getRom(romPath + "ATARIBAS.ROM", 0x2000);
        memory.loadBasicRom(basicRom);
        if (player != null) {
            setTimer(player);
            player.play();
        }
        super.initialise();
    }

    public void reset(boolean disableBasic) {
        currentScanline = 0;
        audioCount = 0;
        wsyncReleaseCycle = Long.MAX_VALUE;
        scanlineStartCycle = 0;

        if (disableBasic) {
            gtia.setConsolDirect(gtia.readRegister(GTIA.IO_CONSOL) & ~0x04);
        } else {
            gtia.setConsolDirect(gtia.readRegister(GTIA.IO_CONSOL) | 0x04);
        }

        memory.hardReset();
        antic.reset();
        gtia.reset();
        pokey.reset();
        pia.reset();
        super.reset();
        nextScanlineCycle = cpu.getCycles() + CYCLES_PER_LINE;
        if (player != null) {
            player.resync();
        }
    }

    @Override
    public void reset() {
        reset(false);
    }

    @Override
    public void cycle() {
        long cpuCycle = cpu.getCycles();

        // WSYNC Release
        if (!cpu.isReady() && cpuCycle >= wsyncReleaseCycle) {
            wsyncReleaseCycle = Long.MAX_VALUE;
            cpu.setReady(true);
        }

        // Audio
        if (player != null) {
            audioCount += audioAdd;
            if (audioCount >= AUDIO_TEST) {
                audioCount -= AUDIO_TEST;
                pokey.writeAudio(player);
            }
        }

        // POKEY Timers
        pokey.tickTimers(cpuCycle);
        if (pokey.hasIRQ()) {
            cpu.setIRQ(1);
        } else {
            cpu.clearIRQ(1);
        }

        // DLI Check - cycle-genau
        byte[] ram = memory.getRam();
        long dliCycle = antic.getDliCycle();
        if (cpuCycle >= dliCycle) {
            ram[ANTIC.IO_NMIRES_NMIST] &= ~NMI_VBI; // Clear VBI flag
            ram[ANTIC.IO_NMIRES_NMIST] |= NMI_DLI; // Set DLI flag
            if ((ram[ANTIC.IO_NMIEN] & NMI_DLI) != 0) {
                cpu.nmi();
            }
            antic.clearDliCycle();
        }

        // Scanline Ende
        if (cpuCycle >= nextScanlineCycle) {
            endScanline();
        }
    }

    //        public void triggerWSYNC() {
    //        // CPU anhalten bis exakt zum BEGINN der nächsten Scanline (Cycle 0)
    //        // WSYNC_RELEASE_CYCLE = 105 wird NICHT mehr benötigt!
    //        wsyncReleaseCycle = nextScanlineCycle;
    //        cpu.setReady(false);
    //    }
    public void triggerWSYNC() {
        long cycleInScanline = cpu.getCycles() - scanlineStartCycle;

        if (cycleInScanline >= WSYNC_RELEASE_CYCLE - 1) {
            // Bereits am/nach Release-Punkt - warte bis nächste Scanline
            wsyncReleaseCycle = nextScanlineCycle + WSYNC_RELEASE_CYCLE;
        } else {
            // Release in dieser Scanline
            wsyncReleaseCycle = scanlineStartCycle + WSYNC_RELEASE_CYCLE;
        }
        cpu.setReady(false);
    }

    protected void endScanline() {
        byte[] ram = memory.getRam();

        // Render sichtbare Zeilen
        if (currentScanline >= FIRST_VISIBLE_LINE && currentScanline <= LAST_VISIBLE_LINE) {
            antic.renderScanline(currentScanline);
            gtia.renderPlayerMissiles(currentScanline);
        }

        // Scanline inkrementieren
        currentScanline++;

        // Speichere Start-Cycle der NEUEN Scanline
        scanlineStartCycle = nextScanlineCycle;
        nextScanlineCycle += CYCLES_PER_LINE;

        // VCOUNT aktualisieren (halbierte Scanline-Nummer)
        ram[ANTIC.IO_VCOUNT] = (byte) ((currentScanline >> 1) & 0xFF);

        // Clear DLI flag nach letzter sichtbarer Zeile
        if (currentScanline == LAST_VISIBLE_LINE + 1) {
            ram[ANTIC.IO_NMIRES_NMIST] &= ~NMI_DLI;
        }

        // VBI bei Zeile 249
        if (currentScanline == 248) {
            ram[ANTIC.IO_NMIRES_NMIST] &= ~NMI_DLI;
            ram[ANTIC.IO_NMIRES_NMIST] |= NMI_VBI;
            if ((ram[ANTIC.IO_NMIEN] & NMI_VBI) != 0) {
                cpu.nmi();
            }
            vSync();
        }

        // Frame Ende - Reset
        if (currentScanline >= LINES_PER_SCREEN) {
            currentScanline = 0;
            antic.startNewFrame();
            java.util.Arrays.fill(gtia.getVideoPriority(), 0);
            ram[ANTIC.IO_VCOUNT] = 0;
        }

        // Display List Fetch - mit dem Start-Cycle der AKTUELLEN Scanline
        // Das ist wichtig für die DLI-Cycle-Berechnung!
        antic.fetchDisplayList(currentScanline, scanlineStartCycle);

        // WSYNC Release Check (falls noch nicht durch cycle() behandelt)
        if (wsyncReleaseCycle != Long.MAX_VALUE && cpu.getCycles() >= wsyncReleaseCycle) {
            wsyncReleaseCycle = Long.MAX_VALUE;
            cpu.setReady(true);
        }
    }

    protected void vSync() {
        if (frameSkip == 0 && display != null) {
            gtia.updateDisplay();
            display.updateImage(true);
        }
        syncProcessor();
    }

    // ... Rest der Klasse bleibt unverändert ...

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(VIEW_W, VIEW_H);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return pokey.getDrive();
    }

    public int getBorderColor() {
        return 0;
    }

    public MC6502 getCPU() {
        return cpu;
    }

    public AtariMemory getAtariMemory() {
        return memory;
    }

    public ANTIC getANTIC() {
        return antic;
    }

    public GTIA getGTIA() {
        return gtia;
    }

    public POKEY getPOKEY() {
        return pokey;
    }

    public PIA getPIA() {
        return pia;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public jemu.core.device.memory.Memory getMemory() {
        return memory;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (gtia != null) {
            gtia.setDisplay(value);
        }
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        if (gtia != null) {
            gtia.setRendering(value == 0);
        }
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e, this);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e, this);
    }

    @Override
    public void displayLostFocus() {
        keyboard.releaseAll(this);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        String ln = name.toLowerCase();
        if (ln.endsWith(".xex")) {
            XexLoader.writeXexToAtr(data, name);
            byte[] atr = XexLoader.xexToAtr(data);
            if (atr != null) {
                pokey.loadDisk(atr, name);
            }
        } else if (ln.endsWith(".atr")) {
            pokey.loadDisk(data, name);
        }
        if (player != null) {
            player.resync();
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        if (player != null) {
            player.dispose();
        }
    }
}
