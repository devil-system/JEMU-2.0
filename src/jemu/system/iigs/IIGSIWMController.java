/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Apple IIGS IWM (Integrated Woz Machine) Controller.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

/**
 * Apple IIGS IWM (Integrated Woz Machine) Controller.
 *
 * <p>Steuert sowohl 5.25" (Disk II kompatibel) als auch 3.5" Laufwerke. Der Modus wird über $C031
 * Bit 6 umgeschaltet.
 */
public class IIGSIWMController implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final boolean DEBUG = Boolean.getBoolean("jemu.iigs.traceDisk");

    // Sub-Controller
    protected IIGSDiskII disk525;
    protected IIGSSmartPort smartPort;

    // Mode: false = 5.25" (Disk II), true = 3.5" (SmartPort/IWM)
    protected boolean mode35;

    // $C031 DISKREG
    protected int diskReg;
    private int modeRegister;
    private int phases, handshakeReads;

    // IWM State für 3.5" Modus
    protected boolean motorOn;
    protected int selectedDrive; // 0 oder 1
    protected boolean q6State;
    protected boolean q7State;
    protected int dataLatch;
    protected int currentBlock;
    protected int blockOffset;
    protected byte[] blockBuffer;

    public IIGSIWMController(IIGSDiskII disk525, IIGSSmartPort smartPort) {
        this.disk525 = disk525;
        this.smartPort = smartPort;
        this.blockBuffer = new byte[512];
        reset();
    }

    public void reset() {
        mode35 = false;
        diskReg = 0;
        modeRegister = 0;
        phases = 0;
        handshakeReads = 0;
        motorOn = false;
        selectedDrive = 0;
        q6State = false;
        q7State = false;
        dataLatch = 0;
        currentBlock = 0;
        blockOffset = 0;
        disk525.setControllerSelected(true);
    }

    /** Liest DISKREG ($C031). */
    public int readDiskReg() {
        return diskReg;
    }

    /** Schreibt DISKREG ($C031). Bit 6: 0 = 5.25" Modus, 1 = 3.5" Modus */
    public void writeDiskReg(int value) {
        diskReg = value & 0xFF;
        boolean newMode = (value & 0x40) != 0;
        disk525.setControllerSelected(!newMode);

        if (newMode != mode35) {
            mode35 = newMode;
            if (DEBUG) {
                if (DEBUG)
                    System.out.println("IWM: Mode changed to " + (mode35 ? "3.5\"" : "5.25\""));
            }
        }
    }

    /** Liest IWM/Disk II Register ($C0E0-$C0EF). */
    private void touchSwitch(int reg) {
        reg &= 15;
        if (reg < 8) {
            int bit = 1 << (reg >>> 1);
            phases = (reg & 1) != 0 ? phases | bit : phases & ~bit;
        }
        switch (reg) {
            case 8:
                motorOn = false;
                break;
            case 9:
                motorOn = true;
                break;
            case 10:
                selectedDrive = 0;
                break;
            case 11:
                selectedDrive = 1;
                break;
            case 12:
                q6State = false;
                break;
            case 13:
                q6State = true;
                break;
            case 14:
                q7State = false;
                break;
            case 15:
                q7State = true;
                break;
        }
    }

    public int readRegister(int address) {
        boardRegisters.transfer(1);
        touchSwitch(address);
        int data = readDriveRegister(address);
        if ((address & 1) != 0) return 0;
        if (q6State && !q7State) {
            boolean protect =
                    (phases & 0x0a) == 0x0a
                            || (mode35
                                    ? !smartPort.isDiskLoaded(selectedDrive)
                                    : (!disk525.diskLoaded[selectedDrive]
                                            || disk525.writeProtect[selectedDrive]));
            return modeRegister | (motorOn ? 0x20 : 0) | (protect ? 0x80 : 0);
        }
        if (!q6State && q7State) {
            if ((phases & 0x0a) == 0x0a && ++handshakeReads >= 4) {
                handshakeReads = 0;
                return 0x80;
            }
            return 0xc0;
        }
        if (!q6State && !q7State && (phases & 0x0a) == 0x0a) return 0xff;
        return data;
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        touchSwitch(address);
        if ((address & 1) != 0 && q6State && q7State && !motorOn) {
            // The IWM mode latch exists in both 5.25 and 3.5 inch selection.
            if (!mode35) disk525.readRegister(address);
            modeRegister = value & 0x1f;
            return;
        }
        writeDriveRegister(address, value);
    }

    private int readDriveRegister(int address) {
        if (!mode35) {
            // 5.25" Modus - delegiere an Disk II
            return disk525.readRegister(address);
        }

        // 3.5" Modus
        int reg = address & 0x0F;

        switch (reg) {
            case 0x0:
            case 0x2:
            case 0x4:
            case 0x6:
                // Phase lines - nicht verwendet im 3.5" Modus
                return 0;

            case 0x8: // Motor off
                if (motorOn && DEBUG) {
                    if (DEBUG) System.out.println("IWM 3.5: Motor OFF");
                }
                motorOn = false;
                return 0;

            case 0x9: // Motor on
                if (!motorOn && DEBUG) {
                    if (DEBUG) System.out.println("IWM 3.5: Motor ON");
                }
                motorOn = true;
                return 0;

            case 0xA: // Drive 0
                selectedDrive = 0;
                return 0;

            case 0xB: // Drive 1
                selectedDrive = 1;
                return 0;

            case 0xC: // Q6L - Read data
                q6State = false;
                if (!q7State) {
                    return readDataByte();
                }
                return dataLatch;

            case 0xD: // Q6H - Sense/Load
                q6State = true;
                if (!q7State) {
                    // Sense write protect
                    return smartPort.isDiskLoaded(selectedDrive) ? 0x00 : 0x80;
                }
                return dataLatch;

            case 0xE: // Q7L - Read mode
                q7State = false;
                return 0;

            case 0xF: // Q7H - Write mode
                q7State = true;
                return 0;

            default:
                return 0;
        }
    }

    /** Schreibt IWM/Disk II Register. */
    private void writeDriveRegister(int address, int value) {
        if (!mode35) {
            disk525.writeRegister(address, value);
            return;
        }

        int reg = address & 0x0F;

        switch (reg) {
            case 0xD: // Q6H + Write
                q6State = true;
                if (q7State) {
                    writeDataByte(value);
                }
                break;

            case 0xF: // Q7H
                q7State = true;
                break;
        }
    }

    /** Liest ein Byte im 3.5" Modus. */
    protected int readDataByte() {
        if (!motorOn || !smartPort.isDiskLoaded(selectedDrive)) {
            return 0x00;
        }

        // Lade Block wenn nötig
        if (blockOffset == 0 || blockOffset >= 512) {
            byte[] block = smartPort.readBlock(selectedDrive, currentBlock);
            if (block != null) {
                System.arraycopy(block, 0, blockBuffer, 0, 512);
            }
            blockOffset = 0;
        }

        int data = blockBuffer[blockOffset++] & 0xFF;

        // Nächster Block nach 512 Bytes
        if (blockOffset >= 512) {
            currentBlock++;
            blockOffset = 0;
        }

        return data;
    }

    /** Schreibt ein Byte im 3.5" Modus. */
    protected void writeDataByte(int value) {
        dataLatch = value & 0xFF;

        if (!motorOn || !smartPort.isDiskLoaded(selectedDrive)) {
            return;
        }

        blockBuffer[blockOffset++] = (byte) value;

        if (blockOffset >= 512) {
            smartPort.writeBlock(selectedDrive, currentBlock, blockBuffer);
            currentBlock++;
            blockOffset = 0;
        }
    }

    /** Setzt den aktuellen Block (für Seek-Operationen). */
    public void setCurrentBlock(int block) {
        currentBlock = block;
        blockOffset = 0;
    }

    public boolean isMode35() {
        return mode35;
    }
}
