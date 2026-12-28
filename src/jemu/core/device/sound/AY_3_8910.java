/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      AY-3-8910/8912/8913 Programmable Sound Generator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import jemu.core.device.*;

/**
 * AY-3-8910/8912/8913 Programmable Sound Generator
 *
 * @author JEMU Team
 */
public class AY_3_8910 extends SoundDevice implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int BDIR_MASK = 0x04;
    public static final int BC2_MASK = 0x02;
    public static final int BC1_MASK = 0x01;

    public static final int PORT_A = 0;
    public static final int PORT_B = 1;

    // Possible states (CPC-style access)
    protected static final int INACTIVE = 0;
    protected static final int LATCH = 1;
    protected static final int READ = 2;
    protected static final int WRITE = 3;

    protected static final int[] STATES = {
        INACTIVE, LATCH, INACTIVE, READ, LATCH, INACTIVE, WRITE, LATCH
    };

    // Registers
    protected static final int AFINE = 0;
    protected static final int ACOARSE = 1;
    protected static final int BFINE = 2;
    protected static final int BCOARSE = 3;
    protected static final int CFINE = 4;
    protected static final int CCOARSE = 5;
    protected static final int NOISEPERIOD = 6;
    protected static final int ENABLE = 7;
    protected static final int AVOL = 8;
    protected static final int BVOL = 9;
    protected static final int CVOL = 10;
    protected static final int EFINE = 11;
    protected static final int ECOARSE = 12;
    protected static final int ESHAPE = 13;
    protected static final int REG_PORTA = 14;
    protected static final int REG_PORTB = 15;

    // Bits of ENABLE register
    protected static final int ENABLE_A = 0x01;
    protected static final int ENABLE_B = 0x02;
    protected static final int ENABLE_C = 0x04;
    protected static final int NOISE_A = 0x08;
    protected static final int NOISE_B = 0x10;
    protected static final int NOISE_C = 0x20;
    protected static final int PORT_A_OUT = 0x40;
    protected static final int PORT_B_OUT = 0x80;

    protected int maxReg = REG_PORTB;
    protected int[] regs = new int[16];
    protected int selReg = 0;
    protected int bdirBC2BC1 = 0;
    protected int state = INACTIVE;
    protected int clockSpeed = 1000000;

    // I/O Ports with better handling
    protected Device portADevice = null;
    protected Device portBDevice = null;
    protected int portAReadPort = 0;
    protected int portBReadPort = 0;
    protected int portAWritePort = 0;
    protected int portBWritePort = 0;
    protected int portALatch = 0xFF; // Output latch
    protected int portBLatch = 0xFF;

    protected int divide;

    protected int periodA, periodB, periodC, periodNoise, periodEnv;
    protected int countA, countB, countC, countNoise, countEnv;
    protected int outputA, outputB, outputC, outputNoise;
    protected int volumeA, volumeB, volumeC, volumeEnv;
    protected boolean envA, envB, envC;
    public int outA;
    public int outB;
    public int outC;
    protected int random;
    protected int envStep, hold, alternate, attack, holding;
    protected int regMask;

    protected int[] levels = {0, 1, 2, 3, 4, 5, 7, 10, 13, 17, 21, 27, 37, 47, 65, 127};

    protected static final int[] READ_MASK = {
        0xff, 0x0f, 0xff, 0x0f, 0xff, 0x0f, 0x1f, 0xff, 0x1f, 0x1f, 0x1f, 0xff, 0xff, 0x0f, 0xff,
        0xff
    };

    // Debug
    protected boolean debug = false;

    public AY_3_8910() {
        this(SoundUtil.getSoundPlayer(true));
    }

    protected AY_3_8910(SoundPlayer output) {
        super("AY-3-8910/2/3 Programmable Sound Generator");
        player = output;
        player.setFormat(SoundUtil.UPCM8);
        initialise(1000000);
    }

    public final void initialise(int clockSpeed) {
        setClockSpeed(clockSpeed);
        reset();
    }

    public void setClockSpeed(int value) {
        clockSpeed = value;
    }

    public void setRegMask(int value) {
        regMask = value & 0xf0;
    }

    @Override
    public void reset() {
        divide = 15;
        selReg = 0;
        bdirBC2BC1 = 0;
        state = INACTIVE;
        // CPCE/JAMSI power-on state. In particular, all tone/noise mixer
        // inputs start disabled, so a reset cannot briefly replay a channel
        // with stale divider/volume state before firmware programs the AY.
        random = 0x7fffff;
        outputA = outputB = outputC = 0;
        outputNoise = 1;
        countA = countB = countC = countNoise = countEnv = 0;
        periodA = periodB = periodC = periodNoise = 1;
        periodEnv = 0x1a;
        volumeA = volumeB = volumeC = volumeEnv = 0;
        envA = envB = envC = false;
        envStep = 0;
        hold = alternate = attack = holding = 0;
        outA = outB = outC = 0;
        portALatch = 0xFF;
        portBLatch = 0xFF;
        for (int i = 0; i <= REG_PORTB; i++) {
            regs[i] = 0;
        }
        regs[ENABLE] = 0x3f;
        regs[EFINE] = 0x0d;
        regs[ESHAPE] = 0x18;
        updateRegister(ESHAPE, regs[ESHAPE]);
    }

    /** Set selected register (MSX-style: port 0xA0) */
    public void setSelectedRegister(int value) {
        selReg = value & 0x0F;
        if (debug) {
            System.out.println("PSG: Select register " + selReg);
        }
    }

    /** Get currently selected register */
    public int getSelectedRegister() {
        return selReg;
    }

    /** CPC-style access via BDIR/BC2/BC1 control signals */
    public void setBDIR_BC2_BC1(int value, int dataValue) {
        if (bdirBC2BC1 != value) {
            bdirBC2BC1 = value;
            state = STATES[bdirBC2BC1];
            writePort(0, dataValue);
        }
    }

    /** CPC-style read port */
    @Override
    public int readPort(int port) {
        if (selReg != 0) {
            return state == READ ? readRegister(selReg) : 0xff;
        }
        return 0xff;
    }

    /** CPC-style write port */
    @Override
    public void writePort(int port, int value) {
        switch (state) {
            case LATCH:
                selReg = value & 0xff;
                break;
            case WRITE:
                if ((selReg & 0xf0) == regMask) setRegister(selReg & 0x0f, value);
                break;
        }
    }

    /** Get raw register value (no I/O port reading) */
    public int getRegister(int index) {
        return regs[index & 0x0F];
    }

    /** Read register value (MSX-style: port 0xA2) */
    public int readRegister() {
        return readRegister(selReg);
    }

    /** Read specific register value */
    public int readRegister(int index) {
        boardRegisters.transfer(1);
        index &= 0x0F;

        if (index > maxReg) {
            return 0xFF;
        }

        if (index < REG_PORTA) {
            // Normal registers
            return regs[index] & READ_MASK[index];
        }

        // I/O Port handling
        if (index == REG_PORTA) {
            return readPortA();
        } else {
            return readPortB();
        }
    }

    /**
     * Read Port A (Register 14)
     *
     * <p>On MSX, Port A is typically used for: - Joystick input (accent accent accent accent accent
     * bits 0-5) - Keyboard accent accent accent row accent accent accent data (accent accent accent
     * sometimes) - Accent Cassette accent accent input
     */
    protected int readPortA() {
        int enable = regs[ENABLE];

        // Check if Port A is configured as input
        if ((enable & PORT_A_OUT) == 0) {
            // Port A is INPUT - read from external device
            if (portADevice != null) {
                int value = portADevice.readPort(portAReadPort);
                if (debug) {
                    System.out.println(
                            "PSG: Read Port A (input) = 0x" + Integer.toHexString(value & 0xFF));
                }
                return value & 0xFF;
            } else {
                // No device connected - return 0xFF (all high, nothing pressed)
                if (debug) {
                    System.out.println("PSG: Read Port A (no device) = 0xFF");
                }
                return 0xFF;
            }
        } else {
            // Port A is OUTPUT - return latch value
            if (debug) {
                System.out.println(
                        "PSG: Read Port A (output latch) = 0x"
                                + Integer.toHexString(portALatch & 0xFF));
            }
            return portALatch;
        }
    }

    /** Read Port B (Register 15) */
    protected int readPortB() {
        int enable = regs[ENABLE];

        if ((enable & PORT_B_OUT) == 0) {
            // Port B is INPUT
            if (portBDevice != null) {
                return portBDevice.readPort(portBReadPort) & 0xFF;
            }
            return 0xFF;
        } else {
            // Port B is OUTPUT
            return portBLatch;
        }
    }

    /** Write to currently selected register (MSX-style: port 0xA1) */
    public void writeRegister(int value) {
        boardRegisters.transfer(-1);
        setRegister(selReg, value);
    }

    /** Write to specific register */
    public void setRegister(int index, int value) {
        index &= 0x0F;
        value &= 0xFF;

        if (index > maxReg) {
            return;
        }

        if (debug && (index == REG_PORTA || index == REG_PORTB || index == ENABLE)) {
            System.out.println("PSG: Write R" + index + " = 0x" + Integer.toHexString(value));
        }

        if (index < REG_PORTA) {
            // Normal sound registers
            if (index == ESHAPE || regs[index] != value) {
                regs[index] = value;
                updateRegister(index, value);
            }
        } else if (index == REG_PORTA) {
            // Port A write
            regs[index] = value;
            portALatch = value;
            if ((regs[ENABLE] & PORT_A_OUT) != 0 && portADevice != null) {
                portADevice.writePort(portAWritePort, value);
            }
        } else {
            // Port B write
            regs[index] = value;
            portBLatch = value;
            if ((regs[ENABLE] & PORT_B_OUT) != 0 && portBDevice != null) {
                portBDevice.writePort(portBWritePort, value);
            }
        }
    }

    /** Update internal state when a register changes */
    protected void updateRegister(int index, int value) {
        switch (index) {
            case ACOARSE:
            case AFINE:
                periodA = ((regs[ACOARSE] & 0x0f) << 8) | regs[AFINE];
                if (periodA == 0) periodA = 1;
                break;

            case BCOARSE:
            case BFINE:
                periodB = ((regs[BCOARSE] & 0x0f) << 8) | regs[BFINE];
                if (periodB == 0) periodB = 1;
                break;

            case CCOARSE:
            case CFINE:
                periodC = ((regs[CCOARSE] & 0x0f) << 8) | regs[CFINE];
                if (periodC == 0) periodC = 1;
                break;

            case NOISEPERIOD:
                periodNoise = value & 0x1f;
                if (periodNoise == 0) periodNoise = 1;
                break;

            case ENABLE:
                // Direction bits updated - nothing else to do
                break;

            case AVOL:
                volumeA = value & 0x0f;
                envA = (value & 0x10) != 0;
                break;

            case BVOL:
                volumeB = value & 0x0f;
                envB = (value & 0x10) != 0;
                break;

            case CVOL:
                volumeC = value & 0x0f;
                envC = (value & 0x10) != 0;
                break;

            case EFINE:
            case ECOARSE:
                periodEnv = ((regs[ECOARSE] << 8) | regs[EFINE]) << 1;
                if (periodEnv == 0) periodEnv = 1;
                break;

            case ESHAPE:
                attack = (value & 0x04) == 0 ? 0 : 0x0f;
                if ((value & 0x08) == 0) {
                    hold = 1;
                    alternate = attack;
                } else {
                    hold = value & 0x01;
                    alternate = value & 0x02;
                }
                envStep = 0x0f;
                countEnv = 0;
                holding = 0;
                volumeEnv = attack ^ 0x0f;
                break;
        }
    }

    @Override
    public void cycle() {
        if (divide == 0) {
            divide = 7;

            if (++countA >= periodA) {
                countA = 0;
                outputA ^= 1;
            }

            if (++countB >= periodB) {
                countB = 0;
                outputB ^= 1;
            }

            if (++countC >= periodC) {
                countC = 0;
                outputC ^= 1;
            }

            if (++countNoise >= periodNoise) {
                countNoise = 0;
                if (((random + 1) & 2) != 0) outputNoise ^= 1;

                if ((random & 1) != 0) random ^= 0x24000;
                random >>= 1;
            }

            int enable = regs[ENABLE];
            int enableA = (outputA | (enable & 0x01)) & (outputNoise | ((enable >> 3) & 0x01));
            int enableB =
                    (outputB | ((enable >> 1) & 0x01)) & (outputNoise | ((enable >> 4) & 0x01));
            int enableC =
                    (outputC | ((enable >> 2) & 0x01)) & (outputNoise | ((enable >> 5) & 0x01));

            if (holding == 0) {
                if (++countEnv >= periodEnv) {
                    countEnv = 0;

                    if (envStep == 0) {
                        if (hold != 0) {
                            if (alternate != 0) attack ^= 0x0f;
                            holding = 1;
                        } else {
                            if (alternate != 0) attack ^= 0x0f;
                            envStep = 0x0f;
                        }
                    } else {
                        envStep--;
                    }
                }
            }
            volumeEnv = envStep ^ attack;

            outA = levels[enableA * (envA ? volumeEnv : volumeA)];
            outB = levels[enableB * (envB ? volumeEnv : volumeB)];
            outC = levels[enableC * (envC ? volumeEnv : volumeC)];
        } else {
            divide--;
        }
    }

    public void writeAudio() {
        player.writeStereo(outA + outB, outB + outC);
    }

    /** Mix a signed 16-bit expansion sample into this player's unsigned 8-bit stream. */
    public void writeAudio(int expansionSample) {
        int pcm = expansionSample / 256;
        player.writeStereo(
                Math.max(0, Math.min(255, 128 + (outA + outB + pcm) / 2)),
                Math.max(0, Math.min(255, 128 + (outB + outC + pcm) / 2)));
    }

    /** Set device for reading Port A (Register 14) */
    public void setReadDevice(int port, Device device, int readPort) {
        if (port == PORT_A) {
            portADevice = device;
            portAReadPort = readPort;
            if (debug) {
                System.out.println("PSG: Port A read device set, port=" + readPort);
            }
        } else {
            portBDevice = device;
            portBReadPort = readPort;
        }
    }

    /** Set device for writing to Port A/B */
    public void setWriteDevice(int port, Device device, int writePort) {
        if (port == PORT_A) {
            portADevice = device;
            portAWritePort = writePort;
        } else {
            portBDevice = device;
            portBWritePort = writePort;
        }
    }

    /** Enable debug output */
    public void setDebug(boolean debug) {
        this.debug = debug;
    }
}
