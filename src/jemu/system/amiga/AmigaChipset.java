/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Amiga Chipset hardware component for Amiga.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Arrays;
import jemu.core.device.Device;
import jemu.core.device.sound.SoundPlayer;

public final class AmigaChipset extends Device
        implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private final int[] regs = new int[512];
    private final AmigaMachine amiga;
    private final Agnus agnus;
    private final Denise denise;
    private final Paula paula;
    private final int[] framePixels = new int[Denise.OUT_WIDTH * Denise.OUT_HEIGHT];
    private AmigaFloppyDrive[] floppies;
    private AmigaMouse mouse;
    private int frameCount;
    private AmigaJoystick joystick;

    AmigaChipset(AmigaMachine amiga, AmigaFloppyDrive[] floppies) {
        super("Amiga 500 OCS/ECS Chipset");
        this.amiga = amiga;
        this.floppies = floppies;
        agnus = new Agnus(amiga, regs);
        denise = new Denise(amiga, regs);
        paula = new Paula(amiga, agnus, floppies);
    }

    void setFloppyDrives(AmigaFloppyDrive[] value) {
        floppies = value;
        paula.setFloppyDrives(value);
    }

    Agnus getAgnus() {
        return agnus;
    }

    SoundPlayer getSoundPlayer() {
        return paula.getSoundPlayer();
    }

    void setJoystick(AmigaJoystick j) {
        this.joystick = j;
        agnus.setJoystick(j);
        paula.setJoystick(j);
    }

    void setMouse(AmigaMouse m) {
        mouse = m;
        agnus.setMouse(m);
    }

    void startAudio() {
        paula.startAudio();
    }

    void dispose() {
        paula.dispose();
    }

    void afterStateRestore() {
        agnus.afterStateRestore();
        paula.afterStateRestore();
    }

    @Override
    public void reset() {
        Arrays.fill(regs, 0);
        agnus.reset();
        denise.reset();
        paula.reset();
        frameCount = 0;
    }

    @Override
    public int readByte(int address) {
        int word = readWord(address & ~1);
        return (address & 1) == 0 ? (word >>> 8) & 0xFF : word & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        // OCS/ECS custom registers are word-wide.  During a byte write the
        // 68000 byte value is mirrored onto both halves of the custom-chip
        // data bus (WinUAE custom_bput), independent of A0.  Merging with a
        // previously stored register value creates a state that real custom
        // chips can never observe.
        int byteValue = value & 0xFF;
        writeWord(address & ~1, byteValue | (byteValue << 8));
        return value & 0xFF;
    }

    int readWord(int address) {
        boardRegisters.transfer(1);
        int reg = address & 0x1FE;

        if (reg == 0x000
                || reg == 0x002
                || reg == 0x004
                || reg == 0x006
                || reg == 0x01C
                || reg == 0x01E
                || (reg >= 0x0E0 && reg <= 0x0F6)) {
            return agnus.readRegister(reg);
        }

        switch (reg) {
            case 0x07C:
                // AGA Lisa identification (also readable at odd byte $07D).
                // Zero makes BINT reject the chipset and combine AGA assets
                // with its OCS five-plane setup and 32-colour palette copy.
                return amiga.getAmigaModel().hasAga() ? 0x00F8 : 0xFFFF;
            case 0x008:
                /*
                 * DSKDATR is not CPU-readable on OCS.  A read therefore
                 * follows the ordinary write-only custom-register/open-bus
                 * path.  In a CPU cycle without competing chip DMA both
                 * WinUAE and SAE return $ffff.  Returning our zero-initialised
                 * register mirror here broke a PAL detector which deliberately
                 * performs a long read starting at VHPOSR ($dff006): its low
                 * word is this open-bus value.
                 *
                 * Full cycle-exact bus-latch emulation may substitute a DMA
                 * word on a contended cycle; $ffff is the correct stable OCS
                 * fallback and is considerably closer than stored register
                 * contents (DSKDATR is read-only from Agnus' point of view).
                 */
                return 0xFFFF;
            case 0x00A:
                return mouse != null ? mouse.readJoy0Dat() : 0;
            case 0x00C:
                return joystick != null ? joystick.readJoy1dat() : 0;
            case 0x00E:
                return denise.readRegister(reg);
            case 0x010:
                return paula.readRegister(reg);
            case 0x012:
                return 0;
            case 0x014:
                return 0;
            case 0x016:
                return mouse != null ? mouse.readPotInp() : 0xFFFF;
            case 0x018:
                return paula.readRegister(reg);
            case 0x01A:
                return paula.readRegister(reg);
            default:
                break;
        }

        if (reg >= 0x0A0 && reg <= 0x0DE) {
            return paula.readRegister(reg);
        }

        if (reg >= 0x100) {
            return denise.readRegister(reg);
        }

        return readRegisterRaw(reg);
    }

    void writeWord(int address, int value) {
        boardRegisters.transfer(-1);
        int reg = address & 0x1FE;
        value &= 0xFFFF;

        regs[reg] = value;

        if (reg == 0x036) {
            if (mouse != null) {
                mouse.writeJoytest(value);
            }
            if (joystick != null) {
                joystick.writeJoytest(value);
            }
            return;
        }

        if (paula.writeRegister(reg, value)) {
            return;
        }

        boolean agnusHandled = agnus.writeRegister(reg, value);

        if (isDeniseRegister(reg)) {
            denise.writeRegister(reg, value);
        }

        if (agnusHandled) {
            return;
        }
    }

    boolean paulatick = false;

    void tick() {
        agnus.tick();
        denise.tickSpriteDma(agnus);
        paula.tick();
    }

    void startFrame() {
        agnus.startFrame();
        denise.startFrameCapture(framePixels, Denise.OUT_WIDTH, Denise.OUT_HEIGHT);
        startScanline(0);
        frameCount++;
    }

    void startScanline(int line) {
        agnus.startScanline(line);
        denise.startScanline(line, agnus);
        paula.startScanline();
    }

    void finishScanline(int line) {
        agnus.finishBitplaneModulo();
        denise.renderScanline(line, agnus);
        // Pointer DMA belongs to Agnus and also occurs on a scanline whose
        // playfield is enabled too late for Denise's initial mode snapshot.
        agnus.finishBitplaneDmaLine();
    }

    void renderFrame(int[] pixels, int width, int height) {
        denise.renderFrame(pixels, width, height, agnus);
    }

    int getInterruptLevel() {
        return agnus.getInterruptLevel();
    }

    boolean isBlitterNastyActive() {
        return agnus.isBlitterNastyActive();
    }

    void requestInterrupt(int mask) {
        agnus.requestInterrupt(mask);
    }

    long getDiskDmaStarts() {
        return paula.getDiskDmaStarts();
    }

    long getDiskWordsTransferred() {
        return paula.getDiskWordsTransferred();
    }

    String getDiskDebugState() {
        return paula.getDiskDebugState();
    }

    String getSerialOutput() {
        return paula.getSerialOutput();
    }

    String getDebugState() {
        return "Agnus "
                + agnus.debugState()
                + "\nDenise "
                + denise.debugState()
                + "\n"
                + paula.getAudioDebugState();
    }

    Denise getDenise() {
        return denise;
    }

    Paula getPaula() {
        return paula;
    }

    private int readRegisterRaw(int reg) {
        return regs[reg] & 0xFFFF;
    }

    public void setFlickerFixer(boolean fix) {
        denise.setFlickerFixer(fix);
    }

    private boolean isDeniseRegister(int reg) {
        return reg == 0x08E
                || reg == 0x090
                || reg == 0x092
                || reg == 0x094
                || reg == 0x098
                || reg == 0x1E4
                || reg == 0x100
                || reg == 0x102
                || reg == 0x104
                || reg == 0x106
                || reg == 0x10C
                || reg == 0x1FC
                || (reg >= 0x110 && reg <= 0x11A)
                || (reg >= 0x120 && reg <= 0x17E)
                || (reg >= 0x180 && reg < 0x1C0);
    }
}
