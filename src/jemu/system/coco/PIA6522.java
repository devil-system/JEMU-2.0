/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MC6821 Peripheral Interface Adapter used by every Color Computer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.coco;

import jemu.core.device.Device;

/**
 * MC6821 Peripheral Interface Adapter used by every Color Computer.
 *
 * <p>The class keeps its historical (incorrect) name so existing CoCo code and saved configurations
 * continue to link. It is not a MOS 6522. Registers 0/2 select DDR or peripheral data through
 * control bit 2; registers 1/3 are the independent A/B control registers.
 */
public class PIA6522 extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public Runnable onADataWrite;
    public Runnable onBDataWrite;
    public Runnable onAControlWrite;
    public Runnable onBControlWrite;
    public IntSupplier aInput;
    public IntSupplier bInput;
    public boolean debug = false;

    protected int aData;
    protected int aDDr;
    protected int aCR;
    protected int aIn = 0xff;
    protected boolean aCA1Flag;
    protected boolean aCA2Flag;
    protected boolean aCA1;
    protected boolean aCA2;

    protected int bData;
    protected int bDDr;
    protected int bCR;
    protected int bIn = 0xff;
    protected boolean bCB1Flag;
    protected boolean bCB2Flag;
    protected boolean bCB1;
    protected boolean bCB2;

    private boolean ca2OutputLevel;
    private boolean cb2OutputLevel;

    public PIA6522() {
        super("MC6821 PIA");
    }

    @Override
    public void reset() {
        // MC6821 reset selects the DDRs. Color BASIC programs directions
        // before setting control-register bit 2.
        aData = bData = 0;
        aDDr = bDDr = 0;
        aCR = bCR = 0;
        aIn = bIn = 0xff;
        aCA1Flag = aCA2Flag = bCB1Flag = bCB2Flag = false;
        aCA1 = aCA2 = bCB1 = bCB2 = false;
        ca2OutputLevel = cb2OutputLevel = false;
    }

    public void ca1(int state) {
        boolean now = state != 0;
        if (now != aCA1 && activeEdge(now, aCR, 1)) {
            aCA1Flag = true;
            if ((aCR & 0x38) == 0x20) ca2OutputLevel = true;
        }
        aCA1 = now;
    }

    public void cb1(int state) {
        boolean now = state != 0;
        if (now != bCB1 && activeEdge(now, bCR, 1)) {
            bCB1Flag = true;
            if ((bCR & 0x38) == 0x20) cb2OutputLevel = true;
        }
        bCB1 = now;
    }

    public void ca2(int state) {
        if ((aCR & 0x20) != 0) return;
        boolean now = state != 0;
        if (now != aCA2 && activeEdge(now, aCR, 4)) aCA2Flag = true;
        aCA2 = now;
    }

    public void cb2(int state) {
        if ((bCR & 0x20) != 0) return;
        boolean now = state != 0;
        if (now != bCB2 && activeEdge(now, bCR, 4)) bCB2Flag = true;
        bCB2 = now;
    }

    private boolean activeEdge(boolean newLevel, int cr, int polarityBit) {
        return newLevel == ((cr & (1 << polarityBit)) != 0);
    }

    public boolean ca2Output() {
        return (aCR & 0x20) != 0 && ca2OutputLevel;
    }

    public boolean cb2Output() {
        return (bCR & 0x20) != 0 && cb2OutputLevel;
    }

    public int aOutput() {
        return aData & aDDr;
    }

    public int bOutput() {
        return bData & bDDr;
    }

    public int aDDR() {
        return aDDr;
    }

    public int bDDR() {
        return bDDr;
    }

    public boolean irqa() {
        return (aCA1Flag && (aCR & 0x01) != 0) || (aCA2Flag && (aCR & 0x28) == 0x08);
    }

    public boolean irqb() {
        return (bCB1Flag && (bCR & 0x01) != 0) || (bCB2Flag && (bCR & 0x28) == 0x08);
    }

    @Override
    public int readByte(int address) {
        boardRegisters.transfer(1);
        switch (address & 3) {
            case 0:
                return readData(true);
            case 1:
                return readControl(true);
            case 2:
                return readData(false);
            default:
                return readControl(false);
        }
    }

    @Override
    public int writeByte(int address, int value) {
        boardRegisters.transfer(-1);
        value &= 0xff;
        switch (address & 3) {
            case 0:
                writeData(true, value);
                break;
            case 1:
                writeControl(true, value);
                break;
            case 2:
                writeData(false, value);
                break;
            default:
                writeControl(false, value);
                break;
        }
        return value;
    }

    protected int readData(boolean sideA) {
        if (sideA) {
            if ((aCR & 0x04) == 0) return aDDr;
            if (aInput != null) aIn = aInput.get() & 0xff;
            int result = (aData & aDDr) | (aIn & ~aDDr & 0xff);
            clearAInterrupts();
            dataHandshake(true);
            return result;
        }
        if ((bCR & 0x04) == 0) return bDDr;
        if (bInput != null) bIn = bInput.get() & 0xff;
        int result = (bData & bDDr) | (bIn & ~bDDr & 0xff);
        clearBInterrupts();
        dataHandshake(false);
        return result;
    }

    protected int readControl(boolean sideA) {
        if (sideA) {
            return (aCR & 0x3f) | (aCA1Flag ? 0x80 : 0) | (aCA2Flag ? 0x40 : 0);
        }
        return (bCR & 0x3f) | (bCB1Flag ? 0x80 : 0) | (bCB2Flag ? 0x40 : 0);
    }

    protected void writeData(boolean sideA, int value) {
        if (sideA) {
            if ((aCR & 0x04) == 0) {
                aDDr = value;
            } else {
                aData = value;
                clearAInterrupts();
                dataHandshake(true);
                if (onADataWrite != null) onADataWrite.run();
            }
        } else {
            if ((bCR & 0x04) == 0) {
                bDDr = value;
            } else {
                bData = value;
                clearBInterrupts();
                dataHandshake(false);
                if (onBDataWrite != null) onBDataWrite.run();
            }
        }
    }

    protected void writeControl(boolean sideA, int value) {
        if (sideA) {
            aCR = value & 0x3f;
            updateC2Output(true);
            if (onAControlWrite != null) onAControlWrite.run();
        } else {
            bCR = value & 0x3f;
            updateC2Output(false);
            if (onBControlWrite != null) onBControlWrite.run();
        }
    }

    private void updateC2Output(boolean sideA) {
        int cr = sideA ? aCR : bCR;
        if ((cr & 0x20) == 0) return;
        // In manual output modes the level is in bit 3. Handshake and pulse
        // modes idle high.
        boolean level = (cr & 0x10) != 0 ? (cr & 0x08) != 0 : true;
        if (sideA) ca2OutputLevel = level;
        else cb2OutputLevel = level;
    }

    private void dataHandshake(boolean sideA) {
        int mode = (sideA ? aCR : bCR) & 0x38;
        if (mode == 0x20) {
            if (sideA) ca2OutputLevel = false;
            else cb2OutputLevel = false;
        } else if (mode == 0x28) {
            // No sub-cycle C2 consumer exists here; expose the idle level.
            if (sideA) ca2OutputLevel = true;
            else cb2OutputLevel = true;
        }
    }

    private void clearAInterrupts() {
        aCA1Flag = false;
        aCA2Flag = false;
    }

    private void clearBInterrupts() {
        bCB1Flag = false;
        bCB2Flag = false;
    }

    public interface IntSupplier {
        int get();
    }
}
