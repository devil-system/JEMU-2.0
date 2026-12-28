/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Memory map for the TRS-80 Color Computer 1/2/3.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.coco;

import jemu.core.cpu.MC6809;
import jemu.core.device.memory.Memory;
import jemu.core.device.storage.floppy.Drive;

/**
 * Memory map for the TRS-80 Color Computer 1/2/3.
 *
 * <p>CoCo 1/2 (6883 SAM based):
 *
 * <pre>
 *   $0000-$7FFF  RAM (size/mode from SAM control register $FFC0-$FFDF)
 *   $8000-$BFFF  ROM (Extended BASIC $8000-$9FFF, Color BASIC $A000-$BFFF)
 *   $C000-$FEFF  cartridge / disk-ROM (mapped in when Disk Basic is enabled
 *                via PIA1 CB2; FDC registers appear at $FF40-$FF4F)
 *   $FF00-$FF0F  PIA0
 *   $FF20-$FF2F  PIA1
 *   $FF40-$FF5F  SCS: floppy disk controller registers
 *   $FF60-$FFBF  floating (cartridge I/O)
 *   $FFC0-$FFDF  SAM control (bit writes)
 *   $FFE0-$FFFF  interrupt vectors (mirrored to $BF00-$BFFF)
 * </pre>
 *
 * <p>CoCo 3 (GIME based):
 *
 * <pre>
 *   $0000-$FEFF  eight 8K logical pages (GIME MMU or reset banks $38-$3F)
 *   $FF00-$FF0F  PIA0, $FF20-$FF2F PIA1
 *   $FF40-$FF8F  FDC (WD1773-compatible) + X-pad + RS-232 pak
 *   $FF90-$FF9F  GIME registers
 *   $FFA0-$FFAF  MMU page registers
 *   $FFB0-$FFBF  GIME palette (16 x 6-bit RGB)
 *   $FFC0-$FFDF  SAM state (display offset / VDG mode, compat)
 *   $FFE0-$FFFF  interrupt vectors (from ROM $7FE0-$7FFF)
 * </pre>
 */
public class CocoMemory extends Memory {

    public static final int MODEL_1 = 1;
    public static final int MODEL_2 = 2;
    public static final int MODEL_3 = 3;

    public int drives = 4;

    protected Coco coco;
    protected int model;

    protected byte[] ram;
    protected byte[] rom; // CoCo 1/2: 16K BASIC+EXT; CoCo 3: 32K Super BASIC
    protected byte[] cartRom; // active cartridge, mirrored through $C000-$FEFF
    protected byte[] diskRom; // preserved Disk Basic controller ROM
    protected boolean cartEn = false;
    protected boolean cartAutoStart = false;
    protected boolean cartFirqPending = false;

    public final PIA6522 pia0 = new PIA6522();
    public final PIA6522 pia1 = new PIA6522();

    protected CocoKeyboard keyboard;
    public boolean debugLog = false;
    public MC6809 debugCpu;

    /**
     * The floppy disk controller (present on all models; CoCo 1/2 needs it for Disk Basic to boot
     * from .dsk images).
     */
    public final CocoFDC fdc = new CocoFDC();

    public final Drive[] floppies = new Drive[drives];

    // ===================================================================
    // SAM state (CoCo 1/2)
    // ===================================================================

    protected int sam = 0;

    // floating bus read (PC-relative stale data, per MAME's model)
    protected boolean inFloatingRead = false;

    public int floatingRead() {
        if (inFloatingRead) return 0xFF;
        inFloatingRead = true;
        int result;
        try {
            int pc = coco.getCpu().getProgramCounter();
            int op = readByte(pc);
            if (op == 0x10 || op == 0x11) {
                int sub = readByte(pc + 1);
                result =
                        ((sub & 0x30) == 0x10 || ((sub & 0x0F) == 0x09))
                                ? (readByte(pc + 2) & 0xFF)
                                : readByte(0xFFFF);
            } else if ((op & 0xF0) == 0x60 || (op & 0xF0) == 0x70) {
                int post = readByte(pc + 1);
                if (((post & 0x30) == 0x10) || ((post & 0x0F) == 0x09)) {
                    result = readByte(pc + 2);
                } else {
                    result = readByte(0xFFFF);
                }
            } else {
                result = readByte(0xFFFF);
            }
        } finally {
            inFloatingRead = false;
        }
        return result;
    }

    public int samState() {
        return sam;
    }

    protected void samBitWrite(int offset) {
        int bit = offset >> 1;
        if ((offset & 1) == 0) sam &= ~(1 << bit);
        else sam |= (1 << bit);
    }

    // ===================================================================
    // GIME state (CoCo 3)
    // ===================================================================

    protected int[] gimeReg = new int[16]; // $FF90-$FF9F
    protected int[] mmu = new int[16]; // $FFA0-$FFAF
    protected int[] palette = new int[16]; // 6-bit RR/GG/BB

    protected int gimeIrqPending = 0;
    protected int gimeFirqPending = 0;
    protected long gimeTimerValue = 0;
    protected long gimeTimerCounter = 0;

    public static final int GIME_IRQ_TMR = 0x20;
    public static final int GIME_IRQ_HBORD = 0x10;
    public static final int GIME_IRQ_VBORD = 0x08;
    public static final int GIME_IRQ_EI2 = 0x04;
    public static final int GIME_IRQ_EI1 = 0x02;
    public static final int GIME_IRQ_EI0 = 0x01;

    protected void gimeTimerTick() {
        if (gimeTimerValue == 0) return;
        gimeTimerCounter++;
        if (gimeTimerCounter >= gimeTimerValue) {
            gimeTimerCounter = 0;
            gimeIrqPending |= GIME_IRQ_TMR;
            gimeFirqPending |= GIME_IRQ_TMR;
        }
    }

    protected void gimeFrameTick() {
        gimeIrqPending |= GIME_IRQ_VBORD | GIME_IRQ_HBORD;
        gimeFirqPending |= GIME_IRQ_VBORD | GIME_IRQ_HBORD;
    }

    // Debug accessors
    public int pia0cr() {
        return pia0.aCR;
    }

    public int pia1cr() {
        return pia1.bCR;
    }

    public boolean pia0ca1flag() {
        return pia0.aCA1Flag;
    }

    public int pia0pbout() {
        return pia0.bOutput();
    }

    public boolean gimeIrqLine() {
        return (gimeReg[0] & 0x20) != 0 && (gimeReg[2] & gimeIrqPending) != 0;
    }

    public boolean gimeFirqLine() {
        return (gimeReg[0] & 0x10) != 0 && (gimeReg[3] & gimeFirqPending) != 0;
    }

    // ===================================================================
    // Floppy helpers
    // ===================================================================

    public boolean hasFloppy() {
        return fdc.hasDisc();
    }

    public void loadDisk(byte[] image, String name) {
        if (image == null) return;
        // Auto-detect JVC/DSK geometry.
        CocoDiscImage disc = new CocoDiscImage(name, image);
        // Insert into drive 0.
        if (floppies[0] != null) {
            fdc.insertDisc(0, disc);
        }
        fdc.reset();
        fdc.writeDSKREG(0x09); // drive 0 selected, motor on, side 0
        // Bring the Disk Basic cart ROM in at $C000-$DFFF.  On CoCo 1/2 this
        // is already enabled at reset; on CoCo 3 this overlays the cart
        // window on top of the internal Super BASIC so DIR/LOADM/BOOT work.
        if (diskRom != null && diskRom.length > 0) {
            cartRom = diskRom;
            cartEn = true;
            cartAutoStart = false;
        }
        java.util.Arrays.fill(ram, (byte) 0);
    }

    public void ejectDisk() {
        if (floppies[0] != null) floppies[0].removeDisc();
    }

    protected int fdcRead(int addr) {
        int off = addr & 0xFF;
        // The controller only decodes A3 and A1:A0, so $48-$4F (and the
        // expansion-window mirrors) address the four WD registers.
        return (off & 0x08) != 0 ? fdc.readRegister(off & 3) : floatingRead();
    }

    protected void fdcWrite(int addr, int value) {
        int off = addr & 0xFF;
        if ((off & 0x08) != 0) fdc.writeRegister(off & 3, value);
        else fdc.writeDSKREG(value);
    }

    // ===================================================================
    // Construction
    // ===================================================================

    public CocoMemory(Coco coco, int model) {
        super("CoCo Memory", 0x10000);
        this.coco = coco;
        this.model = model;
        if (model == MODEL_1) {
            ram = new byte[0x8000]; // 32K
            rom = new byte[0x4000];
        } else if (model == MODEL_2) {
            ram = new byte[0x8000]; // 32K
            rom = new byte[0x4000];
        } else {
            ram = new byte[0x20000]; // 128K
            rom = new byte[0x8000];
        }
        cartRom = new byte[0];
        setKeyboard(null);

        // Set up four floppy drives.  CoCo controllers normally expose four
        // drives via DSKREG bits 0-1; 2-drive setups are most common.
        for (int i = 0; i < drives; i++) {
            floppies[i] = new Drive(1); // start single-sided; DSK can be double-sided
            fdc.setDrive(i, floppies[i]);
        }
    }

    public void setKeyboard(CocoKeyboard keyboard) {
        this.keyboard = keyboard;
        wireKeyboard();
    }

    protected void wireKeyboard() {
        pia0.aInput =
                new PIA6522.IntSupplier() {
                    public int get() {
                        int cols = (~pia0.bData) & pia0.bDDr & 0xFF;
                        int pressedRows = 0;
                        if (keyboard != null) {
                            for (int r = 0; r < 7; r++) {
                                for (int c = 0; c < 8; c++) {
                                    if ((cols & (1 << c)) != 0 && keyboard.isKeyPressed(c, r))
                                        pressedRows |= (1 << r);
                                }
                            }
                        }
                        return ((~pressedRows) & 0x7F) | 0x80;
                    }
                };
        pia0.bInput =
                new PIA6522.IntSupplier() {
                    public int get() {
                        return 0xFF;
                    }
                };
        pia1.aInput =
                new PIA6522.IntSupplier() {
                    public int get() {
                        return 0xFF;
                    }
                };
        pia1.bInput =
                new PIA6522.IntSupplier() {
                    public int get() {
                        int sense;
                        if (model == MODEL_3) {
                            sense = 1;
                        } else {
                            sense = (pia0.bOutput() & 0x40) != 0 ? 1 : 0;
                        }
                        return 0x01 | (sense << 2);
                    }
                };
    }

    // ===================================================================
    // ROM / RAM management
    // ===================================================================

    public void setRom(int address, byte[] data) {
        int off = address - 0x8000;
        if (off >= 0 && off + data.length <= rom.length) {
            System.arraycopy(data, 0, rom, off, Math.min(data.length, rom.length - off));
        }
    }

    /**
     * Place a cartridge / Disk Basic ROM at $C000-$DFFF. On CoCo 1/2 this range is outside the
     * internal 16K BASIC ROM, so the cart ROM is enabled immediately (mirroring a plugged-in
     * controller). On CoCo 3 the $C000-$DFFF range is normally part of the internal 32K Super BASIC
     * ROM; {@link cartEn} is only asserted when a disk image is inserted (see {@link #loadDisk}),
     * which brings the cart ROM in front of the internal one just like a real disk controller pack
     * does when PIA1 CB2 is asserted.
     */
    public void setCartRom(byte[] data) {
        if (data == null) return;
        diskRom = data.clone();
        cartRom = diskRom;
        // Enable immediately on CoCo 1/2: $C000-$FEFF is cart space
        // (no internal ROM lives there), so a plugged-in cart is visible
        // from power-on.
        if (model != MODEL_3) cartEn = cartRom.length > 0;
        cartAutoStart = false;
    }

    /** Install a raw .CCC/.ROM Program Pak image. */
    public void loadCartridge(byte[] data) {
        if (data == null || data.length == 0)
            throw new IllegalArgumentException("Empty cartridge image");
        cartRom = data.clone();
        cartEn = true;
        cartAutoStart = true;
        // Selecting a Program Pak is a power-cycle operation on real
        // hardware.  Preserve stale BASIC/CAS zero-page state and the ROM
        // may never reach the point at which it unmasks /CART.
        java.util.Arrays.fill(ram, (byte) 0);
    }

    public void prepareBasicLoad() {
        cartRom = diskRom != null ? diskRom : new byte[0];
        cartEn = model != MODEL_3 && cartRom.length != 0;
        cartAutoStart = false;
        cartFirqPending = false;
        java.util.Arrays.fill(ram, (byte) 0);
    }

    public void pulseCartridgeFirq() {
        if (!cartEn || !cartAutoStart) return;
        cartFirqPending = true;
        pia1.cb1(1);
        pia1.cb1(0);
    }

    public void acknowledgeCartridgeFirq() {
        cartFirqPending = false;
    }

    public boolean takeFdcNmi() {
        return fdc.takeNmi();
    }

    public void reset() {
        pia0.reset();
        pia1.reset();
        sam = 0;
        for (int i = 0; i < gimeReg.length; i++) gimeReg[i] = 0;
        for (int i = 0; i < palette.length; i++) palette[i] = 0;
        for (int i = 0; i < mmu.length; i++) mmu[i] = 0;
        gimeIrqPending = 0;
        gimeFirqPending = 0;
        gimeTimerValue = 0;
        gimeTimerCounter = 0;
        cartFirqPending = false;
        fdc.reset();
    }

    // ===================================================================
    // Sync pulses from the video hardware
    // ===================================================================

    public void pulseHsync() {
        pia0.ca1(1);
        pia0.ca1(0);
        fdc.cycle();
    }

    public void pulseFsync() {
        pia0.cb1(1);
        pia0.cb1(0);
    }

    public void keyboardStateChanged(boolean anyPressed) {
        if (model == MODEL_3 && anyPressed) {
            gimeIrqPending |= GIME_IRQ_EI1;
            gimeFirqPending |= GIME_IRQ_EI1;
        }
    }

    // ===================================================================
    // CPU interrupt lines
    // ===================================================================

    public boolean irqLine() {
        return pia0.irqa() || pia0.irqb() || (model == MODEL_3 && gimeIrqLine());
    }

    public boolean firqLine() {
        return cartFirqPending
                || pia1.irqa()
                || pia1.irqb()
                || (model == MODEL_3 && gimeFirqLine());
    }

    // ===================================================================
    // Memory access
    // ===================================================================

    @Override
    public int readByte(int addr) {
        addr &= 0xFFFF;
        if (debugLog
                && debugCpu != null
                && (addr == 0xFF22 || addr == 0xFF20 || addr == 0xFF02 || addr == 0xFF00)) {
            System.out.printf("[dbg] read $%04X PC=$%04X%n", addr, debugCpu.getProgramCounter());
        }
        if (model == MODEL_3) {
            return readCoco3(addr);
        }
        if (addr < 0x8000) {
            return readCoCo12Ram(addr);
        }
        if (addr < 0xC000) {
            return rom[addr - 0x8000] & 0xFF;
        }
        if (addr < 0xFF00) {
            // $C000-$DFFF: cartridge / Disk Basic ROM when enabled, otherwise
            // the extended BASIC ROM aliases at $C000-$DFFF on a 32K CoCo?
            // Actually $C000-$DFFF is cartridge space; when no cartridge is
            // present it floats (returns last byte on the bus, usually $FF).
            // If cartridge ROM is loaded/enabled, return it.
            if (cartMapped(addr)) {
                return cartRom[(addr - 0xC000) % cartRom.length] & 0xFF;
            }
            return floatingRead();
        }
        if (addr < 0xFF20) {
            return pia0.readByte(addr & 0x03);
        }
        if (addr < 0xFF40) {
            return pia1.readByte(addr & 0x03);
        }
        if (addr < 0xFF60) {
            return fdcRead(addr);
        }
        if (addr < 0xFFC0) {
            return floatingRead();
        }
        if (addr < 0xFFE0) {
            return floatingRead(); // SAM: reads float
        }
        return rom[(addr - 0xFFE0) + 0x3FE0] & 0xFF;
    }

    protected int readCoCo12Ram(int addr) {
        int off = coco12RamOffset(addr);
        if (off >= 0 && off < ram.length) return ram[off] & 0xFF;
        return 0xFF;
    }

    protected void writeCoCo12Ram(int addr, int value) {
        int off = coco12RamOffset(addr);
        if (off >= 0 && off < ram.length) ram[off] = (byte) value;
    }

    protected int coco12RamOffset(int addr) {
        // These machine profiles have a fully populated 32K board.  The SAM
        // M/R bits select DRAM wiring/addressing, not the amount of RAM that
        // suddenly exists.  Treating reset mode M=0 as a 4K machine made
        // Disk BASIC's memory probe settle on 4K and every command failed
        // with ?OM ERROR.
        return addr & 0x7FFF;
    }

    protected int readCoco3(int addr) {
        if (addr < 0xFF00) return readCoco3Mapped(addr);
        if (addr < 0xFF20) return pia0.readByte(addr & 0x03);
        if (addr < 0xFF40) return pia1.readByte(addr & 0x03);
        if (addr < 0xFF90) return fdcRead(addr);
        if (addr < 0xFFA0) {
            int o = (addr - 0xFF90) & 0x0F;
            if (o == 2) {
                int r = gimeIrqPending;
                gimeIrqPending = 0;
                return r;
            }
            if (o == 3) {
                int r = gimeFirqPending;
                gimeFirqPending = 0;
                return r;
            }
            return gimeReg[o] & 0xFF;
        }
        if (addr < 0xFFB0) return (mmu[(addr - 0xFFA0) & 0x0F] & 0x3F) | 0xC0;
        if (addr < 0xFFC0) return (palette[(addr - 0xFFB0) & 0x0F] & 0x3F) | 0xC0;
        if (addr < 0xFFE0) return floatingRead();
        return rom[(addr - 0xFFE0) + 0x7FE0] & 0xFF;
    }

    protected int readCoco3Mapped(int addr) {
        int block = coco3Block(addr);
        int off = addr & 0x1FFF;
        if (coco3RamSelected(addr, block)) {
            return ram[(block * 0x2000 + off) & (ram.length - 1)] & 0xFF;
        }
        // $C000-$DFFF: cartridge / Disk Basic ROM when enabled.
        if (cartMapped(addr)) {
            return cartRom[(addr - 0xC000) % cartRom.length] & 0xFF;
        }
        if (coco3InternalRomSelected(block)) {
            int index = (block - 0x3C) * 0x2000 + off;
            return rom[index & 0x7FFF] & 0xFF;
        }
        return floatingRead();
    }

    protected int coco3Block(int addr) {
        if (addr >= 0xFE00 && (gimeReg[0] & 0x08) != 0) return 0x3F;
        if ((gimeReg[0] & 0x40) == 0) return 0x38 | ((addr >> 13) & 7);
        int task = (gimeReg[1] & 1) != 0 ? 8 : 0;
        return mmu[task | ((addr >> 13) & 7)] & 0x3F;
    }

    protected boolean coco3RamSelected(int addr, int block) {
        if (addr >= 0xFE00 && (gimeReg[0] & 0x08) != 0) return true;
        boolean allRam = (sam & 0x8000) != 0;
        return allRam || block < 0x3C;
    }

    protected boolean coco3InternalRomSelected(int block) {
        if ((sam & 0x8000) != 0 || block < 0x3C) return false;
        if ((gimeReg[0] & 0x02) == 0) return block < 0x3E;
        return (gimeReg[0] & 0x01) == 0;
    }

    @Override
    public int writeByte(int addr, int value) {
        value &= 0xFF;
        addr &= 0xFFFF;
        if (debugLog
                && debugCpu != null
                && (addr == 0xFF22 || addr == 0xFF20 || addr == 0xFF02 || addr == 0xFF00)) {
            System.out.printf(
                    "[dbg] write $%04X = %02X PC=$%04X%n",
                    addr, value, debugCpu.getProgramCounter());
        }
        if (model == MODEL_3) return writeCoco3(addr, value);
        if (addr < 0x8000) {
            writeCoCo12Ram(addr, value);
            return value;
        }
        if (addr < 0xC000) return value;
        if (addr < 0xFF00) return value; // cartridge ROM / expansion area
        if (addr < 0xFF20) return pia0.writeByte(addr & 0x03, value);
        if (addr < 0xFF40) return pia1.writeByte(addr & 0x03, value);
        if (addr < 0xFF60) {
            fdcWrite(addr, value);
            return value;
        }
        if (addr < 0xFFC0) return value;
        if (addr < 0xFFE0) {
            samBitWrite(addr - 0xFFC0);
            return value;
        }
        return value;
    }

    protected int writeCoco3(int addr, int value) {
        if (addr < 0xFF00) {
            if (cartMapped(addr)) return value; // cart ROM
            int block = coco3Block(addr);
            if (coco3RamSelected(addr, block))
                ram[(block * 0x2000 + (addr & 0x1FFF)) & (ram.length - 1)] = (byte) value;
            return value;
        }
        if (addr < 0xFF20) return pia0.writeByte(addr & 0x03, value);
        if (addr < 0xFF40) return pia1.writeByte(addr & 0x03, value);
        if (addr < 0xFF90) {
            fdcWrite(addr, value);
            return value;
        }
        if (addr < 0xFFA0) {
            gimeRegWrite((addr - 0xFF90) & 0x0F, value);
            return value;
        }
        if (addr < 0xFFB0) {
            mmu[(addr - 0xFFA0) & 0x0F] = value & 0x3F;
            return value;
        }
        if (addr < 0xFFC0) {
            int idx = (addr - 0xFFB0) & 0x0F;
            palette[idx] = value & 0x3F;
            return value;
        }
        if (addr < 0xFFE0) {
            samBitWrite(addr - 0xFFC0);
            return value;
        }
        return value;
    }

    protected void gimeRegWrite(int o, int data) {
        gimeReg[o] = data;
        switch (o) {
            case 0x02:
                gimeIrqPending &= data;
                break;
            case 0x03:
                gimeFirqPending &= data;
                break;
            case 0x04:
                gimeTimerValue = ((data & 0x0F) << 8) | (gimeReg[5] & 0xFF);
                gimeTimerCounter = 0;
                break;
            case 0x05:
                gimeTimerValue = ((gimeReg[4] & 0x0F) << 8) | data;
                gimeTimerCounter = 0;
                break;
            default:
                break;
        }
    }

    protected boolean cartMapped(int addr) {
        if (!cartEn || cartRom == null || cartRom.length == 0 || addr < 0xC000 || addr >= 0xFF00)
            return false;
        // 2K/4K Program Paks are mirrored through the normal 8K window;
        // 16K carts additionally occupy $E000-$FEFF.  Larger cartridges need
        // mapper hardware, but their initial bank follows the same 16K window.
        int window = cartRom.length <= 0x2000 ? 0x2000 : 0x3F00;
        return addr - 0xC000 < window;
    }

    public int paletteColor(int index) {
        int c = palette[index & 0x0F] & 0x3F;
        int[] level = {0, 117, 188, 235};
        int r = level[((c >> 4) & 2) | ((c >> 2) & 1)];
        int g = level[((c >> 3) & 2) | ((c >> 1) & 1)];
        int b = level[((c >> 2) & 2) | (c & 1)];
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public int gimeVideoBase() {
        return ((gimeReg[14] & 0xFF) << 3) | ((gimeReg[13] & 0xFF) << 11);
    }

    public int legacyVideoBase() {
        int y = gimeVideoBase();
        return (y & 0x701FF) | (((sam >> 3) & 0x7F) << 9);
    }

    public int readVideoByte(int address) {
        if (model == MODEL_3) return ram[address & (ram.length - 1)] & 0xFF;
        return ram[address & (ram.length - 1)] & 0xFF;
    }
}
