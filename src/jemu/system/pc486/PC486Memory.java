/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.cpu.I486;
import jemu.core.device.memory.Memory;

final class PC486Memory extends Memory {

    private static final int WATCH_PHYSICAL = parseWatchPhysical();

    static final int RAM_SIZE = 128 * 1024 * 1024;

    private int installedRamBytes = 32 * 1024 * 1024;

    int getInstalledRamKB() {
        return installedRamBytes / 1024;
    }

    void setInstalledRamKB(int kb) {
        if (kb != 1024
                && kb != 2048
                && kb != 4096
                && kb != 8192
                && kb != 16384
                && kb != 32768
                && kb != 65536
                && kb != 131072) throw new IllegalArgumentException("RAM size");
        installedRamBytes = kb * 1024;
    }

    private final byte[] ram = new byte[RAM_SIZE];
    private final byte[] bios;
    private final byte[] biosShadow;
    private final boolean[] biosShadowWritten;
    private final byte[] videoBios;
    private final byte[] optionShadow = new byte[0x20000];
    private final boolean[] optionShadowWritten = new boolean[0x20000];
    private final PC486VGA vga;
    private final PC486PIC pic;
    private final PC486Parallel parallel;

    PC486Parallel getParallel() {
        return parallel;
    }

    private final PC486PIT pit;
    private final PC486CMOS cmos;
    private final PC486Keyboard keyboard;
    private final PC486Mouse mouse;
    private final PC486PCI pci;
    private final PC486DMA dma;
    private final PC486Floppy floppy;
    private final PC486IDEChannel primaryIde;
    private final PC486IDEChannel secondaryIde;
    private final PC486SoundBlaster soundBlaster;
    private volatile PC486InterWave interWave;
    private final boolean threadedAudio = PC486HardwareOptions.isThreadedAudioConfigured();

    void advanceInterWave(int cycles, int cpuClock) {
        PC486InterWave card = interWave;
        if (card != null) {
            card.advanceCycles(cycles, cpuClock);
        }
    }

    void closeInterWaveAudio() {
        PC486InterWave card = interWave;
        if (card != null) {
            card.closeAudio();
        }
    }

    void configureInterWave(boolean enabled) {
        if (enabled != (interWave != null)) {
            if (!enabled) {
                closeInterWaveAudio();
            }
            if (enabled) {
                PC486InterWave card = new PC486InterWave(threadedAudio);
                card.connectDma(dma, pic);
                interWave = card;
                System.out.println("[GUS] Enabled at 240h (experimental InterWave)");
            } else {
                interWave = null;
                System.out.println("[GUS] Disabled");
            }
        }
    }

    private I486 cpu;
    private int port92;
    private int lastPostCode;
    private int biosShadowWrites;
    private int optionShadowWrites;
    private int tracedReadMultipleCommands;
    private int watchedPhysicalWrites;

    private static int parseWatchPhysical() {
        String value = System.getProperty("jemu.pc486.watchPhysical");
        if (value == null || value.length() == 0) {
            return -1;
        }
        try {
            return (int) Long.decode(value).longValue();
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /**
     * A20-Gate Zustand wird hier NUR getrackt fuer Port 0x92 Read-Back. Die tatsaechliche
     * Adress-Maskierung erfolgt AUSSCHLIESSLICH in der CPU. Die Memory-Klasse darf KEINE
     * A20-Maskierung machen, sonst werden Adressen doppelt maskiert und Daten landen am falschen
     * Ort.
     */
    /** Fast A20 source controlled through system-control port 92h. */
    private boolean a20Enabled = true;

    /** Keyboard-controller A20 source (8042 output-port bit 1). */
    private boolean keyboardA20Enabled = true;

    protected static final boolean DEBUG = false;

    private boolean soundBlasterEnabled = true;
    private boolean adlibEnabled = true;
    private boolean mpuEnabled = true;
    private boolean serialMouseEnabled = true;

    PC486Memory(
            byte[] bios,
            byte[] videoBios,
            PC486VGA vga,
            PC486PIC pic,
            PC486PIT pit,
            PC486CMOS cmos,
            PC486Keyboard keyboard,
            PC486Mouse mouse,
            PC486PCI pci,
            PC486DMA dma,
            PC486Floppy floppy,
            PC486IDEChannel primaryIde,
            PC486IDEChannel secondaryIde,
            PC486SoundBlaster soundBlaster) {
        super("PC486 Memory", RAM_SIZE);
        this.bios = bios != null ? bios : new byte[0x20000];
        this.biosShadow = new byte[this.bios.length];
        this.biosShadowWritten = new boolean[this.bios.length];
        this.videoBios = videoBios != null ? videoBios : new byte[0];
        this.vga = vga;
        this.pic = pic;
        this.parallel = new PC486Parallel(pic);
        this.pit = pit;
        this.cmos = cmos;
        this.keyboard = keyboard;
        this.mouse = mouse;
        this.pci = pci;
        this.dma = dma;
        this.floppy = floppy;
        this.primaryIde = primaryIde;
        this.secondaryIde = secondaryIde;
        this.soundBlaster = soundBlaster;
    }

    void configureHardwareOptions(
            boolean soundBlasterEnabled,
            boolean adlibEnabled,
            boolean mpuEnabled,
            boolean serialMouseEnabled) {
        this.soundBlasterEnabled = soundBlasterEnabled;
        this.adlibEnabled = adlibEnabled && soundBlasterEnabled;
        this.mpuEnabled = mpuEnabled && soundBlasterEnabled;
        this.serialMouseEnabled = serialMouseEnabled;
    }

    void setCPU(I486 cpu) {
        this.cpu = cpu;
        vga.setTimingCPU(cpu);
        updateCpuA20();
    }

    void setKeyboardA20(boolean enabled) {
        keyboardA20Enabled = enabled;
        updateCpuA20();
    }

    private void updateCpuA20() {
        if (cpu != null) {
            // PCem/86Box keep the 8042 and port-92 gates as independent
            // sources. A20 is enabled while either source requests it.
            cpu.setA20(a20Enabled || keyboardA20Enabled);
        }
    }

    PC486VGA getVga() {
        return vga;
    }

    PC486Floppy getFloppy() {
        return floppy;
    }

    boolean hasInt13HardDisk(int drive) {
        int index = int13HardDiskSlot(drive);
        if (index < 0 || index > 3) {
            return false;
        }
        PC486IDEChannel channel = index < 2 ? primaryIde : secondaryIde;
        return channel.hasHardDiskImage(index & 1);
    }

    boolean readInt13HardDiskSectors(
            int drive, long lba, int count, byte[] destination, int destinationOffset) {
        int index = int13HardDiskSlot(drive);
        if (index < 0 || index > 3) {
            return false;
        }
        PC486IDEChannel channel = index < 2 ? primaryIde : secondaryIde;
        return channel.readHardDiskSectors(index & 1, lba, count, destination, destinationOffset);
    }

    boolean writeInt13HardDiskSectors(
            int drive, long lba, int count, byte[] source, int sourceOffset) {
        int index = int13HardDiskSlot(drive);
        if (index < 0 || index > 3) {
            return false;
        }
        PC486IDEChannel channel = index < 2 ? primaryIde : secondaryIde;
        return channel.writeHardDiskSectors(index & 1, lba, count, source, sourceOffset);
    }

    int getInt13HardDiskSectorCount(int drive) {
        int index = int13HardDiskSlot(drive);
        if (index < 0 || index > 3) {
            return 0;
        }
        PC486IDEChannel channel = index < 2 ? primaryIde : secondaryIde;
        return channel.getHardDiskSectorCount(index & 1);
    }

    int getInt13HardDiskCount() {
        int count = 0;
        for (int slot = 0; slot < 4; slot++) {
            PC486IDEChannel channel = slot < 2 ? primaryIde : secondaryIde;
            if (channel.hasHardDiskImage(slot & 1)) count++;
        }
        return count;
    }

    /** BIOS numbers enumerate disks, not empty controller slots. */
    private int int13HardDiskSlot(int drive) {
        int ordinal = drive - 0x80;
        if (ordinal < 0 || ordinal > 3) return -1;
        for (int slot = 0; slot < 4; slot++) {
            PC486IDEChannel channel = slot < 2 ? primaryIde : secondaryIde;
            if (channel.hasHardDiskImage(slot & 1) && ordinal-- == 0) return slot;
        }
        return -1;
    }

    boolean getInt13HardDiskGeometry(int drive, int[] values) {
        int index = int13HardDiskSlot(drive);
        if (index < 0 || index > 3) {
            return false;
        }
        PC486IDEChannel channel = index < 2 ? primaryIde : secondaryIde;
        return channel.getHardDiskGeometry(index & 1, values);
    }

    @Override
    public void reset() {
        if (interWave != null) {
            interWave.reset();
        }
        parallel.reset();
        // The 386 AMI firmware uses the KBC gate. A fast gate forced high
        // would prevent HIMEM from disabling A20 through the keyboard controller.
        port92 = pci.is386Board() ? 0 : 0x02;
        a20Enabled = (port92 & 2) != 0;
        keyboardA20Enabled = true;
        updateCpuA20();
        lastPostCode = 0;
        biosShadowWrites = 0;
        optionShadowWrites = 0;
        for (int i = 0; i < biosShadow.length; i++) {
            biosShadow[i] = 0;
            biosShadowWritten[i] = false;
        }
        for (int i = 0; i < optionShadow.length; i++) {
            optionShadow[i] = 0;
            optionShadowWritten[i] = false;
        }
        for (int i = 0; i < Math.min(ram.length, 0x100000); i++) {
            ram[i] = 0;
        }
    }

    // ╔════════════════════════════════════════════════════════════════╗
    // ║                    Memory Read / Write                        ║
    // ╚════════════════════════════════════════════════════════════════╝

    private boolean isPlainRam(int address, int length) {
        return address >= 0
                && address <= installedRamBytes - length
                && (address >= 0x100000 || address + length <= 0xa0000)
                && !vga.handlesLinearMemory(address)
                && !vga.handlesLinearMemory(address + length - 1);
    }

    boolean isTimingCacheable(int address) {
        if (isPlainRam(address, 1)) return true;
        return address >= 0xc0000 && address < 0x100000 && pci.shadowReadInternal(address);
    }

    @Override
    public int readMemoryWord(int address) {
        if (!isPlainRam(address, 2)) return super.readMemoryWord(address);
        return (ram[address] & 255) | ((ram[address + 1] & 255) << 8);
    }

    @Override
    public int readMemoryDword(int address) {
        if (!isPlainRam(address, 4)) return super.readMemoryDword(address);
        return (ram[address] & 255)
                | ((ram[address + 1] & 255) << 8)
                | ((ram[address + 2] & 255) << 16)
                | (ram[address + 3] << 24);
    }

    private boolean isPlainRamWrite(int address, int length) {
        return WATCH_PHYSICAL == -1
                && (address > 0x449 || address + length <= 0x449)
                && isPlainRam(address, length);
    }

    @Override
    public int writeMemoryWord(int address, int value) {
        if (!isPlainRamWrite(address, 2)) {
            if (WATCH_PHYSICAL == -1
                    && address >= 0xa0000
                    && address <= 0xaffff - 1
                    && vga.tryWriteChain4Word(address, value, 2)) {
                return value & 0xffff;
            }
            return super.writeMemoryWord(address, value);
        }
        ram[address] = (byte) value;
        ram[address + 1] = (byte) (value >>> 8);
        return value & 65535;
    }

    @Override
    public int writeMemoryDword(int address, int value) {
        if (!isPlainRamWrite(address, 4)) {
            if (WATCH_PHYSICAL == -1
                    && address >= 0xa0000
                    && address <= 0xaffff - 3
                    && vga.tryWriteChain4Word(address, value, 4)) {
                return value;
            }
            return super.writeMemoryDword(address, value);
        }
        ram[address] = (byte) value;
        ram[address + 1] = (byte) (value >>> 8);
        ram[address + 2] = (byte) (value >>> 16);
        ram[address + 3] = (byte) (value >>> 24);
        return value;
    }

    @Override
    public int readByte(int address) {
        if (vga.handlesLinearMemory(address)) return vga.readLinearMemory(address);
        if (address >= 0
                && address < installedRamBytes
                && (address < 0xa0000 || address >= 0x100000)) return ram[address] & 255;
        return readMappedByte(address);
    }

    // Keep the ordinary RAM entry small enough for HotSpot to inline into
    // instruction fetches. Device/ROM decoding retains its original order.
    private int readMappedByte(int address) {
        long a = address & 0xFFFFFFFFL;

        if (isResetBios(a)) {
            int offset = (int) (a & (bios.length - 1));
            return bios[offset] & 0xFF;
        }

        if (a >= 0xA0000L && a <= 0xBFFFFL) {
            if (vga.handlesMemory((int) a)) {
                return vga.readMemory((int) a);
            }
            return 0xFF;
        }

        if (isOptionArea(a)) {
            int offset = (int) (a - 0xC0000L);
            if (vga.isEgaEnabled()) return vga.readEgaRom(offset);
            if (!vga.hasCgaVideoBios() && offset < videoBios.length) return 0xff;
            if (pci.shadowReadInternal(a)) {
                return ram[(int) a] & 0xFF;
            }
            if (offset < videoBios.length) {
                return videoBios[offset] & 0xFF;
            }
            return 0xFF;
        }

        if (isClassicBios(a)) {
            int offset = biosOffset(a);
            if (pci.shadowReadInternal(a)) {
                return ram[(int) a] & 0xFF;
            }
            return bios[offset] & 0xFF;
        }

        if (a < installedRamBytes) {
            return ram[(int) a] & 0xFF;
        }

        return 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        if (vga.handlesLinearMemory(address)) {
            vga.writeLinearMemory(address, value);
            return value;
        }
        value &= 0xFF;
        // Ordinary RAM writes need no ROM/shadow/device decoding. Keep the
        // BDA video mode notification and physical-write tracing on the slow path.
        if (WATCH_PHYSICAL == -1
                && address >= 0
                && address < installedRamBytes
                && address != 0x449
                && (address < 0xa0000 || address >= 0x100000)) {
            ram[address] = (byte) value;
            return value;
        }
        return writeMappedByte(address, value);
    }

    private int writeMappedByte(int address, int value) {
        long a = address & 0xFFFFFFFFL;

        if (WATCH_PHYSICAL != -1
                && cpu != null
                && cpu.isPagingEnabled()
                && Math.abs(a - (WATCH_PHYSICAL & 0xFFFFFFFFL)) <= 32L
                && watchedPhysicalWrites < 128) {
            watchedPhysicalWrites++;
            System.err.printf(
                    "[PC486/PHYS-WRITE] n=%d address=%08X value=%02X shadow=%s%n",
                    watchedPhysicalWrites, address, value, pci.getShadowStateForDebug());
        }

        if (isResetBios(a)) {
            return value;
        }

        if (a >= 0xA0000L && a <= 0xBFFFFL) {
            if (vga.handlesMemory((int) a)) {
                vga.writeMemory((int) a, value);
            }
            return value;
        }

        if (isOptionArea(a)) {
            int offset = (int) (a - 0xC0000L);
            if (pci.shadowWriteInternal(a)) {
                ram[(int) a] = (byte) value;
                optionShadowWritten[offset] = true;
                optionShadowWrites++;
            }
            return value;
        }

        if (isClassicBios(a)) {
            if (pci.shadowWriteInternal(a)) {
                int offset = biosOffset(a);
                ram[(int) a] = (byte) value;
                biosShadowWritten[offset] = true;
                biosShadowWrites++;
            }
            return value;
        }

        if (a < installedRamBytes) {
            ram[(int) a] = (byte) value;

            // FIX: Intercept writes to BDA video mode byte (0x0449)
            // so the VGA can track mode changes done by the BIOS
            // without explicit setBiosVideoMode() calls.
            if (a == 0x449L) {
                if (Boolean.getBoolean("jemu.i486.traceVideoFailure")
                        && vga.getBiosVideoMode() == 0x12
                        && (value & 0xFF) != 0x12
                        && cpu != null) {
                    cpu.traceInstructionHistory("VIDEO-MODE-EXIT");
                }
                vga.notifyBdaVideoModeWrite(value);
            }
        }

        return value;
    }

    // ╔════════════════════════════════════════════════════════════════╗
    // ║                       Port I/O Read                           ║
    // ╚════════════════════════════════════════════════════════════════╝

    @Override
    public int readPort(int port) {
        PC486InterWave card = interWave;
        if (card != null && card.handlesReadPort(port)) {
            return card.readPort(port);
        }
        port &= 0xFFFF;

        // ─── POST-Code ───
        if (port == 0x80) {
            return lastPostCode & 0xFF;
        }

        // ─── System Control Port A (A20 / Reset) ───
        if (port == 0x92) {
            int val = port92 & 0xFD;
            if (a20Enabled) {
                val |= 0x02;
            }
            return val & 0xFF;
        }

        // ─── DMA Controller 1 (8-Bit, Kanäle 0–3) ───
        if (port >= 0x00 && port <= 0x0F) {
            return dma.readPort(port);
        }

        // ─── PIC 1 (Master) ───
        if (port == 0x20 || port == 0x21) {
            return pic.readPort(port);
        }

        // ─── PIT (Timer) ───
        if ((port >= 0x40 && port <= 0x43) || port == 0x61) {
            return pit.readPort(port);
        }

        // ─── Keyboard Controller (8042) ───
        if (port == 0x60 || port == 0x64) {
            return keyboard.readPort(port);
        }

        // ─── CMOS / RTC ───
        if (port == 0x70 || port == 0x71) {
            return cmos.readPort(port);
        }

        // ─── DMA Page Register ───
        if (port == 0x81
                || port == 0x82
                || port == 0x83
                || port == 0x87
                || port == 0x89
                || port == 0x8A
                || port == 0x8B
                || port == 0x8F) {
            return dma.readPort(port);
        }

        // ─── PIC 2 (Slave) ───
        if (port == 0xA0 || port == 0xA1) {
            return pic.readPort(port);
        }

        // ─── ELCR (Edge/Level Control Register) ───
        // Windows 9x/VPICD liest diese Ports. Ohne Implementierung kaeme 0xFF
        // zurueck, was faelschlich alle IRQs als level-triggered markiert.
        if (port == 0x4D0 || port == 0x4D1) {
            return pic.readElcrPort(port);
        }

        // ─── DMA Controller 2 (16-Bit, Kanäle 4–7) ───
        if (port >= 0xC0 && port <= 0xDF) {
            return dma.readPort(port);
        }

        // IDE Primary / Secondary
        if (primaryIde.handlesPort(port)) {
            return primaryIde.readPort(port);
        }
        if (secondaryIde.handlesPort(port)) {
            return secondaryIde.readPort(port);
        }

        // ─── Sound Blaster DSP / Mixer (0x220–0x22F) ───
        if (soundBlasterEnabled && isSoundBlasterDspPort(port)) {
            return soundBlaster.readPort(port);
        }

        // ─── AdLib / OPL3 (0x388–0x38B) ───
        if (adlibEnabled && isAdlibPort(port)) {
            return soundBlaster.readPort(port);
        }

        // ─── MPU-401 MIDI Interface (0x330–0x331) ───
        if (mpuEnabled && isMpuPort(port)) {
            return soundBlaster.readPort(port);
        }

        // ─── VGA ───
        if (isVgaPort(port)) {
            int result = vga.readPort(port);
            vga.tracePortAccess(false, port, result);
            return result;
        }

        // ─── Floppy ───
        if ((port >= 0x3F0 && port <= 0x3F5) || port == 0x3F7) {
            return floppy.readPort(port);
        }

        // ─── Serial / Mouse (COM1) ───
        if (serialMouseEnabled && port >= 0x3F8 && port <= 0x3FF && mouse != null) {
            return mouse.readPort(port);
        }

        // ─── Parallel Port (LPT1) ───
        if (port >= 0x378 && port <= 0x37F) {
            return parallel.readPort(port);
        }

        // ─── SiS-496 CPU-Level-Konfiguration (Index 0x22 / Daten 0x23) ───
        // Wird vom BIOS u. a. zur CPU-Typ-Erkennung genutzt (Register 0xBF).
        if (port == 0x22 || port == 0x23 || port == 0x24) {
            return pci.readPort(port);
        }

        // ─── PCI Configuration ───
        if (port >= 0xCF8 && port <= 0xCFF) {
            return pci.readPort(port);
        }

        return 0xFF;
    }

    // ╔════════════════════════════════════════════════════════════════╗
    // ║                       Port I/O Write                          ║
    // ╚════════════════════════════════════════════════════════════════╝

    @Override
    public void writePort(int port, int value) {
        PC486InterWave card = interWave;
        if (card != null && card.handlesWritePort(port)) {
            card.writePort(port, value);
            return;
        }
        port &= 0xFFFF;
        value &= 0xFF;

        // ─── POST-Code ───
        if (port == 0x80) {
            if (value != lastPostCode && DEBUG) {
                System.out.printf("[POST] Code: %02X%n", value);
            }
            lastPostCode = value;
            return;
        }

        // ─── System Control Port A (A20 / Reset) ───
        if (port == 0x92) {
            if (DEBUG) {
                System.out.printf(
                        "[Mem] Port 0x92 write: %02X (A20=%s)%n",
                        value, (value & 0x02) != 0 ? "ON" : "OFF");
            }
            int old = port92;
            port92 = value;
            boolean newA20 = (value & 0x02) != 0;
            if (newA20 != a20Enabled) {
                a20Enabled = newA20;
                updateCpuA20();
                if (DEBUG) {
                    System.out.printf("[A20] Port 92h: %s%n", a20Enabled ? "ENABLED" : "DISABLED");
                }
            }
            if ((value & 0x01) != 0 && (old & 0x01) == 0) {
                // System-Reset ueber Port 0x92 Bit 0. Wie bei Port 0xFE
                // delegieren wir an PC486.cpuResetFromExternal, damit
                // CMOS gesichert und HDD-Images explizit geflusht werden.
                if (cpu != null) {
                    if (cpu instanceof PC486CPU) {
                        ((PC486CPU) cpu).requestSystemReset();
                    } else {
                        cpu.reset();
                    }
                }
            }
            return;
        }

        // ─── DMA Controller 1 (8-Bit, Kanäle 0–3) ───
        if (port >= 0x00 && port <= 0x0F) {
            dma.writePort(port, value);
            return;
        }

        // ─── PIC 1 (Master) ───
        if (port == 0x20 || port == 0x21) {
            pic.writePort(port, value);
            return;
        }

        // ─── PIT (Timer) ───
        if ((port >= 0x40 && port <= 0x43) || port == 0x61) {
            pit.writePort(port, value);
            return;
        }

        // ─── Keyboard Controller (8042) ───
        if (port == 0x60 || port == 0x64) {
            keyboard.writePort(port, value);
            return;
        }

        // ─── CMOS / RTC ───
        if (port == 0x70 || port == 0x71) {
            cmos.writePort(port, value);
            return;
        }

        // ─── DMA Page Register ───
        if (port == 0x81
                || port == 0x82
                || port == 0x83
                || port == 0x87
                || port == 0x89
                || port == 0x8A
                || port == 0x8B
                || port == 0x8F) {
            dma.writePort(port, value);
            return;
        }

        // ─── PIC 2 (Slave) ───
        if (port == 0xA0 || port == 0xA1) {
            pic.writePort(port, value);
            return;
        }

        // ─── ELCR (Edge/Level Control Register) ───
        if (port == 0x4D0 || port == 0x4D1) {
            pic.writeElcrPort(port, value);
            return;
        }

        // ─── DMA Controller 2 (16-Bit, Kanäle 4–7) ───
        if (port >= 0xC0 && port <= 0xDF) {
            dma.writePort(port, value);
            return;
        }

        // IDE Primary / Secondary
        if (primaryIde.handlesPort(port)) {
            if (port == 0x1F7 && value == 0xC4 && cpu != null) {
                if (Boolean.getBoolean("jemu.pc486.ide.traceCommandHistory")) {
                    cpu.traceInstructionHistory("IDE-C4-HISTORY");
                }
                cpu.traceAfterIdeCommand();
            }
            primaryIde.writePort(port, value);
            return;
        }
        if (secondaryIde.handlesPort(port)) {
            secondaryIde.writePort(port, value);
            return;
        }

        // ─── Sound Blaster DSP / Mixer (0x220–0x22F) ───
        if (soundBlasterEnabled && isSoundBlasterDspPort(port)) {
            soundBlaster.writePort(port, value);
            return;
        }

        // ─── AdLib / OPL3 (0x388–0x38B) ───
        if (adlibEnabled && isAdlibPort(port)) {
            soundBlaster.writePort(port, value);
            return;
        }

        // ─── MPU-401 MIDI Interface (0x330–0x331) ───
        if (mpuEnabled && isMpuPort(port)) {
            soundBlaster.writePort(port, value);
            return;
        }

        // ─── VGA ───
        if (isVgaPort(port)) {
            vga.writePort(port, value);
            vga.tracePortAccess(true, port, value);
            return;
        }

        // ─── Floppy ───
        if ((port >= 0x3F0 && port <= 0x3F5) || port == 0x3F7) {
            floppy.writePort(port, value);
            return;
        }

        // ─── Serial / Mouse (COM1) ───
        if (serialMouseEnabled && port >= 0x3F8 && port <= 0x3FF && mouse != null) {
            mouse.writePort(port, value);
            return;
        }

        if (port >= 0x378 && port <= 0x37f) {
            parallel.writePort(port, value);
            return;
        }

        // ─── SiS-496 CPU-Level-Konfiguration (Index 0x22 / Daten 0x23) ───
        if (port == 0x22 || port == 0x23 || port == 0x24) {
            pci.writePort(port, value);
            return;
        }

        // ─── PCI Configuration ───
        if (port >= 0xCF8 && port <= 0xCFF) {
            pci.writePort(port, value);
            return;
        }
    }

    // ╔════════════════════════════════════════════════════════════════╗
    // ║                   Word / Dword Port I/O                       ║
    // ╚════════════════════════════════════════════════════════════════╝

    @Override
    public int readPortWord(int port) {
        port &= 0xFFFF;
        if (primaryIde.isDataPort(port)) {
            return primaryIde.readPortWord(port);
        }
        if (secondaryIde.isDataPort(port)) {
            return secondaryIde.readPortWord(port);
        }
        return super.readPortWord(port) & 0xFFFF;
    }

    @Override
    public int readPortDword(int port) {
        port &= 0xFFFF;
        if (primaryIde.isDataPort(port)) {
            return (primaryIde.readPortWord(port) & 0xFFFF)
                    | ((primaryIde.readPortWord(port) & 0xFFFF) << 16);
        }
        if (secondaryIde.isDataPort(port)) {
            return (secondaryIde.readPortWord(port) & 0xFFFF)
                    | ((secondaryIde.readPortWord(port) & 0xFFFF) << 16);
        }
        return super.readPortDword(port);
    }

    @Override
    public void writePortWord(int port, int value) {
        port &= 0xFFFF;
        if (primaryIde.isDataPort(port)) {
            primaryIde.writePortWord(port, value & 0xFFFF);
            return;
        }
        if (secondaryIde.isDataPort(port)) {
            secondaryIde.writePortWord(port, value & 0xFFFF);
            return;
        }
        super.writePortWord(port, value);
    }

    @Override
    public void writePortDword(int port, int value) {
        port &= 0xFFFF;
        if (primaryIde.isDataPort(port)) {
            primaryIde.writePortWord(port, value & 0xFFFF);
            primaryIde.writePortWord(port, (value >>> 16) & 0xFFFF);
            return;
        }
        if (secondaryIde.isDataPort(port)) {
            secondaryIde.writePortWord(port, value & 0xFFFF);
            secondaryIde.writePortWord(port, (value >>> 16) & 0xFFFF);
            return;
        }
        super.writePortDword(port, value);
    }

    // ╔════════════════════════════════════════════════════════════════╗
    // ║                    Port-Bereich-Prüfungen                     ║
    // ╚════════════════════════════════════════════════════════════════╝

    private boolean isClassicBios(long a) {
        return a >= 0xE0000L && a < 0x100000L;
    }

    private int biosOffset(long a) {
        return (int) (a & (bios.length - 1));
    }

    private boolean isResetBios(long a) {
        long start = 0x100000000L - bios.length;
        return a >= start && a <= 0xFFFFFFFFL;
    }

    private boolean isOptionArea(long a) {
        return a >= 0xC0000L && a < 0xE0000L && (a - 0xC0000L) < optionShadow.length;
    }

    private boolean isVgaPort(int port) {
        return (port >= 0x8000 && (port & 0x3fc) == 0x2e8)
                || (port >= 0x3B0 && port <= 0x3BF)
                || (port >= 0x3C0 && port <= 0x3DF)
                || port == 0x4148
                || port == 0x4149
                || port == 0x42E8
                || port == 0x42E9
                || port == 0x45E8
                || port == 0x45E9
                || port == 0x46E8
                || port == 0x46E9
                || port == 0x4948
                || port == 0x4949
                || port == 0x4AE8
                || port == 0x4AE9;
    }

    /** Sound Blaster DSP/Mixer (0x220–0x22F). */
    private boolean isSoundBlasterDspPort(int port) {
        return port >= PC486SoundBlaster.BASE_PORT && port <= PC486SoundBlaster.BASE_PORT + 0x0F;
    }

    /** AdLib / OPL2/OPL3 compatibility ports (0x388–0x38B). */
    private boolean isAdlibPort(int port) {
        return port >= 0x388 && port <= 0x38B;
    }

    /** MPU-401 MIDI Interface (0x330–0x331). */
    private boolean isMpuPort(int port) {
        return port == 0x330 || port == 0x331;
    }

    // ╔════════════════════════════════════════════════════════════════╗
    // ║                     Debug-Hilfsmethoden                       ║
    // ╚════════════════════════════════════════════════════════════════╝

    int getLastPostCodeForDebug() {
        return lastPostCode & 0xFF;
    }

    int getBiosShadowWritesForDebug() {
        return biosShadowWrites;
    }

    int getOptionShadowWritesForDebug() {
        return optionShadowWrites;
    }
}
