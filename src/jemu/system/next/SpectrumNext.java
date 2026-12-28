/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Native Java Spectrum Next.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.io.*;
import java.util.Arrays;
import jemu.core.device.DeviceMapping;
import jemu.system.spectrum128k.Spectrum128k;

/** Native Java Spectrum Next. The classic machines retain their original CPU/bus. */
public class SpectrumNext extends Spectrum128k {
    final int[] regs = new int[256];
    final int[][] palette = new int[8][256];
    final byte[] patterns = new byte[16384], copper = new byte[2048];
    final int[][] sprites = new int[128][5];
    final int[][] clip = new int[4][4];
    private final int[] clipIndex = new int[4];
    private int selected, paletteIndex, paletteFirst = -1, spriteIndex, spriteByte, patternAddress;
    private int cpuDivider = 1, dividerClock, layerAccess, copperAddress, copperPC, copperMode;
    private int borderIndex, spriteStatus;
    private int resetHistory = 4, pendingReset;
    private int machineKind = 3, machineTiming = 3, timingLock;
    final NextSound nextSound = new NextSound();
    final NextMemory nextMemory;
    final NextVideo nextVideo;
    final NextDOS esxdos = new NextDOS(this);
    boolean hostAPI;
    final NextDMA dma = new NextDMA(this);
    int dmaDebt;
    final NextSD sd = new NextSD();
    final NextRTC rtc = new NextRTC(resolveMediaFile("system/next/i2c_nvram").toPath());

    public SpectrumNext(String name) {
        super(name);
        setBasePath("next");
        player.dispose();
        player = new jemu.core.device.sound.JavaSound16();
        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND / 4);
        nextMemory = new NextMemory();
        memory = nextMemory;
        z80 = new Z80N(this);
        nextVideo = new NextVideo(this);
        video = nextVideo;
        video.setMemory(memory);
        z80.setMemoryDevice(video);
        z80.setCycleDevice(this);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
        instantTapeLoad = false;
        resetNext();
    }

    private void resetNext() {
        nextSound.reset();
        soundByte = 0;
        resetHistory = 4;
        pendingReset = 0;
        machineKind = machineTiming = 3;
        timingLock = 0;
        Arrays.fill(regs, 0);
        regs[0] = 10;
        regs[1] = 0x32;
        regs[2] = 0;
        regs[5] = 1;
        regs[6] = 0xa0;
        regs[8] = 16;
        regs[0x42] = 7;
        regs[0x6e] = 0x2c;
        regs[0x6f] = 0x0c;
        regs[0xc4] = 0x81;
        regs[0x12] = 8;
        regs[0x13] = 11;
        regs[0x82] = regs[0x83] = regs[0x84] = regs[0x85] = 255;
        regs[0xb8] = 0x83;
        regs[0xb9] = 1;
        regs[0xba] = 0;
        regs[0xbb] = 0xcd;
        regs[0x14] = 0xe3;
        regs[0x4a] = 0xe3;
        regs[0x4b] = 0xe3;
        regs[0x4c] = 15;
        for (int p = 0; p < 8; p++)
            for (int i = 0; i < 256; i++) palette[p][i] = rgb9((i << 1) | ((i & 3) != 0 ? 1 : 0));
        int[] classic = {0, 0xcd, 0xcd0000, 0xcd00cd, 0xcd00, 0xcdcd, 0xcdcd00, 0xcdcdcd};
        for (int p = 0; p < 2; p++)
            for (int i = 0; i < 32; i++)
                palette[p][i] =
                        (i & 15) < 8
                                ? classic[i & 7]
                                : ((classic[i & 7] & 0x010101) * 0x32 + classic[i & 7]);
        for (int[] s : sprites) Arrays.fill(s, 0);
        for (int c = 0; c < 4; c++) {
            clip[c][0] = clip[c][2] = 0;
            clip[c][1] = 255;
            clip[c][3] = 191;
            clipIndex[c] = 0;
        }
        selected =
                paletteIndex =
                        spriteIndex = spriteByte = patternAddress = layerAccess = dividerClock = 0;
        cpuDivider = 1;
        paletteFirst = -1;
        copperAddress = copperPC = copperMode = 0;
        hostAPI = false;
        esxdos.close();
        dma.reset();
        dmaDebt = 0;
        sd.reset();
        z80.setCyclesPerSecond(CYCLES_PER_SECOND);
        nextMemory.resetMMU();
        for (int i = 0; i < 8; i++) regs[0x50 + i] = nextMemory.page(i);
    }

    @Override
    public void initialise() {
        byte[] rom = getRom(romPath + "enNextZX.rom", 65536);
        if (rom == null || rom.length != 65536)
            throw new IllegalStateException("Next requires system/next/rom/enNextZX.rom (64K)");
        byte[][] parts = new byte[4][16384];
        for (int i = 0; i < 4; i++) System.arraycopy(rom, i * 16384, parts[i], 0, 16384);
        memory.setPlus3ROMs(parts[0], parts[1], parts[2], parts[3]);
        byte[] boot = getRom(romPath + "tbblue_loader.rom", 8192);
        nextMemory.setBootROM(boot);
        nextMemory.divROM(getRom(romPath + "enNxtmmc.rom", 8192));
        File card =
                resolveMediaFile(
                        jemu.ui.Settings.get("EXTRAS_SPECTRUMNEXT_SD", "system/next/next-sd.img"));
        if (card.isFile())
            try {
                sd.mount(card);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot mount Next SD: " + card, e);
            }
        setTimer(player);
        reset();
        player.play();
    }

    @Override
    public synchronized void reset() {
        // Computer.reset() resumes the CPU before the subclass resets its bus.
        // Keep execution stopped until CPU, legacy paging and Next devices agree.
        boolean resume = isRunning() || action == RUN;
        stop();
        try {
            super.reset();
            if (nextMemory != null) {
                resetNext();
                nextVideo.reset();
            }
            keyboard.reset();
            cycles = 0;
            soundUpdate = 0;
        } finally {
            if (resume) start();
        }
    }

    int cpuSpeedMultiplier() {
        return cpuDivider;
    }

    @Override
    public void cycle() {
        if (++dividerClock < cpuDivider) return;
        dividerClock = 0;
        dma.clock();
        nextSound.clock(regs, soundByte & 127);
        if ((cycles++ & 3) == 0) {
            video.cycle();
            soundUpdate += audioAdd;
            if ((soundUpdate & AUDIO_TEST) != 0) {
                soundUpdate -= AUDIO_TEST;
                writeMixedAudio();
            }
        }
    }

    @Override
    protected void writeMixedAudio() {
        int sample = nextSound.sample();
        player.writeStereo16(sample >> 16, (short) sample);
    }

    void nextVSync() {
        if (Boolean.getBoolean("next.irq"))
            System.out.printf("IRQ PC=%04x IFF=%s I=%d%n", z80.getPC(), z80.getIFF1(), z80.I);
        if (display != null) super.vSync();
        z80.setInterrupt(1);
    }

    void clearFrameInterrupt() {
        z80.clearInterrupt(1);
    }

    void z80Interrupt() {
        z80.setInterrupt(1);
    }

    @Override
    public int readPort(int port) {
        port &= 65535;
        int audio = nextSound.readPort(port, regs);
        if (audio >= 0) return audio;
        if (port == 0x103b) return 0xfe | rtc.readSCL();
        if (port == 0x113b) return 0xfe | rtc.readSDA();
        if ((port & 255) == 0xeb) return sd.read();
        if ((port & 255) == 0xe3) return nextMemory.divControl();
        if ((port & 255) == 0x1f || (port & 255) == 0x37) return 0;
        if ((port & 255) == 0x6b || (port & 255) == 0x0b) return dma.read();
        if (port == 0x243b) return selected;
        if (port == 0x253b) return readNextReg(selected);
        if (port == 0x303b) {
            int v = spriteStatus;
            spriteStatus = 0;
            return v;
        }
        if (port == 0x123b) return layerAccess;
        return super.readPort(port);
    }

    @Override
    public void writePort(int port, int value) {
        port &= 65535;
        value &= 255;
        if (nextSound.writePort(port, value, regs)) return;
        if (port == 0x103b) {
            rtc.scl(value);
            return;
        }
        if (port == 0x113b) {
            rtc.sda(value);
            return;
        }
        if ((port & 255) == 0xe7) {
            sd.select(value);
            return;
        }
        if ((port & 255) == 0xeb) {
            sd.write(value);
            return;
        }
        if ((port & 255) == 0xe3) {
            nextMemory.divControl(value);
            return;
        }
        if ((port & 255) == 0x6b || (port & 255) == 0x0b) {
            dma.write(port, value);
            return;
        }
        if (port == 0x243b) {
            selected = value;
            return;
        }
        if (port == 0x253b) {
            writeNextReg(selected, value);
            return;
        }
        if (port == 0x303b) {
            selectSpritePort(value);
            return;
        }
        if ((port & 255) == 0x5b) {
            patterns[patternAddress] = (byte) value;
            patternAddress = (patternAddress + 1) & 16383;
            return;
        }
        if ((port & 255) == 0x57) {
            spriteAttribute(value);
            return;
        }
        if (port == 0x123b) {
            if (Boolean.getBoolean("next.regtrace")) System.out.println("L2=" + value);
            layerAccess = value;
            regs[0x69] = (regs[0x69] & 63) | ((value & 2) << 6) | ((value & 8) << 3);
            nextMemory.setLayerAccess(value, regs[(value & 8) != 0 ? 0x13 : 0x12]);
            return;
        }
        if ((port & 0xf002) == 0xd000) {
            nextMemory.highPaging(value);
            return;
        }
        // Next's +3 paging port exists independently of the classic 128K
        // superclass model (which otherwise discards 1FFD writes).
        if ((port & 0xf002) == 0x1000) {
            plus3PagingRegister = value;
            nextMemory.setPlus3Paging(value);
            for (int i = 0; i < 8; i++) regs[0x50 + i] = nextMemory.page(i);
            return;
        }
        if ((port & 1) == 0) borderIndex = value & 7;
        super.writePort(port, value);
        for (int i = 0; i < 8; i++) regs[0x50 + i] = nextMemory.page(i);
    }

    public int readNextReg(int r) {
        r &= 255;
        if (r >= 0x18 && r <= 0x1b) {
            int c = r - 0x18;
            return clip[c][clipIndex[c]];
        }
        if (r == 0x1c)
            return clipIndex[0] | (clipIndex[1] << 2) | (clipIndex[2] << 4) | (clipIndex[3] << 6);
        if (r >= 0x2c && r <= 0x2e) return 0; // No external Pi I2S input.
        if (r == 0x1e) return nextVideo.rasterLine() >>> 8;
        if (r == 0x1f) return nextVideo.rasterLine() & 255;
        if (r == 3)
            return (paletteFirst >= 0 ? 128 : 0)
                    | (machineTiming << 4)
                    | (timingLock << 3)
                    | machineKind;
        if (r == 0x8e) return nextMemory.romMapping();
        if (r == 0x40) return paletteIndex;
        if (r == 0x41 || r == 0x44) {
            int c = palette[paletteTarget()][paletteIndex];
            int n =
                    ((((c >>> 16) & 255) * 7 + 127) / 255 << 6)
                            | ((((c >>> 8) & 255) * 7 + 127) / 255 << 3)
                            | (((c & 255) * 7 + 127) / 255);
            return r == 0x41 ? n >>> 1 : n & 1;
        }
        if (r == 8) return (regs[8] & 127) | (pagingLocked ? 0 : 128);
        if (r >= 0x50 && r <= 0x57) return nextMemory.page(r - 0x50);
        return regs[r];
    }

    public void writeNextReg(int r, int value) {
        r &= 255;
        value &= 255;
        if (r == 0 || r == 1 || r == 0x0e) return;
        if (r == 2) {
            regs[2] = (value & 128) | (resetHistory & 3);
            if ((value & 3) != 0) pendingReset = (value & 2) != 0 ? 2 : 1;
            return;
        }
        if (Boolean.getBoolean("next.regtrace")
                && (r == 0x12 || r == 0x13 || r == 0x69 || r == 0x70))
            System.out.printf("NR%02x=%02x PC=%04x%n", r, value, z80.getPC());
        regs[r] = value;
        nextSound.nextReg(r, value, regs);
        if (r >= 0x50 && r <= 0x57) {
            nextMemory.map(r - 0x50, value);
            return;
        }
        if (r >= 0x18 && r <= 0x1b) {
            int c = r - 0x18;
            clip[c][clipIndex[c]] = value;
            clipIndex[c] = (clipIndex[c] + 1) & 3;
            return;
        }
        if (r >= 0x35 && r <= 0x39) {
            sprites[regs[0x34] & 127][r - 0x35] = value;
            return;
        }
        if (r >= 0x75 && r <= 0x79) {
            sprites[regs[0x34] & 127][r - 0x75] = value;
            regs[r - 0x40] = value;
            advanceSpriteRegister();
            return;
        }
        switch (r) {
            case 3:
                if ((value & 128) != 0 && timingLock == 0 && (value & 8) == 0) {
                    int t = (value >>> 4) & 7;
                    machineTiming = t < 2 ? 1 : t <= 4 ? t : 3;
                }
                timingLock ^= (value >>> 3) & 1;
                if (nextMemory.configActive() && (value & 7) >= 1 && (value & 7) <= 4)
                    machineKind = value & 7;
                nextMemory.machineType(value);
                break;
            case 4:
                nextMemory.configPage(value);
                break;
            case 8:
                if ((value & 128) != 0) {
                    pagingLocked = false;
                    pagingRegister &= ~32;
                }
                break;
            case 9:
                if ((value & 8) != 0) nextMemory.clearMapRAM();
                break;
            case 0x0a:
                if ((value & 16) == 0) nextMemory.clearAutomap();
                break;
            case 7:
                cpuDivider = 1 << (value & 3);
                z80.setCyclesPerSecond((long) CYCLES_PER_SECOND * cpuDivider);
                break;
            case 0x12:
            case 0x13:
                nextMemory.setLayerAccess(layerAccess, regs[(layerAccess & 8) != 0 ? 0x13 : 0x12]);
                break;
            case 0x1c:
                for (int i = 0; i < 4; i++) if ((value & (1 << i)) != 0) clipIndex[i] = 0;
                break;
            case 0x34:
                selectSpriteRegister(value);
                break;
            case 0x40:
                paletteIndex = value;
                paletteFirst = -1;
                break;
            case 0x41:
                paletteFirst = -1;
                setPaletteEntry((value << 1) | ((value & 3) != 0 ? 1 : 0));
                break;
            case 0x43:
                paletteFirst = -1;
                break;
            case 0x44:
                if (paletteFirst < 0) paletteFirst = value;
                else {
                    setPaletteEntry((paletteFirst << 1) | (value & 1));
                    paletteFirst = -1;
                }
                break;
            case 0x60:
                copper[copperAddress] = (byte) value;
                copperAddress = (copperAddress + 1) & 2047;
                break;
            case 0x61:
                copperAddress = (copperAddress & 0x700) | value;
                break;
            case 0x62:
                copperAddress = (copperAddress & 255) | ((value & 7) << 8);
                copperMode = value >>> 6;
                if (copperMode == 1 || copperMode == 3) copperPC = 0;
                break;
            case 0x63:
                copper[copperAddress] = (byte) value;
                copperAddress = (copperAddress + 1) & 2047;
                break;
            case 0x8c:
                nextMemory.altControl(value);
                break;
            case 0x8e:
                nextMemory.selectROM(value);
                break;
        }
    }
    // Apply /RESET between instructions: an OUT must finish before PC changes.
    int consumeReset() {
        int kind = pendingReset;
        if (kind == 0) return 0;
        pendingReset = 0;
        if (kind == 2) {
            resetNext();
            nextVideo.reset();
        } else {
            resetHistory = ((resetHistory & 4) >>> 1) | ((resetHistory & 3) != 0 ? 1 : 0);
            nextMemory.softReset();
            regs[0x8c] = (regs[0x8c] & 15) | ((regs[0x8c] & 15) << 4);
            sd.reset();
            dma.reset();
            dmaDebt = 0;
            pagingLocked = false;
            pagingRegister = plus3PagingRegister = 0;
            video.setScreenBank(5);
            regs[0xb8] = 0x83;
            regs[0xb9] = 1;
            regs[0xba] = 0;
            regs[0xbb] = 0xcd;
            for (int i = 0; i < 8; i++) regs[0x50 + i] = nextMemory.page(i);
        }
        regs[2] = (regs[2] & 128) | (resetHistory & 3);
        return kind;
    }

    private int paletteTarget() {
        int target = (regs[0x43] >>> 4) & 7;
        return (target & 3) * 2 + (target >>> 2);
    }

    private void setPaletteEntry(int color) {
        palette[paletteTarget()][paletteIndex] = rgb9(color);
        if ((regs[0x43] & 128) == 0) paletteIndex = (paletteIndex + 1) & 255;
    }

    static int rgb9(int n) {
        int r = (n >>> 6) & 7, g = (n >>> 3) & 7, b = n & 7;
        return ((r * 255 / 7) << 16) | ((g * 255 / 7) << 8) | (b * 255 / 7);
    }

    int color(int layer, int index) {
        int select = (regs[0x43] >>> (layer == 0 ? 1 : layer == 1 ? 2 : layer == 2 ? 3 : 0)) & 1;
        return palette[layer * 2 + select][index & 255];
    }

    int fallbackColor() {
        int v = regs[0x4a];
        return rgb9((v << 1) | ((v & 3) != 0 ? 1 : 0));
    }

    int borderColor() {
        if ((regs[0x43] & 1) == 0) return color(0, 16 + borderIndex);
        int mask = regs[0x42];
        return mask == 0 || mask == 255 || (mask & (mask + 1)) != 0
                ? fallbackColor()
                : color(0, 128 + borderIndex);
    }

    void collision() {
        spriteStatus |= 1;
    }

    private boolean spriteLockstep() {
        return (regs[9] & 16) != 0;
    }

    private void selectSpritePort(int value) {
        spriteIndex = value & 127;
        spriteByte = 0;
        patternAddress = (value & 63) * 256 + ((value & 128) != 0 ? 128 : 0);
        if (spriteLockstep()) regs[0x34] = spriteIndex;
    }

    private void selectSpriteRegister(int value) {
        regs[0x34] = value & 127;
        // An explicit NR34 write is a full 303B write in lockstep mode,
        // including the pattern cursor used by DMA animation uploads.
        if (spriteLockstep()) selectSpritePort(value);
    }

    private void advanceSpriteRegister() {
        regs[0x34] = (regs[0x34] + 1) & 127;
        if (spriteLockstep()) {
            spriteIndex = regs[0x34];
            spriteByte = 0;
        }
    }

    private void spriteAttribute(int value) {
        sprites[spriteIndex][spriteByte++] = value;
        if (spriteByte == 4 && (value & 64) == 0 || spriteByte == 5) {
            spriteIndex = (spriteIndex + 1) & 127;
            spriteByte = 0;
            if (spriteLockstep()) regs[0x34] = spriteIndex;
        }
    }

    void copperTick(int line, int horizontal) {
        if (copperMode == 0) return;
        for (int budget = 0; budget < 32; budget++) {
            int hi = copper[copperPC] & 255, lo = copper[(copperPC + 1) & 2047] & 255;
            if ((hi & 128) != 0) {
                int y = ((hi & 1) << 8) | lo, x = (hi >>> 1) & 63;
                if (line < y || line == y && horizontal < x) return;
            } else writeNextReg(hi & 127, lo);
            copperPC = (copperPC + 2) & 2047;
            if (copperPC == 0 && copperMode == 1) {
                copperMode = 0;
                return;
            }
        }
    }

    void copperFrame() {
        if (copperMode == 3) copperPC = 0;
    }

    @Override
    protected void loadZ80File(InputStream in) throws Exception {
        super.loadZ80File(in);
        int[] ay = new int[16];
        for (int i = 0; i < 16; i++) ay[i] = psg.getRegister(i);
        nextSound.importLegacy(ay, psg.getSelectedRegister(), regs);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        File media = resolveMediaFile(name);
        if (media.isFile()) name = media.getAbsolutePath();
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".img")) {
            sd.mount(new File(name));
            jemu.ui.Settings.set("EXTRAS_SPECTRUMNEXT_SD", new File(name).getAbsolutePath());
            reset();
            return;
        }
        if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".nex")) {
            super.loadFileImpl(type, name);
            return;
        }
        byte[] data = getFile(name);
        NexFile file = NexFile.parse(data); // validate before mutating running machine
        reset();
        nextMemory.endBoot();
        esxdos.mount(new File(name).getAbsoluteFile().getParentFile().toPath());
        hostAPI = true;
        file.apply(this);
        player.resync();
    }

    void launch(int pc, int sp, int bank) {
        nextMemory.setPaging(bank & 7);
        nextMemory.map(6, (bank & 127) * 2);
        nextMemory.map(7, (bank & 127) * 2 + 1);
        z80.setSP(sp);
        z80.setPC(pc);
        z80.setIM(1);
        z80.setIFF1(false);
        z80.setIFF2(false);
    }
    /**
     * Match JEMU's external-media search when Windows starts a JAR with a different working
     * directory. Mount companions beside the actual NEX.
     */
    private File resolveMediaFile(String name) {
        File file = new File(name);
        if (file.isAbsolute() || file.isFile()) return file;
        try {
            File code =
                    new File(
                            SpectrumNext.class
                                    .getProtectionDomain()
                                    .getCodeSource()
                                    .getLocation()
                                    .toURI());
            File adjacent = new File(code.isDirectory() ? code : code.getParentFile(), name);
            if (adjacent.isFile() || code.isFile()) return adjacent;
        } catch (Exception ignored) {
        }
        return file;
    }

    @Override
    public void dispose() {
        esxdos.close();
        sd.close();
        rtc.save();
        super.dispose();
    }
}
