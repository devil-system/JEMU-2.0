/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Atari ST hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

import jemu.util.diss.Diss68000;
import java.awt.*;
import java.awt.event.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

public class AtariST extends Computer implements InterruptAcknowledgeDevice {

    protected static final int MCLK_PAL = 32084988;
    protected static final int CPU_FREQ = 8010613;
    protected static final int YM_FREQ = 2002653;
    protected static final int MFP_TIMER_FREQ = 2457600;
    protected static final int SCANLINES_50HZ = 313;
    protected static final int SCANLINES_60HZ = 263;
    protected static final int CYCLES_PER_LINE_50 = 512;
    protected static final int CYCLES_PER_LINE_60 = 508;
    protected static final int AUDIO_TEST = 0x40000000;

    protected MC68000 cpu;
    protected STMemory memory;
    protected STShifter shifter;
    protected MFP68901 mfp;
    protected AY_3_8910 ym;
    protected WD1772 fdc;
    protected ACIA6850 ikbdAcia;
    protected ACIA6850 midiAcia;
    protected STKeyboard keyboard;
    protected STBlitter blitter;
    protected Disassembler disassembler;
    protected String tosRomName = "TOS100UK.IMG";

    private static final String TOS_PROPERTY = "jemu.atari_st.tos";
    private static final String[] TOS_CANDIDATES = {
        "TOS100UK.IMG", "TOS.ROM", "st.img", "TOSC.ROM", "TOSB.ROM", "emutos.img"
    };

    protected int nVBLs = 0;
    protected int nHBL = 0;
    protected int nScanlinesPerFrame = SCANLINES_50HZ;
    protected int nCyclesPerLine = CYCLES_PER_LINE_50;
    protected long cpuCycleCount = 0;
    protected int lineCycleCount = 0;
    protected int audioAdd;
    protected int audioCount = 0;
    protected long mfpClockAccum = 0;

    protected boolean vblPending = false;
    protected int currentIPL = 0;

    private static final int RAM_512K = STMemory.RAM_512K;
    private static final int RAM_1M = STMemory.RAM_1M;
    private static final int RAM_2M = STMemory.RAM_2M;
    private static final int RAM_4M = STMemory.RAM_4M;

    public AtariST(String name) {
        super(name);
        disassembler = new Diss68000();
        cpu = new MC68000(CPU_FREQ);
        memory = new STMemory(RAM_1M);
        shifter = new STShifter(this);
        mfp = new MFP68901(this);
        ym = new AY_3_8910();
        fdc = new WD1772(this);
        ikbdAcia = new ACIA6850("IKBD");
        midiAcia = new ACIA6850("MIDI");
        keyboard = new STKeyboard(this);
        blitter = new STBlitter(memory);

        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.setInterruptDevice(this);

        memory.setShifter(shifter);
        memory.setMFP(mfp);
        memory.setYM(ym);
        memory.setFDC(fdc);
        memory.setIKBDAcia(ikbdAcia);
        memory.setMidiAcia(midiAcia);
        memory.setBlitter(blitter);
        memory.setKeyboard(keyboard);

        audioAdd = ym.getSoundPlayer().getClockAdder(AUDIO_TEST, YM_FREQ);

        addDevice(shifter);
        addDevice(mfp);
        addDevice(ym);
        addDevice(fdc);
        addDevice(ikbdAcia);
        addDevice(midiAcia);

        setBasePath("atari_st");
    }

    @Override
    public void initialise() {
        loadConfiguredTOS();

        setTimer(ym.getSoundPlayer());
        super.initialise();
        keyboard.connectACIAInterrupt();
        ym.getSoundPlayer().play();
    }

    protected void loadConfiguredTOS() {
        String requested = System.getProperty(TOS_PROPERTY);
        if (requested == null || requested.trim().length() == 0) {
            requested = tosRomName;
        }

        byte[] tosRom = tryLoadTOS(requested);
        if (tosRom == null) {
            for (String candidate : TOS_CANDIDATES) {
                if (candidate.equalsIgnoreCase(requested)) continue;
                tosRom = tryLoadTOS(candidate);
                if (tosRom != null) {
                    requested = candidate;
                    break;
                }
            }
        }

        if (tosRom == null) {
            System.err.println("WARNING: No Atari ST TOS ROM found in " + romPath);
            return;
        }

        setTOSROM(requested, tosRom);
    }

    protected byte[] tryLoadTOS(String name) {
        try {
            return getRom(romPath + name);
        } catch (Throwable ex) {
            System.err.println(
                    "TOS ROM not usable: " + romPath + name + " (" + ex.getMessage() + ")");
            return null;
        }
    }

    protected void setTOSROM(String name, byte[] tosRom) {
        tosRomName = baseName(name);
        memory.setTOS(tosRom);
        System.out.println("TOS ROM loaded: " + tosRomName + " (" + tosRom.length + " bytes)");
        if (tosRom.length >= 8) {
            int ssp =
                    ((tosRom[0] & 0xFF) << 24)
                            | ((tosRom[1] & 0xFF) << 16)
                            | ((tosRom[2] & 0xFF) << 8)
                            | (tosRom[3] & 0xFF);
            int pc =
                    ((tosRom[4] & 0xFF) << 24)
                            | ((tosRom[5] & 0xFF) << 16)
                            | ((tosRom[6] & 0xFF) << 8)
                            | (tosRom[7] & 0xFF);
            System.out.println("TOS Header/Reset SSP: $" + String.format("%08X", ssp));
            System.out.println("TOS Header/Reset PC:  $" + String.format("%08X", pc));
        }
    }

    public void setTOSRomName(String name) {
        tosRomName = baseName(name);
    }

    public String getTOSRomName() {
        return tosRomName;
    }

    @Override
    public void reset() {
        cpuCycleCount = 0;
        lineCycleCount = 0;
        nVBLs = 0;
        nHBL = 0;
        audioCount = 0;
        mfpClockAccum = 0;
        vblPending = false;
        currentIPL = 0;

        memory.reset();
        shifter.reset();
        mfp.reset();
        ym.reset();
        fdc.reset();
        ikbdAcia.reset();
        midiAcia.reset();
        keyboard.reset();
        blitter.reset();
        ym.getSoundPlayer().resync();
        super.reset();
    }

    @Override
    public void dispose() {
        super.dispose();
        ym.getSoundPlayer().dispose();
    }

    @Override
    public void cycle() {
        cpuCycleCount++;
        lineCycleCount++;

        // MFP-Clock: 2.4576 MHz aus 8.01 MHz ableiten
        mfpClockAccum += MFP_TIMER_FREQ;
        while (mfpClockAccum >= CPU_FREQ) {
            mfpClockAccum -= CPU_FREQ;
            mfp.clockTimers();
        }

        // YM2149 läuft mit CPU/4
        if ((cpuCycleCount & 3) == 0) {
            ym.cycle();
            if ((audioCount += audioAdd) >= AUDIO_TEST) {
                ym.writeAudio();
                audioCount -= AUDIO_TEST;
            }
        }

        // FDC läuft langsamer
        if ((cpuCycleCount & 7) == 0) {
            fdc.cycle();
        }

        // HBL-Timing
        if (lineCycleCount >= nCyclesPerLine) {
            lineCycleCount -= nCyclesPerLine;
            endHBL();
            nHBL++;
            if (nHBL >= nScanlinesPerFrame) {
                endVBL();
            }
            startHBL();
        }
    }

    protected void endHBL() {
        shifter.renderScanline(nHBL);
        mfp.onHBL(shifter.isDisplayLine(nHBL));
        keyboard.processCycle();
        updateIPL();
    }

    protected void startHBL() {
        shifter.startScanline(nHBL);
    }

    protected void endVBL() {
        nHBL = 0;
        nVBLs++;

        vblPending = true;
        updateIPL();

        if (frameSkip == 0 && display != null) {
            display.updateImage(true);
        }
        syncProcessor();
    }

    protected void updateIPL() {
        int newIPL = 0;
        if (vblPending) {
            newIPL = Math.max(newIPL, 4);
        }
        if (newIPL != currentIPL) {
            currentIPL = newIPL;
            cpu.setIPL(currentIPL);
        }
    }

    public int acknowledgeInterrupt(int level) {
        switch (level) {
            case 2:
                cpu.setIPL(0);
                currentIPL = 0;
                return -1;

            case 4:
                vblPending = false;
                cpu.setIPL(0);
                currentIPL = 0;
                updateIPL();
                return -1;

            case 6:
                int vector = mfp.acknowledgeInterrupt();
                updateIPL();
                return vector;

            default:
                cpu.setIPL(0);
                currentIPL = 0;
                return -1;
        }
    }

    public void requestInterrupt(int level) {
        if (level > currentIPL) {
            currentIPL = level;
            cpu.setIPL(level);
        }
    }

    public void clearInterruptRequest(int level) {
        if (level == currentIPL) {
            if (vblPending && currentIPL <= 4) {
                currentIPL = 4;
                cpu.setIPL(4);
            } else {
                currentIPL = 0;
                cpu.setIPL(0);
            }
        }
    }

    // ------------------------------------------------------------------
    // Display – leitet das Display auch an die Maus weiter
    // ------------------------------------------------------------------

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (shifter != null) shifter.setDisplay(value);
        if (keyboard != null && keyboard.getMouse() != null) {
            keyboard.getMouse().setDisplay(value);
        }
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return shifter.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? new Dimension(2, 2) : new Dimension(1, 1);
    }

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode());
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
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null || data.length == 0) return;
        String upper = name.toUpperCase();

        if ((upper.endsWith(".ROM") || upper.endsWith(".IMG")) && looksLikeTOS(data)) {
            setTOSROM(name, data);
            reset();
            return;
        }

        if (upper.endsWith(".ST") || upper.endsWith(".MSA") || upper.endsWith(".DIM")) {
            STDiscImage disc = new STDiscImage(name, data);
            fdc.insertDisk(0, disc);
            return;
        }

        if (upper.endsWith(".PSI") || upper.endsWith(".QED")) {
            System.err.println("Atari ST media format not supported yet: " + name);
        }
    }

    protected boolean looksLikeTOS(byte[] data) {
        if (data.length < 8) return false;
        int pc =
                ((data[4] & 0xFF) << 24)
                        | ((data[5] & 0xFF) << 16)
                        | ((data[6] & 0xFF) << 8)
                        | (data[7] & 0xFF);
        int pcBase = pc & 0x00FF0000;
        if ((data[0] & 0xFF) == 0x60 && (pcBase == 0x00FC0000 || pcBase == 0x00E00000)) {
            return true;
        }
        return data.length == 192 * 1024 || data.length == 256 * 1024 || data.length == 512 * 1024;
    }

    protected String baseName(String name) {
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return slash >= 0 ? name.substring(slash + 1) : name;
    }

    @Override
    public STMemory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public int getHBL() {
        return nHBL;
    }

    public int getVBLs() {
        return nVBLs;
    }

    public int getBorderColor() {
        int col = shifter.getBorderColor();
        if (display != null) display.setBorderColor(col);
        return col;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int readPort(int port) {
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {}
}
