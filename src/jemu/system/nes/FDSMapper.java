/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the FDS Mapper hardware component for Nintendo Entertainment System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ===== FDSMapper.java =====
package jemu.system.nes;

public class FDSMapper extends NESMapper {

    protected byte[] biosROM;
    protected byte[] workRAM; // $6000–$DFFF (32 KB)
    protected byte[] chrRAMFDS; // 8 KB CHR-RAM

    protected FDSDiskDrive diskDrive;

    // FDS Audio
    protected byte[] waveTable = new byte[64];
    protected boolean waveWriteEnabled = false;
    protected int waveFreqLow = 0;
    protected int waveFreqHigh = 0;
    protected int waveAccumulator = 0;
    protected int wavePhase = 0;
    protected int waveOutput = 0;
    protected int volumeGain = 32;
    protected boolean volEnvEnabled = false;
    protected int volEnvDir = 0;
    protected int volEnvSpeed = 0;
    protected int modulationGain = 0;
    protected boolean modEnabled = false;
    protected int modFreqLow = 0;
    protected int modFreqHigh = 0;
    protected int modAccumulator = 0;
    protected int[] modulationTable = new int[64];
    protected int modPhase = 0;
    protected int envelopeSpeed = 0xFF;
    protected int masterVolume = 0;

    public FDSMapper(NES nes, byte[] biosROM) {
        super(nes);
        this.biosROM = biosROM;
        workRAM = new byte[0x8000];
        chrRAMFDS = new byte[0x2000];
        diskDrive = new FDSDiskDrive(nes);
    }

    public void setFDSCartridge(FDSCartridge cartridge) {
        diskDrive.setCartridge(cartridge);
    }

    // =========================================================================
    // Reset
    // =========================================================================

    @Override
    public void reset() {
        for (int i = 0; i < workRAM.length; i++) workRAM[i] = 0;
        for (int i = 0; i < chrRAMFDS.length; i++) chrRAMFDS[i] = 0;

        waveWriteEnabled = false;
        waveAccumulator = 0;
        wavePhase = 0;
        waveOutput = 0;
        waveFreqLow = 0;
        waveFreqHigh = 0;
        volumeGain = 32;
        masterVolume = 0;
        envelopeSpeed = 0xFF;
        modEnabled = false;
        modAccumulator = 0;

        diskDrive.reset();
        System.out.println("FDS Mapper reset");
    }

    // =========================================================================
    // CPU memory map
    //  $4020–$4026  FDS disk / timer registers (write)
    //  $4030–$4033  FDS status registers (read)
    //  $4040–$408A  FDS audio registers
    //  $6000–$DFFF  Work RAM (32 KB)
    //  $E000–$FFFF  BIOS ROM (8 KB)
    // =========================================================================

    @Override
    public void writeCPU(int address, int value) {
        // FDS disk-drive registers
        if (address >= 0x4020 && address <= 0x4026) {
            diskDrive.writeRegister(address, value);
            return;
        }
        // FDS audio
        if (address >= 0x4040 && address <= 0x408A) {
            writeAudioRegister(address, value);
            return;
        }
        // Work RAM $6000–$DFFF
        if (address >= 0x6000 && address <= 0xDFFF) {
            workRAM[address - 0x6000] = (byte) value;
            return;
        }
        // Writes to BIOS area ignored
    }

    @Override
    public int readCPU(int address) {
        // FDS status registers
        if (address >= 0x4030 && address <= 0x4033) {
            return diskDrive.readRegister(address);
        }
        // FDS audio
        if (address >= 0x4040 && address <= 0x408A) {
            return readAudioRegister(address);
        }
        // Work RAM $6000–$DFFF
        if (address >= 0x6000 && address <= 0xDFFF) {
            return workRAM[address - 0x6000] & 0xFF;
        }
        // BIOS ROM $E000–$FFFF
        if (address >= 0xE000 && biosROM != null) {
            int offset = address - 0xE000;
            if (offset < biosROM.length) {
                return biosROM[offset] & 0xFF;
            }
            return biosROM[offset & (biosROM.length - 1)] & 0xFF;
        }
        return 0xFF;
    }

    // =========================================================================
    // CHR (all RAM on FDS)
    // =========================================================================

    @Override
    public int readCHR(int address) {
        return chrRAMFDS[address & 0x1FFF] & 0xFF;
    }

    @Override
    public void writeCHR(int address, int value) {
        chrRAMFDS[address & 0x1FFF] = (byte) value;
    }

    // =========================================================================
    // Audio
    // =========================================================================

    protected int readAudioRegister(int address) {
        if (address >= 0x4040 && address <= 0x407F) {
            return waveTable[address - 0x4040] & 0x3F;
        }
        switch (address) {
            case 0x4090:
                return volumeGain & 0x3F;
            case 0x4092:
                return modulationGain & 0x3F;
            default:
                return 0x00;
        }
    }

    protected void writeAudioRegister(int address, int value) {
        if (address >= 0x4040 && address <= 0x407F) {
            if (waveWriteEnabled) {
                waveTable[address - 0x4040] = (byte) (value & 0x3F);
            }
            return;
        }
        switch (address) {
            case 0x4080:
                if ((value & 0x80) != 0) {
                    volumeGain = value & 0x3F;
                } else {
                    volEnvEnabled = true;
                    volEnvDir = (value & 0x40) != 0 ? 1 : 0;
                    volEnvSpeed = value & 0x3F;
                }
                break;
            case 0x4082:
                waveFreqLow = value & 0xFF;
                break;
            case 0x4083:
                waveFreqHigh = value & 0x0F;
                if ((value & 0x80) != 0) {
                    volEnvEnabled = false;
                    modEnabled = false;
                }
                break;
            case 0x4084:
                if ((value & 0x80) != 0) {
                    modulationGain = value & 0x3F;
                } else {
                    modEnabled = true;
                    modulationGain = value & 0x3F;
                }
                break;
            case 0x4086:
                modFreqLow = value & 0xFF;
                break;
            case 0x4087:
                modFreqHigh = value & 0x0F;
                if ((value & 0x80) != 0) {
                    modEnabled = false;
                    modAccumulator = 0;
                }
                break;
            case 0x4088:
                if (!modEnabled) {
                    modulationTable[modPhase & 0x3F] = value & 0x07;
                    modulationTable[(modPhase + 1) & 0x3F] = value & 0x07;
                    modPhase = (modPhase + 2) & 0x3F;
                }
                break;
            case 0x4089:
                waveWriteEnabled = (value & 0x80) != 0;
                masterVolume = value & 0x03;
                break;
            case 0x408A:
                envelopeSpeed = value & 0xFF;
                break;
        }
    }

    // =========================================================================
    // Per-CPU-cycle
    // =========================================================================

    @Override
    public void cycle() {
        diskDrive.cycle();
        tickWaveTable();
    }

    protected void tickWaveTable() {
        if (waveWriteEnabled) return;
        int freq = (waveFreqHigh << 8) | waveFreqLow;
        if (freq == 0) return;
        waveAccumulator += freq;
        if (waveAccumulator >= 0x10000) {
            waveAccumulator -= 0x10000;
            wavePhase = (wavePhase + 1) & 0x3F;
        }
        int sample = waveTable[wavePhase] & 0x3F;
        int vol = Math.min(volumeGain, 32);
        waveOutput = (sample * vol) >> 5;
        int[] mvTable = {2, 4, 8, 16};
        int mv = mvTable[masterVolume & 0x03];
        waveOutput = Math.min((waveOutput * mv) >> 4, 63);
    }

    // =========================================================================
    // Accessors
    // =========================================================================

    public int getAudioOutput() {
        return waveOutput;
    }

    public FDSDiskDrive getDiskDrive() {
        return diskDrive;
    }

    @Override
    public boolean isIRQActive() {
        return diskDrive.isIRQActive();
    }
}
