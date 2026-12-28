/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Local sample memory and indexed registers of the InterWave synthesizer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.util.Arrays;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

/** Local sample memory and indexed registers of the InterWave synthesizer. */
final class PC486InterWave {
    private static final int BANK_SIZE = 4 * 1024 * 1024;
    private static final int RAM_SIZE = 2 * BANK_SIZE;
    private static final int DEFAULT_BASE = 0x240;
    private static final int VOICE_SELECT = 0x322;
    private static final int REGISTER_SELECT = 0x323;
    private static final int DATA_LOW = 0x324;
    private static final int DATA_HIGH = 0x325;
    private static final int RAM_DATA = 0x327;
    private static final int ADDRESS_LOW = 0x43;
    private static final int ADDRESS_HIGH = 0x44;
    private static final int DMA_CONTROL = 0x41;
    private static final int DMA_ADDRESS = 0x42;
    private static final int SYNTH_RESET = 0x4c;
    private static final int MEMORY_CONTROL = 0x53;
    private static final int VERSION = 0x5b;
    private static final int REVISION = 0x10;

    // GRV0001 serial identifier and Wave & Codec descriptor from the EEPROM dump.
    private static final byte[] SERIAL = decode("1e560001d117000030");
    private static final byte[] RESOURCES =
            decode(
                    "0a1010821d0047726176697320556c747261536f756e6420506c756720262050"
                            + "6c6179151e56000002820c0057617665202620436f64656331002200982a2012"
                            + "2a80124701200220020110470120032003010847012c032c030104310122009c"
                            + "2aea192aea194701200220020110470120032003010847012c032c0301043101"
                            + "2200982a20122a80124701400240020110470140034003010847014c034c0301"
                            + "04310122009c2aea192aea194701400240020110470140034003010847014c03"
                            + "4c030104310122009c2aea192aea194701300230020110470130033003010847"
                            + "013c033c030104310122009c2aea192aea194701500250020110470150035003"
                            + "010847015c035c030104310122009c2aea192aea194701600260020110470160"
                            + "036003010847016c036c030104387933");

    private final int[] configuration = new int[256];
    private int pnpRegister;
    private int key = 0x6a;
    private int keyBytes;
    private int readAddress;
    private int cardNumber;
    private int logicalDevice;
    private int serialBit;
    private int resourceIndex;
    private boolean secondSerialRead;
    private boolean configurationMode;
    private boolean isolated;
    private boolean selected;

    private final byte[] sampleRam = new byte[RAM_SIZE];
    private final int[] registers = new int[128];

    private final boolean threadedAudio;

    PC486InterWave() {
        this(false);
    }

    PC486InterWave(boolean threadedAudio) {
        this.threadedAudio = threadedAudio;
        reset();
    }

    private int selectedRegister;
    private int selectedVoice;
    private final int[][] voices = new int[32][14];
    private final int[] positions = new int[32];
    private final int[] rampVolumes = new int[32];
    private int rampInterrupts;
    private int voiceInterrupts;
    private static final boolean TRACE =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.traceInterWave", "false"));
    private static final int PORT_TRACE_LIMIT = 96;
    private int tracedPorts;
    private int lastTracePort = -1;
    private int lastTraceValue;
    private String lastTraceDirection;
    private boolean reportedSample;
    private boolean reportedPcm;
    private SoundPlayer player;
    private long audioCycles;
    private PC486DMA dma;
    private PC486PIC pic;
    private final byte[] dmaBuffer = new byte[4096];
    private static final int[] LEGACY_IRQS = {-1, 2, 5, 3, 7, 11, 12, 15};
    private static final int[] LEGACY_DMAS = {-1, 1, 3, 5, 6, 7, -1, -1};
    private int legacyLatch;
    private int legacyRegister;
    private int dmaOffset;
    private boolean dmaPending;
    private boolean dmaComplete;

    void connectDma(PC486DMA dmaController, PC486PIC interruptController) {
        dma = dmaController;
        pic = interruptController;
    }

    private void serviceDma() {
        if (!dmaPending || dma == null) {
            return;
        }
        int channel = configuration[0x74];
        int control = registers[DMA_CONTROL] >>> 8;
        if (!dma.isChannelReady(channel)) {
            return;
        }
        int base = registers[DMA_ADDRESS] << 4;
        if ((control & 4) != 0) {
            base = (base & 0xc0000) | ((base & 0x1ffff) << 1);
        }
        int address = (base + dmaOffset) & 0xfffff;
        int length = Math.min(dmaBuffer.length, 0x100000 - address);
        int count;
        if ((control & 2) == 0) {
            count = dma.transferFromMemory(channel, dmaBuffer, 0, length);
            for (int i = 0; i < count; i++) {
                sampleRam[address + i] =
                        (byte) (dmaBuffer[i] ^ dmaSignMask(control, dmaOffset + i));
            }
        } else {
            for (int i = 0; i < length; i++) {
                dmaBuffer[i] =
                        (byte) (sampleRam[address + i] ^ dmaSignMask(control, dmaOffset + i));
            }
            count = dma.transferToMemory(channel, dmaBuffer, 0, length);
        }
        dmaOffset += count;
        if (dma.isTerminalCount(channel)) {
            dmaPending = false;
            dmaComplete = true;
            if (TRACE) {
                System.out.printf("[GUS] DMA%d completed, %d bytes%n", channel, dmaOffset);
            }
            if ((control & 0x20) != 0 && pic != null && configuration[0x70] >= 0) {
                pic.pulseIRQ(configuration[0x70] & 15);
            }
        }
    }

    private static int dmaSignMask(int control, int offset) {
        return (control & 0x80) != 0 && ((control & 0x40) == 0 || (offset & 1) != 0) ? 0x80 : 0;
    }

    void advanceCycles(int cycles, int cpuClock) {
        serviceDma();
        if ((registers[SYNTH_RESET] & 0x300) != 0x300) {
            return;
        }
        audioCycles += 44100L * cycles;
        while (audioCycles >= cpuClock) {
            audioCycles -= cpuClock;
            int stereo = mixFrame();
            if (player == null && stereo != 0x8080) {
                player =
                        threadedAudio
                                ? new jemu.core.device.sound.ThreadedJavaSound(256)
                                : SoundUtil.getSoundPlayer(256, true);
                player.setFormat(SoundUtil.UPCM8);
                player.play();
                if (TRACE && !reportedPcm) {
                    System.out.println("[GUS] Non-silent PCM reached JavaSound");
                    reportedPcm = true;
                }
            }
            if (player != null) {
                player.writeStereo(stereo >>> 8, stereo & 0xff);
            }
        }
    }

    void closeAudio() {
        if (player != null) {
            player.stop();
            player.dispose();
            player = null;
        }
    }

    int mixFrame() {
        int left = 0;
        int right = 0;
        int activeVoices = Math.max(14, ((registers[0x0e] >>> 8) & 31) + 1);
        for (int i = 0; i < activeVoices; i++) {
            int[] voice = voices[i];
            int control = voice[0] >>> 8;
            if ((control & 3) != 0 || voice[1] == 0) {
                continue;
            }
            int position = positions[i];
            int address = position >>> 9;
            int sample;
            if ((control & 4) != 0) {
                address = (address & 0xc0000) | ((address << 1) & 0x3fffe);
                sample = sampleRam[address + 1];
            } else {
                sample = sampleRam[address];
            }
            int volume = Math.min(4095, rampVolumes[i] >>> 10);
            int amplitude = sample * (256 + (volume & 255)) >> (23 - (volume >>> 8));
            int pan = (voice[12] >>> 8) & 15;
            left += amplitude * (15 - pan) / 15;
            right += amplitude * pan / 15;
            int step = (voice[1] >>> 1) * 14 / activeVoices;
            position += (control & 0x40) != 0 ? -step : step;
            int start = voiceAddress(voice, 2);
            int end = voiceAddress(voice, 4);
            boolean backwards = (control & 0x40) != 0;
            if (backwards ? position < start : position >= end) {
                if ((control & 0x20) != 0) {
                    raiseVoiceInterrupt(i);
                }
                if ((control & 8) == 0 || start >= end) {
                    voice[0] |= 0x300;
                    position = backwards ? start : end;
                } else if ((control & 16) != 0) {
                    voice[0] ^= 0x4000;
                    position = backwards ? start : end - 1;
                } else {
                    position = backwards ? end - 1 : start;
                }
            }
            positions[i] = position;
            advanceRamp(i, activeVoices);
        }
        return (Math.max(0, Math.min(255, 128 + left)) << 8)
                | Math.max(0, Math.min(255, 128 + right));
    }

    private void advanceRamp(int index, int activeVoices) {
        int[] voice = voices[index];
        int control = voice[13] >>> 8;
        int rate = voice[6] >>> 8;
        if ((control & 3) != 0 || (rate & 63) == 0) {
            return;
        }
        int step = ((rate & 63) * 512 >> (3 * (rate >>> 6))) * 14 / activeVoices;
        boolean down = (control & 0x40) != 0;
        int start = (voice[7] >>> 8) << 14;
        int end = (voice[8] >>> 8) << 14;
        int volume = rampVolumes[index] + (down ? -step : step);
        if (down ? volume <= start : volume >= end) {
            if ((control & 0x20) != 0) {
                boolean first = (voiceInterrupts | rampInterrupts) == 0;
                rampInterrupts |= 1 << index;
                if (first) {
                    pulseSynthInterrupt();
                }
            }
            if ((control & 8) == 0 || end <= start) {
                voice[13] |= 0x100;
                volume = down ? start : end;
            } else if ((control & 16) != 0) {
                voice[13] ^= 0x4000;
                volume = down ? start : end;
            } else {
                volume = down ? end : start;
            }
        }
        rampVolumes[index] = Math.max(0, volume);
    }

    private void raiseVoiceInterrupt(int voice) {
        int previous = voiceInterrupts | rampInterrupts;
        voiceInterrupts |= 1 << voice;
        if (previous == 0) {
            pulseSynthInterrupt();
        }
    }

    private void pulseSynthInterrupt() {
        if (pic != null && configuration[0x70] >= 0 && (registers[SYNTH_RESET] & 0x400) != 0) {
            pic.pulseIRQ(configuration[0x70]);
        }
    }

    private static int voiceAddress(int[] voice, int highRegister) {
        return ((voice[highRegister] & 0x1fff) << 16) | voice[highRegister + 1];
    }

    private int[] selectedRegisters() {
        return (selectedRegister & 0x7f) < voices[selectedVoice].length
                ? voices[selectedVoice]
                : registers;
    }

    private int readRegister() {
        int register = selectedRegister & 0x7f;
        if (register == 0x0f) {
            int pending = voiceInterrupts | rampInterrupts;
            if (pending == 0) {
                return 0xe000;
            }
            int voice = Integer.numberOfTrailingZeros(pending);
            int bit = 1 << voice;
            int status = 0x20 | voice;
            if ((voiceInterrupts & bit) == 0) {
                status |= 0x80;
            }
            if ((rampInterrupts & bit) == 0) {
                status |= 0x40;
            }
            voiceInterrupts &= ~bit;
            rampInterrupts &= ~bit;
            return status << 8;
        }
        if (register == 9) {
            return (rampVolumes[selectedVoice] >>> 6) & 0xffff;
        }
        if (register == 10 || register == 11) {
            int position = positions[selectedVoice];
            return register == 10 ? position >>> 16 : position & 0xffff;
        }
        return selectedRegisters()[register];
    }

    private void writeRegister(int value) {
        int register = selectedRegister & 0x7f;
        int[] target = selectedRegisters();
        if (register == 0) {
            if ((value & 0xa000) == 0xa000) {
                raiseVoiceInterrupt(selectedVoice);
            } else {
                voiceInterrupts &= ~(1 << selectedVoice);
            }
            if (TRACE && (target[0] & 0x300) != 0 && (value & 0x300) == 0) {
                System.out.printf(
                        "[GUS] Voice %d started, frequency=%04x volume=%04x%n",
                        selectedVoice, target[1], target[9]);
            }
        }
        target[register] = value;
        if (register == 9) {
            rampVolumes[selectedVoice] = value << 6;
        } else if (register == 13 && (value & 0xa000) != 0xa000) {
            rampInterrupts &= ~(1 << selectedVoice);
        }
        if (register == 10 || register == 11) {
            positions[selectedVoice] = voiceAddress(target, 10);
        }
    }

    boolean handlesReadPort(int port) {
        return configurationMode && readAddress != 0 && port == readAddress
                || handlesSynthPort(port);
    }

    boolean handlesWritePort(int port) {
        return port == 0x279 || port == 0xa79 || handlesSynthPort(port);
    }

    private boolean handlesSynthPort(int port) {
        int base = synthBase();
        int offset = port - base + 0x320;
        return base != 0
                && (configuration[0x30] & 1) != 0
                && (isLegacyPort(port)
                        || (offset >= VOICE_SELECT && offset <= DATA_HIGH)
                        || offset == RAM_DATA);
    }

    private boolean isLegacyPort(int port) {
        int base = legacyBase();
        int offset = port - base;
        return base != 0 && (offset == 0 || offset == 6 || offset == 11 || offset == 15);
    }

    private int legacyBase() {
        return (configuration[0x60] << 8) | configuration[0x61];
    }

    private int synthBase() {
        return (configuration[0x62] << 8) | configuration[0x63];
    }

    private static byte[] decode(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return bytes;
    }

    private int readConfiguration() {
        if (pnpRegister == 1 && isolated && serialBit < SERIAL.length * 8) {
            int bit = (SERIAL[serialBit / 8] >>> (serialBit % 8)) & 1;
            int value = bit == 0 ? 0 : secondSerialRead ? 0xaa : 0x55;
            if (secondSerialRead) {
                serialBit++;
            }
            secondSerialRead = !secondSerialRead;
            return value;
        }
        if (!selected) {
            return 0xff;
        }
        switch (pnpRegister) {
            case 4:
                if (resourceIndex < 0) {
                    return SERIAL[SERIAL.length + resourceIndex++] & 0xff;
                }
                return resourceIndex < RESOURCES.length ? RESOURCES[resourceIndex++] & 0xff : 0xff;
            case 5:
                return 1;
            case 6:
                return cardNumber;
            case 7:
                return logicalDevice;
            default:
                return logicalDevice == 0 ? configuration[pnpRegister] : 0;
        }
    }

    private void writeAddress(int value) {
        if (configurationMode) {
            pnpRegister = value;
        } else if (value == key) {
            key = (key >>> 1) | (((key ^ (key >>> 1)) & 1) << 7);
            if (++keyBytes == 32) {
                configurationMode = true;
                keyBytes = 0;
                key = 0x6a;
            }
        } else {
            keyBytes = 0;
            key = 0x6a;
        }
    }

    private void writeConfiguration(int value) {
        if (!configurationMode) {
            return;
        }
        switch (pnpRegister) {
            case 0:
                readAddress = (value << 2) | 3;
                break;
            case 2:
                if ((value & 1) != 0) {
                    Arrays.fill(configuration, 0);
                }
                if ((value & 2) != 0) {
                    configurationMode = false;
                    isolated = false;
                    selected = false;
                }
                if ((value & 4) != 0) {
                    cardNumber = 0;
                }
                break;
            case 3:
                isolated = value == 0 && cardNumber == 0;
                selected = value != 0 && value == cardNumber;
                serialBit = 0;
                secondSerialRead = false;
                resourceIndex = selected ? -SERIAL.length : 0;
                break;
            case 6:
                if (isolated) {
                    cardNumber = value;
                    isolated = false;
                    selected = true;
                }
                break;
            case 7:
                if (selected) {
                    logicalDevice = value;
                }
                break;
            default:
                if (selected && logicalDevice == 0 && pnpRegister >= 0x30) {
                    configuration[pnpRegister] = value;
                }
                break;
        }
    }

    int readPort(int port) {
        int value = readPortValue(port);
        tracePort("IN ", port, value);
        return value;
    }

    private int readPortValue(int port) {
        if (configurationMode && port == readAddress) {
            return readConfiguration();
        }
        if (isLegacyPort(port)) {
            int offset = port - legacyBase();
            if (offset == 6) {
                return (dmaComplete ? 0x80 : 0)
                        | (voiceInterrupts != 0 ? 0x20 : 0)
                        | (rampInterrupts != 0 ? 0x40 : 0);
            }
            return offset == 15 ? legacyRegister : 0;
        }
        switch (port - synthBase() + 0x320) {
            case VOICE_SELECT:
                return selectedVoice;
            case REGISTER_SELECT:
                return selectedRegister;
            case DATA_LOW:
                return (selectedRegister & 0x7f) == 0x0f ? 0 : readRegister() & 0xff;
            case DATA_HIGH:
                if ((selectedRegister & 0x7f) == DMA_CONTROL) {
                    int value = (readRegister() >>> 8) & ~0x40;
                    if (dmaComplete) {
                        dmaComplete = false;
                        value |= 0x40;
                    }
                    return value;
                }
                return readRegister() >>> 8;
            case RAM_DATA:
                int address = sampleAddress();
                return address < RAM_SIZE && !romSelected() ? sampleRam[address] & 0xff : 0xff;
            default:
                return 0xff;
        }
    }

    void writePort(int port, int value) {
        value &= 0xff;
        tracePort("OUT", port, value);
        if (port == 0x279) {
            writeAddress(value);
            return;
        }
        if (port == 0xa79) {
            writeConfiguration(value);
            return;
        }
        if (isLegacyPort(port)) {
            switch (port - legacyBase()) {
                case 0:
                    legacyLatch = (value & 0x40) != 0 ? 2 : 1;
                    break;
                case 11:
                    if ((legacyRegister & 7) == 0) {
                        if (legacyLatch == 1) {
                            configuration[0x74] = LEGACY_DMAS[value & 7];
                        } else if (legacyLatch == 2) {
                            int irq = LEGACY_IRQS[value & 7];
                            if (irq < 0 && (value & 0x40) != 0) {
                                irq = LEGACY_IRQS[(value >>> 3) & 7];
                            }
                            configuration[0x70] = irq;
                        }
                        legacyLatch = 0;
                    }
                    break;
                case 15:
                    legacyRegister = value;
                    break;
                default:
                    break;
            }
            return;
        }
        switch (port - synthBase() + 0x320) {
            case VOICE_SELECT:
                selectedVoice = value & 31;
                break;
            case REGISTER_SELECT:
                selectedRegister = value;
                break;
            case DATA_LOW:
                writeRegister((selectedRegisters()[selectedRegister & 0x7f] & 0xff00) | value);
                break;
            case DATA_HIGH:
                int register = selectedRegister & 0x7f;
                if (register == VERSION) {
                    value = REVISION | (value & 0x0f);
                } else if (register == SYNTH_RESET) {
                    value &= 0x07;
                    if ((value & 1) == 0) {
                        resetSynth();
                        registers[VERSION] = REVISION << 8;
                    }
                }
                writeRegister((selectedRegisters()[register] & 0xff) | (value << 8));
                if (register == DMA_CONTROL) {
                    dmaPending = (value & 1) != 0;
                    if (dmaPending) {
                        dmaOffset = 0;
                        dmaComplete = false;
                        if (dma != null && configuration[0x74] >= 0) {
                            dma.clearTerminalCount(configuration[0x74]);
                        }
                    }
                }
                break;
            case RAM_DATA:
                int address = sampleAddress();
                if (address < RAM_SIZE && !romSelected()) {
                    sampleRam[address] = (byte) value;
                    if (TRACE && !reportedSample) {
                        System.out.printf("[GUS] First programmed DRAM write at %06x%n", address);
                        reportedSample = true;
                    }
                }
                break;
            default:
                break;
        }
    }

    private void tracePort(String direction, int port, int value) {
        if (TRACE
                && port != 0x279
                && port != 0xa79
                && port != readAddress
                && tracedPorts < PORT_TRACE_LIMIT
                && (port != lastTracePort
                        || value != lastTraceValue
                        || !direction.equals(lastTraceDirection))) {
            lastTracePort = port;
            lastTraceValue = value;
            lastTraceDirection = direction;
            tracedPorts++;
            System.out.printf(
                    "[GUS] %s %04X = %02X (register %02X)%n",
                    direction, port, value, selectedRegister);
        }
    }

    void reset() {
        tracedPorts = 0;
        lastTracePort = -1;
        Arrays.fill(configuration, 0);
        // A DOS program can probe the legacy ports before running a PnP manager.
        configuration[0x30] = 1;
        configuration[0x60] = DEFAULT_BASE >>> 8;
        configuration[0x61] = DEFAULT_BASE & 0xff;
        configuration[0x62] = (DEFAULT_BASE + 0x100) >>> 8;
        configuration[0x63] = DEFAULT_BASE & 0xff;
        configuration[0x70] = 11;
        configuration[0x74] = 3;
        configurationMode = false;
        selected = false;
        isolated = false;
        keyBytes = 0;
        key = 0x6a;
        cardNumber = 0;
        readAddress = 0;
        logicalDevice = 0;
        legacyLatch = 0;
        legacyRegister = 0;
        resetSynth();
        registers[VERSION] = REVISION << 8;
        selectedRegister = 0;
        selectedVoice = 0;
    }

    private void resetSynth() {
        Arrays.fill(registers, 0);
        Arrays.fill(positions, 0);
        voiceInterrupts = 0;
        rampInterrupts = 0;
        Arrays.fill(rampVolumes, 0);
        for (int[] voice : voices) {
            Arrays.fill(voice, 0);
            voice[0] = 0x300;
        }
        audioCycles = 0;
        dmaPending = false;
        dmaComplete = false;
    }

    private int sampleAddress() {
        return registers[ADDRESS_LOW] | ((registers[ADDRESS_HIGH] & 0xff00) << 8);
    }

    private boolean romSelected() {
        return (registers[MEMORY_CONTROL] & 0x0200) != 0;
    }
}
