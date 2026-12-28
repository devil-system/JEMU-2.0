/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation of the original NTSC Mattel Intellivision (Master Component).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import jemu.core.cpu.CP1610;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissCP1610;

/** Emulation of the original NTSC Mattel Intellivision (Master Component). */
public class Intellivision extends Computer {
    public static final int MASTER_CLOCK = 3_579_545;
    public static final int CPU_CLOCK = MASTER_CLOCK / 4;
    public static final int FRAME_CYCLES = 14_934; // 59.92 Hz
    private static final int AUDIO_TEST = 0x40000000;

    protected final CP1610 cpu = new CP1610(CPU_CLOCK);
    protected final IntellivisionSTIC stic = new IntellivisionSTIC();
    protected final IntellivisionPSG psg = new IntellivisionPSG();
    protected final IntellivisionMemory memory = new IntellivisionMemory(stic, psg);
    protected final IntellivisionKeyboard keyboard =
            new IntellivisionKeyboard(psg, memory.getEcsPsg());
    protected final SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected final Disassembler disassembler = new DissCP1610();

    private int frameCycles;
    private int audioAdd;
    private int audioCount;

    public Intellivision(String name) {
        super(name);
        addDevice(stic);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        stic.setBacktab(memory.getSystemRam());
        audioAdd = player.getClockAdder(AUDIO_TEST, CPU_CLOCK);
        player.setFormat(SoundUtil.UPCM8);
        setBasePath("intellivision");
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        int color = stic.getBorderColor();
        try {
            if (display != null) display.setBorderColor(color);
        } catch (Throwable ignored) {
        }
        return color;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        stic.setDisplay(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return stic.getDisplaySize();
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public void initialise() {
        byte[] exec = getRom(romPath + "exec.bin");
        byte[] grom = getRom(romPath + "grom.bin");
        if (exec == null || exec.length != 8192)
            throw new IllegalStateException("Intellivision EXEC ROM must be 8192 bytes");
        if (grom == null || grom.length != 2048)
            throw new IllegalStateException("Intellivision GROM must be 2048 bytes");
        memory.setExec(exec);
        stic.setGrom(grom);
        try {
            byte[] ecsrom = getRom(romPath + "ecs.bin");
            memory.setEcsRom(ecsrom);
        } catch (Exception ignored) {
        }
        try {
            byte[] voicerom = getRom(romPath + "sp0256-012.bin");
            memory.getVoice().setRom(voicerom);
        } catch (Exception ignored) {
        }
        setTimer(player);
        super.initialise();
        showMessage("Mattel Intellivision\nCP1610 @ 894.9 kHz\nInsert cartridge");
    }

    @Override
    public void reset() {
        super.reset();
        memory.reset();
        stic.reset();
        psg.reset();
        frameCycles = audioCount = 0;
        keyboard.reset();
        player.resync();
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }

    /** Called once for every CP1610 machine cycle. */
    @Override
    public void cycle() {
        frameCycles++;
        clockSound();
        if (frameCycles >= FRAME_CYCLES) {
            frameCycles -= FRAME_CYCLES;
            stic.renderFrame();
            cpu.setInterrupt(CP1610.INTRM);
            int busCycles = 12 * 110 + 42;
            if (stic.getRowDelay() == 0) busCycles += 110;
            cpu.requestBusStall(busCycles);
            syncProcessor();
        }
    }

    private void clockSound() {
        // AY-3-8914 is clocked at MASTER/2: exactly two chip clocks per
        // CP1610 machine cycle.
        psg.clock();
        psg.clock();
        if (memory.isEcsEnabled()) {
            memory.getEcsPsg().clock();
            memory.getEcsPsg().clock();
        }
        if (memory.getVoice().isEnabled()) {
            memory.getVoice().clock();
        }
        audioCount += audioAdd;
        if ((audioCount & AUDIO_TEST) == 0) return;
        audioCount -= AUDIO_TEST;
        int mix =
                memory.isEcsEnabled()
                        ? (psg.getSample() + memory.getEcsPsg().getSample()) / 6
                        : psg.getSample() / 3;
        if (memory.getVoice().isEnabled()) {
            mix += memory.getVoice().getSample();
        }
        player.writeMono(Math.max(0, Math.min(255, 128 + mix)));
    }

    @Override
    public void emulate(int mode) {
        player.play();
        super.emulate(mode);
        player.stop();
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null) return;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("entertainment computer system exec-basic") && data.length == 0x6000) {
            memory.clearCartridge();
            memory.setEcsRom(data);
            memory.setEcsEnabled(true);
            memory.getVoice().setEnabled(true);
            showMessage("ECS EXEC-BASIC loaded\nKeyboard expansion enabled");
            reset();
            return;
        }
        boolean intellicart = memory.loadIntellicart(data);
        if (!intellicart) {
            byte[] cfgBytes = null;
            try {
                //                int dot = name.lastIndexOf('.');
                //                String cfgName = (dot > 0 ? name.substring(0, dot) : name) +
                // ".cfg";
                //                cfgBytes = getFile(cfgName);
            } catch (Exception ignored) {
            }
            if (cfgBytes != null && cfgBytes.length > 0) {
                memory.loadCartridgeWithConfig(
                        data, new String(cfgBytes, java.nio.charset.StandardCharsets.UTF_8));
            } else {
                memory.loadRawCartridge(data);
            }
        }
        boolean ecs = needsEcs(lower) || memory.isEcsEnabled();
        boolean voice = needsIntellivoice(lower) || ecs || memory.getVoice().isEnabled();
        memory.setEcsEnabled(ecs);
        memory.getVoice().setEnabled(voice);
        showMessage(
                (intellicart ? "Intellicart" : "Raw cartridge")
                        + " loaded"
                        + (ecs ? "\nECS enabled" : "")
                        + (voice ? "\nIntellivoice enabled" : "")
                        + "\nReset to start");
        reset();
    }

    private static boolean needsIntellivoice(String name) {
        return name.contains("b-17 bomber")
                || name.contains("bomb squad")
                || name.contains("space spartans")
                || name.contains("tron solar sailer")
                || name.contains("world series major league baseball");
    }

    private static boolean needsEcs(String name) {
        return name.contains("melody blaster")
                || name.contains("mind strike")
                || name.contains("mr. basic")
                || name.contains("jetsons")
                || name.contains("scooby doo")
                || name.contains("world series major league baseball");
    }

    private IntellivoiceSynthesizer voiceSynthesizer;

    public void openIntellivoiceSynthesizer() {
        if (voiceSynthesizer == null || !voiceSynthesizer.isDisplayable()) {
            voiceSynthesizer =
                    new IntellivoiceSynthesizer(memory.getVoice(), memory.getVoice().getRom());
        }
        voiceSynthesizer.setVisible(true);
        voiceSynthesizer.toFront();
        voiceSynthesizer.requestFocus();
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.VK_F11) {
            openIntellivoiceSynthesizer();
            return;
        }
        keyboard.keyPressed(event.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.VK_F11) {
            return;
        }
        keyboard.keyReleased(event.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    protected void showMessage(String message) {
        try {
            if (display != null) display.showMessage(10, 10, message);
        } catch (Throwable ignored) {
        }
    }
}
