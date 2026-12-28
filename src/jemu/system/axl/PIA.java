/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the PIA hardware component for Atari XL/XE.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import jemu.core.device.Device;

public class PIA extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int IO_PORTA = 0xD300;
    public static final int IO_PORTB = 0xD301;
    public static final int IO_PACTL = 0xD302;
    public static final int IO_PBCTL = 0xD303;
    protected Atari800XL atari;
    protected int ddra = 0x00;
    protected int ddrb = 0x00;
    protected int portAOut = 0xFF;
    protected int portBOut = 0xFD;
    protected int pactl = 0x3C;
    protected int pbctl = 0x3C;

    public PIA(Atari800XL atari) {
        super("PIA");
        this.atari = atari;
    }

    @Override
    public void reset() {
        ddra = 0x00;
        ddrb = 0x00;
        portAOut = 0xFF;
        portBOut = 0xFD;
        pactl = 0x3C;
        pbctl = 0x3C;
    }

    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        reg &= 0x03;
        switch (reg) {
            case 0x00:
                if ((pactl & 0x04) == 0) {
                    return ddra & 0xFF;
                }
                return readPortAData();
            case 0x01: // IO_PORTB
                if ((pbctl & 0x04) == 0) {
                    return ddrb & 0xFF;
                }
                return atari.getAtariMemory().getPortB();
                //            case 0x01:
                //                if ((pbctl & 0x04) == 0) {
                //                    return ddrb & 0xFF;
                //                }
                //                return portBOut & 0xFF;
            case 0x02:
                return pactl & 0xFF;
            case 0x03:
                return pbctl & 0xFF;
        }
        return 0xFF;
    }

    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        reg &= 0x03;
        value &= 0xFF;
        switch (reg) {
            case 0x00:
                if ((pactl & 0x04) == 0) {
                    ddra = value;
                } else {
                    portAOut = value;
                    atari.getAtariMemory().getRam()[IO_PORTA] = (byte) readPortAData();
                }
                break;
            case 0x01:
                if ((pbctl & 0x04) == 0) {
                    ddrb = value;
                } else {
                    portBOut = value;
                    atari.getAtariMemory().writePortB(value);
                }
                break;
            case 0x02:
                pactl = value;
                break;
            case 0x03:
                pbctl = value;
                break;
        }
    }

    protected int readPortAData() {
        byte[] ram = atari.getAtariMemory().getRam();
        int input = ram[IO_PORTA] & 0xFF;
        return (portAOut & ddra) | (input & ~ddra) & 0xFF;
    }
}
