/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the PC486 PCI hardware component for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.util.Arrays;
import jemu.core.device.Device;

/**
 * SiS 496/497 PCI Chipset Emulation mit S3 VGA PCI Device.
 *
 * <p>Der SiS 496 ist der Host-to-PCI Bridge (Device 0, Function 0). Er verwaltet
 * DRAM-Konfiguration, Shadow-RAM-Steuerung und Cache.
 *
 * <p>S3 VGA ist als PCI Device 0x12 (Bus 0, Funktion 0) eingetragen für Windows 95
 * Hardware-Erkennung.
 *
 * <p>Shadow-Register: Reg 0x44: Shadow-Enable (Bit pro 32KB Block) Reg 0x45: Shadow-Modus Bits 0-1
 */
final class PC486PCI extends Device {

    private static final boolean TRACE = Boolean.getBoolean("jemu.pc486.pci.trace");
    private static final int TRACE_LIMIT = 160;

    /**
     * Award/SIS496 CPU type register 0xBF low 3 bits: 0=80486DX, 1=80486SX, 2=80486SX2, ... 7=P24T.
     * Bit 4 adds the "-S" suffix. Default must be 0 for 486DX.
     */
    private static final int BIOS_CPU_TYPE_REGISTER_BF =
            Integer.getInteger("jemu.pc486.sis496.cpuType", 0x00) & 0xFF;

    /**
     * Force SiS 496/497 host-processor-type bits to 000 = Intel i486DX/DX2. This affects PCI config
     * reg 40[4:2] and 81[4:2].
     */
    private static final boolean FORCE_486DX_CPU_TYPE =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.sis496.force486dxCpuType", "true"));

    // S3 VGA PCI: Device 0x12 (Slot 2), Function 0
    private static final int S3_VGA_BUS = 0;
    private static final int S3_VGA_DEV = 0x12;

    /** PCI Configuration Address Register */
    private int address;

    /** SiS 496 Configuration Space (256 Byte) */
    private final byte[] sis496 = new byte[256];

    /** S3 configuration space; identity follows the selected video BIOS. */
    private final byte[] s3VgaConfig = new byte[256];

    private int s3DeviceId = 0x88C1;
    private int s3Revision;
    private boolean s3VgaClass;

    void configureVga(PC486VGA vga) {
        this.vga = vga;
        s3DeviceId = vga.getPciDeviceId();
        s3Revision = vga.getPciRevision();
        s3VgaClass = vga.isPciVgaClass();
        applyVgaIdentity();
    }

    private PC486VGA vga;
    private boolean opti386;
    private int optiIndex;
    private final byte[] optiRegisters = new byte[16];

    /**
     * Basic 82C495 configuration/shadow interface for the AMI 386DX board. Register definitions
     * cross-checked against PCem opti495.c / RBIL. Cache wait states and the full DRAM controller
     * are not cycle-exact.
     */
    boolean is386Board() {
        return opti386;
    }

    void configure386Board() {
        opti386 = true;
        java.util.Arrays.fill(optiRegisters, (byte) 0);
        optiRegisters[2] = (byte) 0x80; // F segment: ROM reads, RAM shadow writes.
    }

    private void applyVgaIdentity() {
        s3VgaConfig[2] = (byte) s3DeviceId;
        s3VgaConfig[3] = (byte) (s3DeviceId >>> 8);
        s3VgaConfig[8] = (byte) s3Revision;
        s3VgaConfig[0x0a] = (byte) (s3VgaClass ? 0 : 1);
        s3VgaConfig[0x0b] = (byte) (s3VgaClass ? 3 : 0);
    }

    /**
     * SiS-496 CPU-Level-Konfigurationsregister (Index-Port 0x22 / Daten-Port 0x23). Ueber diese
     * Register liest das Award-BIOS u. a. den CPU-Typ aus (Register 0xBF). Bisher waren die Ports
     * 0x22/0x23 nicht implementiert und lieferten 0xFF -> das BIOS interpretierte das als
     * CPU-Typ-Index 7 ("P24T") mit gesetztem "-S"-Suffix-Bit (Bit 4). Daher erschien "P24T-S".
     *
     * <p>ACHTUNG: Der echte SiS-Host-CPU-Typ liegt in den PCI-Konfigurations- registern 0x40/0x81,
     * Bits 4:2 (000 = i486DX/DX2, 010 = P24D/P24T etc.). Aeltere Versuche ueber 0xBF waren
     * BIOS-spezifisch und treffen nicht auf alle Award/SiS-496 BIOS-Versionen zu.
     */
    private final byte[] cpuConfig = new byte[256];

    /** Zuletzt nach Port 0x22 geschriebener Registerindex. */
    private int cpuConfigIndex;

    private int traceCount;

    PC486PCI() {
        super("SiS 496 PCI config");
        reset();
    }

    @Override
    public void reset() {
        if (opti386) {
            java.util.Arrays.fill(optiRegisters, (byte) 0);
            optiRegisters[2] = (byte) 0x80;
            optiIndex = 0;
        }
        // ─── SiS 496 Host Bridge ──────────────────────────────────────────
        Arrays.fill(sis496, (byte) 0);
        sis496[0x00] = 0x39;
        sis496[0x01] = 0x10;
        sis496[0x02] = (byte) 0x96;
        sis496[0x03] = 0x04;
        sis496[0x04] = 0x07;
        sis496[0x06] = (byte) 0x80;
        sis496[0x07] = 0x02;
        sis496[0x08] = 0x02;
        sis496[0x0B] = 0x06;
        // SiS 496 reg 40[4:2] and SiS 497 reg 81[4:2]: host processor type.
        // 000 = Intel i486DX/DX2/AMD Am486DX/DX2/DX4.
        sis496[0x40] = 0x00;
        sis496[0x81] = 0x00;

        // ─── S3 VGA PCI Device ──────────────────────────
        Arrays.fill(s3VgaConfig, (byte) 0);
        // 86Box reports the Vision864P stepping as device 0x88C1. 0x8811
        // identifies a Trio64 and contradicts the CRTC chip ID exposed by VGA.
        s3VgaConfig[0x00] = 0x33;
        s3VgaConfig[0x01] = 0x53;
        s3VgaConfig[0x02] = (byte) 0xC1;
        s3VgaConfig[0x03] = (byte) 0x88;
        // Command/Status
        s3VgaConfig[0x04] = 0x07; // I/O + memory + bus master
        s3VgaConfig[0x06] = 0x00;
        s3VgaConfig[0x07] = 0x02;
        // Revision
        s3VgaConfig[0x08] = 0x00;
        // Pre-PCI-2.0 VGA-compatible device, as reported by Vision864.
        s3VgaConfig[0x0A] = 0x01;
        s3VgaConfig[0x0B] = 0x00;
        // Header Type: single-function
        s3VgaConfig[0x0E] = 0x00;
        // Vision864 exposes its linear aperture through CR59/CR5A, not the
        // later Trio-style fabricated BARs that used to be placed here.
        s3VgaConfig[0x32] = 0x0C; // C0000 option-ROM base
        // Interrupt
        s3VgaConfig[0x3C] = 0x00;
        s3VgaConfig[0x3D] = 0x01; // INTA#
        applyVgaIdentity();

        address = 0;
        traceCount = 0;

        // CPU-Level-Konfigurationsregister (Ports 0x22/0x23) zuruecksetzen.
        Arrays.fill(cpuConfig, (byte) 0);
        cpuConfig[0x01] = (byte) 0xC0; // built-in 206 timing default
        cpuConfig[0x71] = 0x01; // ISA timing default per datasheet
        cpuConfig[0x72] = (byte) 0xFF; // SMOUT default
        cpuConfig[0x76] = (byte) 0xFF; // SMOUT high default
        cpuConfig[0xBF] = (byte) BIOS_CPU_TYPE_REGISTER_BF;
        cpuConfigIndex = 0;
    }

    @Override
    public int readPort(int port) {
        if (opti386) {
            if (port == 0x24 && optiIndex >= 0x20 && optiIndex <= 0x2c)
                return optiRegisters[optiIndex - 0x20] & 255;
            return 255; // ISA board: no SiS configuration or PCI enumeration.
        }
        port &= 0xFFFF;

        // SiS-496 CPU-Level-Konfiguration (Index 0x22 / Daten 0x23).
        if (port == 0x22) {
            return cpuConfigIndex & 0xFF;
        }
        if (port == 0x23) {
            int idx = cpuConfigIndex & 0xFF;
            int value = readIndexedConfig(idx);
            if (TRACE) {
                System.out.printf("[PCI/SIS496] read IDX[%02X]=%02X%n", idx, value);
            }
            return value;
        }

        if (port >= 0xCF8 && port <= 0xCFB) {
            return (address >>> ((port - 0xCF8) * 8)) & 0xFF;
        }

        if (port >= 0xCFC && port <= 0xCFF) {
            if ((address & 0x80000000) == 0) {
                return 0xFF;
            }
            int reg = (address & 0xFC) + (port - 0xCFC);
            int value = configForAddress(reg);
            trace("read", port, reg, value);
            return value;
        }

        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {
        if (opti386) {
            if (port == 0x22) optiIndex = value & 255;
            else if (port == 0x24 && optiIndex >= 0x20 && optiIndex <= 0x2c)
                optiRegisters[optiIndex - 0x20] = (byte) value;
            return;
        }
        port &= 0xFFFF;
        value &= 0xFF;

        // SiS-496 CPU-Level-Konfiguration (Index 0x22 / Daten 0x23).
        if (port == 0x22) {
            cpuConfigIndex = value & 0xFF;
            if (TRACE) {
                System.out.printf("[PCI/SIS496] index CPUCFG=%02X%n", cpuConfigIndex);
            }
            return;
        }
        if (port == 0x23) {
            int idx = cpuConfigIndex & 0xFF;
            if (TRACE) {
                System.out.printf(
                        "[PCI/SIS496] write IDX[%02X]=%02X%s%n",
                        idx, value & 0xFF, idx == 0xBF ? " ignored" : "");
            }
            writeIndexedConfig(idx, value);
            return;
        }

        if (port >= 0xCF8 && port <= 0xCFB) {
            int shift = (port - 0xCF8) * 8;
            address = (address & ~(0xFF << shift)) | (value << shift);
        } else if (port >= 0xCFC && port <= 0xCFF && (address & 0x80000000) != 0) {
            int reg = (address & 0xFC) + (port - 0xCFC);
            int dev = (address >>> 11) & 0x1F;

            // SiS 496: Device 0 or 5
            if (isSis496Selected() && reg >= 0 && reg < sis496.length) {
                if (reg >= 0x04) {
                    sis496[reg] = (byte) sanitizeSis496Write(reg, value);
                }
            }

            // S3 VGA: Device 0x12
            if (isS3VgaSelected() && reg >= 0 && reg < s3VgaConfig.length) {
                if (vga != null && (reg == 0x12 || reg == 0x13)) {
                    vga.writePciApertureByte(reg, value);
                    return;
                }
                if (reg >= 0x04) {
                    s3VgaConfig[reg] = (byte) value;
                }
            }

            trace("write", port, reg, value);
        }
    }

    private int readIndexedConfig(int idx) {
        if (idx >= 0x80) {
            return readSis496Register(idx);
        }
        return cpuConfig[idx & 0xFF] & 0xFF;
    }

    private void writeIndexedConfig(int idx, int value) {
        idx &= 0xFF;
        value &= 0xFF;
        if (idx == 0xBF) {
            return;
        }
        if (idx >= 0x80) {
            // Some Award/SIS BIOSes access 85C497 PCI-config-style registers
            // through the 22h/23h index window as well.
            sis496[idx] = (byte) sanitizeSis496Write(idx, value);
        } else {
            cpuConfig[idx] = (byte) value;
        }
    }

    private int readSis496Register(int reg) {
        int value = sis496[reg & 0xFF] & 0xFF;
        if (FORCE_486DX_CPU_TYPE && (reg == 0x40 || reg == 0x81)) {
            value &= ~0x1C; // bits 4:2 = 000, Intel i486DX/DX2 class
        }
        return value & 0xFF;
    }

    private int sanitizeSis496Write(int reg, int value) {
        value &= 0xFF;
        if (FORCE_486DX_CPU_TYPE && (reg == 0x40 || reg == 0x81)) {
            value &= ~0x1C;
        }
        return value;
    }

    private int configForAddress(int reg) {
        int dev = (address >>> 11) & 0x1F;
        int fn = (address >>> 8) & 0x07;
        int bus = (address >>> 16) & 0xFF;

        if (bus != 0 || fn != 0) {
            return 0xFF;
        }

        // SiS 496 Host Bridge: Device 0 or 5
        if ((dev == 0 || dev == 5) && reg >= 0 && reg < sis496.length) {
            return readSis496Register(reg);
        }

        // S3 86C864 VGA: Device 0x12
        if (dev == S3_VGA_DEV && reg >= 0 && reg < s3VgaConfig.length) {
            if (vga != null && vga.isLegacyIsaVideo()) return 0xff;
            if (vga != null && (reg == 0x12 || reg == 0x13)) return vga.readPciApertureByte(reg);
            return s3VgaConfig[reg] & 0xFF;
        }

        return 0xFF;
    }

    private boolean isSis496Selected() {
        int bus = (address >>> 16) & 0xFF;
        int dev = (address >>> 11) & 0x1F;
        int fn = (address >>> 8) & 0x07;
        return bus == 0 && fn == 0 && (dev == 0 || dev == 5);
    }

    private boolean isS3VgaSelected() {
        int bus = (address >>> 16) & 0xFF;
        int dev = (address >>> 11) & 0x1F;
        int fn = (address >>> 8) & 0x07;
        return (vga == null || !vga.isLegacyIsaVideo())
                && bus == S3_VGA_BUS
                && fn == 0
                && dev == S3_VGA_DEV;
    }

    private void trace(String op, int port, int reg, int value) {
        if (!TRACE || traceCount >= TRACE_LIMIT) {
            return;
        }
        int bus = (address >>> 16) & 0xFF;
        int dev = (address >>> 11) & 0x1F;
        int fn = (address >>> 8) & 0x07;
        System.out.printf(
                "[PCI] %s port=%04X bus=%02X dev=%02X fn=%d reg=%02X value=%02X addr=%08X%n",
                op, port & 0xFFFF, bus, dev, fn, reg & 0xFF, value & 0xFF, address);
        traceCount++;
    }

    // --- Shadow-RAM-Steuerung (Original-Logik) ---

    boolean shadowReadInternal(long address) {
        if (opti386)
            return address >= 0xf0000L && address < 0x100000L && (optiRegisters[2] & 0x80) == 0;
        int mode = shadowMode(address);
        return mode == 2 || mode == 3;
    }

    boolean shadowWriteInternal(long address) {
        if (opti386)
            return address >= 0xf0000L && address < 0x100000L && (optiRegisters[2] & 0x80) != 0;
        int mode = shadowMode(address);
        return mode == 0 || mode == 2;
    }

    String getShadowStateForDebug() {
        return String.format("44=%02X 45=%02X", sis496[0x44] & 0xFF, sis496[0x45] & 0xFF);
    }

    private int shadowMode(long address) {
        if (address < 0xC0000L || address >= 0x100000L) {
            return 1;
        }
        int block = (int) ((address - 0xC0000L) >>> 15);
        if ((sis496[0x44] & (1 << block)) == 0) {
            return 1;
        }
        return sis496[0x45] & 0x03;
    }
}
