/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Commodore Plus/4 hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.plus4;

import java.awt.*;
import java.awt.event.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Commodore Plus/4 and C16/C116 Emulator
 *
 * <p>Plus/4: 64KB RAM, Function ROMs (3-Plus-1) loaded C16/C116: 16KB RAM, no Function ROMs
 *
 * <p>CPU clock: 886,724 Hz (PAL) in single clock mode CPU clock: 1,773,448 Hz (PAL) in double clock
 * mode TED internally runs at double rate (2 half-cycles per CPU cycle).
 */
public class Plus4 extends Computer {

    @Override
    public int getBorderColor() {
        return ted.getBorderColor();
    }

    protected static final int FRAME_EVENT = 0;
    // PAL Base Clocks
    protected static final int CPU_CLOCK = 886724;

    // Durchschnittliche CPU-Zyklen pro Sekunde (24.320 Zyklen pro Frame * 50 FPS)
    // Dieser Wert wird für den Audio-Sync benötigt, da der Plus/4 einen variablen Takt hat.
    protected static final int CYCLES_PER_SECOND_AVG = 1170475;

    protected static final int AUDIO_TEST = 0x40000000;

    protected MC6502 cpu;
    protected Plus4Memory memory;
    protected TED ted;
    protected Plus4Keyboard keyboard = new Plus4Keyboard();
    protected Plus4Joystick joystick = new Plus4Joystick();
    protected SoundPlayer player;

    protected int audioAdd;
    protected int audioCount = 0;
    protected int audioSampleRate = 44100;

    protected boolean isPlus4;

    public Plus4(String name) {
        super(name);
        isPlus4 = name.toUpperCase().contains("PLUS4");
        cpu = new MC6502(CPU_CLOCK);
        int ramSize = isPlus4 ? 65536 : 16384;
        memory = new Plus4Memory(ramSize);

        ted = (TED) addDevice(new TED(this, FRAME_EVENT));
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        player = SoundUtil.getSoundPlayer(44, false);
        if (player != null) {
            player.setFormat(SoundUtil.UPCM8);
            audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND_AVG);
            audioSampleRate = getSoundPlayerRate();
        }
        setBasePath("plus4");
    }

    public boolean isPlus4() {
        return isPlus4;
    }

    protected int getSoundPlayerRate() {
        return 44100;
    }

    @Override
    public void initialise() {
        byte[] basicRom = getRom(romPath + "BASIC.ROM");
        byte[] kernalRom = getRom(romPath + "KERNAL" + (isPlus4 ? "P4" : "") + ".ROM");

        memory.setBasicRom(basicRom);
        memory.setKernalRom(kernalRom);

        if (isPlus4) {
            byte[] functionRom = null;
            try {
                functionRom = getRom(romPath + "3PLUS1.ROM");
            } catch (Exception e) {
            }
            if (functionRom != null) {
                memory.setFunctionRom(functionRom);
            }
        }

        memory.setKeyboard(keyboard);
        memory.setJoystick(joystick);
        ted.setMemory(memory);

        if (player != null) {
            setTimer(player);
        }
        super.initialise();
        if (player != null) {
            player.play();
        }
        display.showMessage(4, 10, "F9/F10: Enable/Disable Joy 1/2 - F8: Swap ports");
    }

    @Override
    public void reset() {
        super.reset();
        memory.reset();
        ted.reset();
        cpu.reset();
        keyboard.reset();
        joystick.reset();
        memory.setTED(ted);
        ted.setMemory(memory);
        if (player != null) {
            player.resync();
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        if (player != null) {
            player.dispose();
        }
    }

    /**
     * Called at 886,724 Hz (base CPU rate). TED always gets 2 half-cycles per call. In double clock
     * mode, the CPU effectively runs at double speed, so we give TED an additional 2 half-cycles (=
     * extra CPU cycle).
     */
    @Override
    public void cycle() {
        // Normal: 2 TED half-cycles per CPU cycle
        ted.cycle(); // half-cycle 1 (timer/audio update)
        ted.cycle(); // half-cycle 2 (video counter only)

        if (player != null) {
            audioCount += audioAdd;
            if ((audioCount & AUDIO_TEST) != 0) {
                audioCount -= AUDIO_TEST;
                player.writeMono(ted.getAudioSample());
            }
        }
    }

    @Override
    public int event(int id) {
        if (frameSkip == 0) {
            display.setStretchToScale(false);
            display.setBorderColor(ted.getBorderColor());
            display.updateImage(true);
        }
        syncProcessor();
        return id;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        ted.setDisplay(value);
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        ted.setRendering(value == 0);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return ted.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    protected Disassembler disassembler = new Diss6502();

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void setPalette(int index) {}

    // ==================== Joystick Management ====================
    public void setJoystickEnabled(int port, boolean enabled) {
        joystick.setEnabled(port, enabled);
    }

    public void swapJoystickPorts() {
        joystick.swap();
    }

    // ==================== Keyboard/Joystick Input ====================
    @Override
    public void keyPressed(KeyEvent e) {
        int keyCode = e.getKeyCode();

        // Function keys for system control - consume and ignore on press
        if (keyCode == KeyEvent.VK_F8
                || keyCode == KeyEvent.VK_F9
                || keyCode == KeyEvent.VK_F10
                || keyCode == KeyEvent.VK_F11) {
            e.consume();
            return;
        }

        // Try joystick first
        if (joystick.keyPressed(keyCode)) {
            e.consume();
            return;
        }

        keyboard.keyPressed(keyCode);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int keyCode = e.getKeyCode();

        // F8: Swap joystick ports
        if (keyCode == KeyEvent.VK_F8) {
            swapJoystickPorts();
            display.showMessage(10, 10, "JOYSTICK PORT SWAPPED");
            e.consume();
            return;
        }

        // F9: Toggle Joy 1
        if (keyCode == KeyEvent.VK_F9) {
            setJoystickEnabled(1, !joystick.isEnabled(1));
            display.showMessage(10, 10, "JOY 1 " + (joystick.isEnabled(1) ? "ON" : "OFF"));
            e.consume();
            return;
        }

        // F10: Toggle Joy 2
        if (keyCode == KeyEvent.VK_F10) {
            setJoystickEnabled(0, !joystick.isEnabled(0));
            display.showMessage(10, 10, "JOY 2 " + (joystick.isEnabled(0) ? "ON" : "OFF"));
            e.consume();
            return;
        }

        // F11: reserved for palette or other function
        if (keyCode == KeyEvent.VK_F11) {
            e.consume();
            return;
        }

        // Try joystick first
        if (joystick.keyReleased(keyCode)) {
            e.consume();
            return;
        }

        keyboard.keyReleased(keyCode);
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
        joystick.reset();
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data != null && data.length > 2) {
            if (name.toLowerCase().endsWith(".prg")) {
                loadPRG(data);
            }
        }
        if (player != null) {
            player.resync();
        }
    }

    protected void loadPRG(byte[] data) {
        int loadAddr = (data[0] & 0xFF) | ((data[1] & 0xFF) << 8);
        byte[] ram = memory.getRAM();
        int ramSize = memory.getRAMSize();
        for (int i = 2; i < data.length; i++) {
            int targetAddr = (loadAddr + i - 2) & 0xFFFF;
            if (targetAddr < ramSize || ramSize >= 65536) {
                ram[targetAddr & (ramSize - 1)] = data[i];
            }
        }
        int endAddr = loadAddr + data.length - 2;
        if (loadAddr == 0x1001) {
            ram[0x2D] = (byte) (endAddr & 0xFF);
            ram[0x2E] = (byte) ((endAddr >> 8) & 0xFF);
            ram[0x2F] = (byte) (endAddr & 0xFF);
            ram[0x30] = (byte) ((endAddr >> 8) & 0xFF);
            ram[0x31] = (byte) (endAddr & 0xFF);
            ram[0x32] = (byte) ((endAddr >> 8) & 0xFF);
            ram[0xAE] = (byte) (endAddr & 0xFF);
            ram[0xAF] = (byte) ((endAddr >> 8) & 0xFF);
        }
        AutoType("RUN");
    }

    private void AutoType(String command) {
        memory.writeByte(239, command.length() + 1);
        for (int i = 0; i < command.length(); ++i) {
            int ch;
            if ((ch = command.charAt(i)) >= 97 && ch <= 122) {
                ch -= 32;
            }
            memory.writeByte(1319 + i, ch);
        }
        memory.writeByte(1319 + command.length(), 13);
    }
}
