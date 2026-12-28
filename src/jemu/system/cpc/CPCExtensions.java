/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Common external bus for classic CPC and Plus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.Dimension;
import java.io.IOException;
import jemu.core.device.Device;
import jemu.core.device.DeviceMapping;
import jemu.core.device.Computer;
import jemu.core.cpu.Z80;
import jemu.ui.Display;

/** Common external bus for classic CPC and Plus. Disabled devices float high. */
public final class CPCExtensions extends Device {
    public final CPCDos cpcDos;
    public final jemu.system.amiga.HardDriveSound storageSound =
            new jemu.system.amiga.HardDriveSound();
    private final jemu.core.device.storage.floppy.Drive storageLED =
            new jemu.core.device.storage.floppy.Drive(1) {
                @Override
                public boolean isHardDisk() {
                    return true;
                }

                @Override
                public String getName() {
                    return m4.isEnabled() ? "M4 HDD activity" : "CPCDOS HDD activity";
                }
            };
    private volatile long storageActiveUntil;
    private boolean storageVisible;

    private void storageActivity() {
        storageActiveUntil = System.nanoTime() + 150000000L;
    }

    public jemu.core.device.storage.floppy.Drive[] activityDrives(
            jemu.core.device.storage.floppy.Drive[] floppy) {
        boolean enabled = m4.isEnabled() || cpcDos.isEnabled();
        int n = floppy == null ? 0 : floppy.length;
        jemu.core.device.storage.floppy.Drive[] result =
                new jemu.core.device.storage.floppy.Drive[n + (enabled ? 1 : 0)];
        if (n > 0) System.arraycopy(floppy, 0, result, 0, n);
        if (enabled) result[n] = storageLED;
        return result;
    }

    public final M4Board m4 = new M4Board();
    public final CPCDac dac = new CPCDac();
    public final CPCSpeech speech = new CPCSpeech();
    public final Symbiface2 sf2 = new Symbiface2();
    public final CPCV9990 v9990 = new CPCV9990();

    public enum DisplaySource {
        AUTOMATIC,
        CPC,
        V9990
    }

    private boolean v9990Stretched;

    public boolean isV9990Stretched() {
        return v9990Stretched;
    }

    public void setV9990Stretched(boolean value) {
        v9990Stretched = value;
    }

    private DisplaySource displaySource = DisplaySource.AUTOMATIC;

    public DisplaySource getDisplaySource() {
        return displaySource;
    }

    public void setDisplaySource(DisplaySource source) {
        if (source == null) throw new IllegalArgumentException("Display source");
        displaySource = source;
    }

    public boolean isV9990Displayed() {
        return v9990.isEnabled()
                && displaySource != DisplaySource.CPC
                && (displaySource == DisplaySource.V9990 || v9990.isOutputActive());
    }

    private final Computer computer;
    private final CPCZ80 cpu;

    public CPCExtensions(Computer computer, CPCZ80 cpu) {
        super("CPC expansion bus");
        this.computer = computer;
        this.cpu = cpu;
        m4.setCPU(cpu);
        cpcDos = new CPCDos(computer);
        m4.setActivityListener(this::storageActivity);
        cpcDos.setActivityListener(this::storageActivity);
        m4.setSoundListener(storageSound::activity);
        cpcDos.setSoundListener(storageSound::activity);
        cpu.setExpansionTrap(
                address -> {
                    if (cpcDos.trap(address, cpu)) return true;
                    if (!m4.isEnabled() || (address != 0xf300 && address != 0xf310)) return false;
                    if (computer instanceof CPC
                            ? !((CPC) computer).memory.upper
                            : !((CPCPlus) computer).memory.isUpperEnabled()) return false;
                    helper(address == 0xf300 ? 0xfd3e : 0xfd3f);
                    return true;
                });
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
    }

    @Override
    public int readPort(int port) {
        if (speech.handles(port)) return speech.readPort(port);
        if (sf2.handlesRead(port)) return sf2.readPort(port);
        if ((port & 0xfff0) == 0xff60 && v9990.isEnabled()) return v9990.readPort(port);
        if ((port >>> 8) >= 0xfe && m4.isEnabled()) return m4.readPort(port);
        return dac.readPort(port);
    }

    @Override
    public void writePort(int port, int value) {
        if (speech.handles(port)) {
            speech.writePort(port, value);
            return;
        }
        if (sf2.handlesWrite(port)) {
            sf2.writePort(port, value);
            return;
        }
        if (m4.isEnabled() && (port == 0xfd3e || port == 0xfd3f)) {
            helper(port);
            return;
        }
        if ((port & 0xfff0) == 0xff60 && v9990.isEnabled()) {
            v9990.writePort(port, value);
            return;
        }
        if (m4.isEnabled() && ((port >>> 8) == 0xfc || (port >>> 8) >= 0xfe)) {
            if ((port >>> 8) == 0xfc) {
                if (m4.ack()) cpu.requestNmi();
            } else m4.writePort(port, value);
            return;
        }
        dac.writePort(port, value);
    }

    @Override
    public void reset() {
        storageSound.stopActivity();
        m4.reset();
        cpcDos.reset();
        v9990.reset();
        sf2.reset();
        dac.reset();
        speech.reset();
        cpu.clearInterrupt(2);
    }

    public void cycle() {
        speech.cycle();
        if (dac.isPrinter()) dac.printer.cycle();
        v9990.cycle();
        if (v9990.irqPending()) cpu.setInterrupt(2);
        else cpu.clearInterrupt(2);
    }

    public void render(Display display, Dimension size) {
        boolean enabled = m4.isEnabled() || cpcDos.isEnabled();
        storageLED.setActive(enabled && System.nanoTime() < storageActiveUntil);
        if (storageVisible != enabled) {
            storageVisible = enabled;
            javax.swing.SwingUtilities.invokeLater(
                    () -> {
                        if (computer instanceof CPC) ((CPC) computer).refreshStorageIndicators();
                        else ((CPCPlus) computer).refreshStorageIndicators();
                    });
        }
        if (display == null) return;
        if (isV9990Displayed()) {
            display.setBorderColor(v9990.getBackdropColor());
            if (v9990Stretched) display.setExternalFrame(v9990.renderNativeImage());
            else {
                display.setExternalFrame(null);
                v9990.renderMonitor(
                        display.getPixels(), display.getImageWidth(), display.getImageHeight());
            }
        } else display.setExternalFrame(null);
    }

    public void setM4Enabled(boolean enabled) throws IOException {
        if (enabled) cpcDos.setEnabled(false);
        byte[] rom = enabled ? m4.getROM() : cpcDos.isEnabled() ? cpcDos.getROM() : null;
        m4.setEnabled(enabled);
        if (computer instanceof CPC) {
            CPC c = (CPC) computer;
            c.memory.setM4(m4);
            c.memory.setUpperROM(6, rom);
            c.gateArray.setMemory(c.memory.getMemory());
        } else {
            CPCPlus c = (CPCPlus) computer;
            c.memory.setM4(m4);
            c.memory.setUpperROM(6, rom);
        }
        applySelectedRoms();
    }

    public void setCPCDosEnabled(boolean enabled) throws IOException {
        if (enabled) m4.setEnabled(false);
        cpcDos.setEnabled(enabled);
        byte[] rom = enabled ? cpcDos.getROM() : m4.isEnabled() ? m4.getROM() : null;
        if (computer instanceof CPC) {
            CPC c = (CPC) computer;
            c.memory.setCPCDos(cpcDos);
            c.memory.setUpperROM(6, rom);
            c.gateArray.setMemory(c.memory.getMemory());
        } else {
            CPCPlus c = (CPCPlus) computer;
            c.memory.setCPCDos(cpcDos);
            c.memory.setUpperROM(6, rom);
        }
        applySelectedRoms();
    }

    public int readAudioSample() {
        int value = dac.isEnabled() ? dac.readSample() : Integer.MIN_VALUE;
        return value;
    }

    public void setSpeechMode(CPCSpeech.Mode mode) throws IOException {
        byte[] rom =
                mode == CPCSpeech.Mode.DKTRONICS ? CPCSpeech.readRom("DKSPEECH.ROM", 16384) : null;
        boolean hadRom = speech.getMode() == CPCSpeech.Mode.DKTRONICS;
        speech.setMode(mode);
        if (rom != null || hadRom) {
            if (computer instanceof CPC) {
                CPC c = (CPC) computer;
                c.memory.setUpperROM(5, rom);
                c.gateArray.setMemory(c.memory.getMemory());
            } else ((CPCPlus) computer).memory.setUpperROM(5, rom);
        }
        applySelectedRoms();
    }

    private void applySelectedRoms() {
        if (computer instanceof CPC) ((CPC) computer).applySelectedRoms();
        else ((CPCPlus) computer).applySelectedRoms();
    }

    private void helper(int port) {
        int src = cpu.getHL(),
                dest = cpu.getDE(),
                length = (cpu.getIY() & 0xff00) | (cpu.getBC() & 255),
                destBank = cpu.getAF() >>> 8,
                sourceBank = cpu.getIY() & 255;
        int saved, segment;
        if (computer instanceof CPC) {
            CPCMemory m = ((CPC) computer).memory;
            saved = m.getRAMBank();
            segment = m.getRAMSegment();
            if ((destBank & 192) == 192) m.setRAMBank(destBank);
        } else {
            CPCPlusMemory m = ((CPCPlus) computer).memory;
            saved = m.getRAMBank();
            segment = m.getRAMSegment();
            if ((destBank & 192) == 192) m.setRAMBank(destBank);
        }
        for (int i = 0; i < length; i++) {
            int a = (src + i) & 65535, b = (dest + i) & 65535;
            if (port == 0xfd3f) {
                int value = m4.readMemory(a);
                computer.getMemory()
                        .writeByte(b, value < 0 ? computer.getMemory().readByte(a) : value);
            } else {
                int value =
                        computer instanceof CPC
                                ? ((CPC) computer).memory.readMappedRAM(a)
                                : ((CPCPlus) computer).memory.readMappedRAM(a);
                if (b >= 0xe800 && b < 0xf400) m4.writeHelperMemory(b, value);
                else computer.getMemory().writeByte(b, value);
            }
        }
        int bank = (sourceBank & 192) == 192 ? sourceBank : saved,
                high = (sourceBank & 192) == 192 ? 0x7f : (0x7f - segment);
        if (computer instanceof CPC) ((CPC) computer).memory.setRAMBank(bank, high << 8);
        else ((CPCPlus) computer).memory.setRAMBank(bank, high << 8);
        cpu.setPC(cpu.getIX());
    }

    public void dispose() {
        storageSound.close();
        m4.close();
    }
}
