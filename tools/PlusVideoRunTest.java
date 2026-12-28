/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks loading generated video output through Run in Emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import jemu.tools.plusvideo.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.system.cpc.*;
import java.nio.file.*;
import javax.swing.*;
import java.lang.reflect.*;
import java.awt.*;

public class PlusVideoRunTest {
    static class Silent extends SoundPlayer {
        public int getSampleRate() {
            return 44100;
        }

        public void writeMono(int v) {}

        public void writeStereo(int a, int b) {}

        public void play() {}

        public void stop() {}

        public void resync() {}

        public void dispose() {}

        public long getRate() {
            return 1000;
        }

        public long getCount() {
            return 0;
        }

        public long getUpdates() {
            return 0;
        }

        public long getDeviation() {
            return 0;
        }
    }

    static class Machine extends CPCPlus {
        boolean started;

        Machine(String model) {
            super(model);
        }

        public void run() {}

        public void start() {
            started = true;
        }

        protected void syncProcessor() {}

        public int getMode() {
            return RUN;
        }

        void silent() throws Exception {
            psg.getSoundPlayer().dispose();
            Field f = SoundDevice.class.getDeclaredField("player");
            f.setAccessible(true);
            f.set(psg, new Silent());
        }

        int read(int a) {
            return memory.readByte(a);
        }

        void cpuStep() {
            z80.step();
        }

        long cycles() {
            return z80.getCycles();
        }
    }

    static class Host implements EmulatorMenuHost {
        final Machine c;
        final Path expected;
        final JPanel panel = new JPanel();
        int typed, focused, refreshed;

        Host(Machine c, Path p) {
            this.c = c;
            expected = p;
        }

        public Component menuComponent() {
            return panel;
        }

        public Display menuDisplay() {
            return null;
        }

        public Computer getComputer() {
            return c;
        }

        public boolean isStarted() {
            return true;
        }

        public void setComputer(String n) {}

        public void ejectLastMedia() {}

        public String loadFile(String n) {
            throw new AssertionError("Relative-media overload used");
        }

        public String loadFile(int type, String n, boolean usePath) {
            if (usePath || !Paths.get(n).equals(expected))
                throw new AssertionError("Incorrect export path: " + n);
            typed++;
            try {
                c.stop();
                c.loadFile(type, n);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
            return null;
        }

        public void focusDisplay() {
            focused++;
        }

        public void refreshDriveIndicators() {
            refreshed++;
        }

        public void showMenuDebugger() {}

        public boolean menuCrtSelected() {
            return false;
        }

        public boolean menuFrameskipSelected() {
            return false;
        }

        public boolean menuBorderSelected() {
            return false;
        }

        public void setMenuCrt(boolean v) {}

        public void setMenuFrameskip(boolean v) {}

        public void setMenuBorder(boolean v) {}
    }

    static Object field(Object o, String n) throws Exception {
        Field f = o.getClass().getDeclaredField(n);
        f.setAccessible(true);
        return f.get(o);
    }

    public static void main(String[] args) throws Exception {
        Settings.temporaryWrites(true);
        Path path = Paths.get(args[0]).toAbsolutePath();
        PlusVideoCodec.Clip clip = PlusVideoCodec.read(path);
        jemu.util.assembler.Z80Assembler.Result asm =
                jemu.util.assembler.Z80Assembler.assembleText(
                        Paths.get("video.asm"), PlusVideoPlayer.source());
        for (String model : new String[] {"CPC6128PLUS", "GX4000"}) {
            Machine c = new Machine(model);
            final JEMUMenuBar[] bar = {null};
            try {
                c.silent();
                Display d = new Display();
                d.setImageSize(c.getDisplaySize(true), c.getDisplayScale(true));
                c.setDisplay(d);
                c.initialise();
                Host host = new Host(c, path);
                SwingUtilities.invokeAndWait(
                        () -> {
                            try {
                                bar[0] = new JEMUMenuBar(host);
                                for (int i = 0; i < bar[0].tools.getItemCount(); i++) {
                                    JMenuItem item = bar[0].tools.getItem(i);
                                    if (item != null && item.getText().contains("Video...")) {
                                        item.doClick();
                                        break;
                                    }
                                }
                                PlusVideoFrame f = bar[0].plusVideo;
                                if (f == null) throw new AssertionError("Video menu missing");
                                Method set =
                                        PlusVideoFrame.class.getDeclaredMethod(
                                                "setClip", PlusVideoCodec.Clip.class, Path.class);
                                set.setAccessible(true);
                                set.invoke(f, clip, path);
                                set.invoke(f, clip, null);
                                JButton run = (JButton) field(f, "loadButton");
                                if (!run.isEnabled())
                                    throw new AssertionError("Source preview lost saved export");
                                run.doClick();
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        });
                if (host.typed != 1 || host.focused == 0 || host.refreshed == 0 || !c.started)
                    throw new AssertionError("Export not loaded/resumed through host");
                int remaining = asm.symbols.get("remaining"),
                        expected = clip.frames.size() - 1,
                        back = asm.symbols.get("back_high");
                long end = c.cycles() + 4000000;
                while (c.read(remaining) != (expected & 255)
                        || c.read(remaining + 1) != (expected >>> 8)) {
                    c.cpuStep();
                    if (c.cycles() > end) throw new AssertionError("Cartridge did not boot");
                }
                int base = (c.read(back) ^ 0xc0) << 8;
                for (int k = 0; k < 16384; k++)
                    if (c.read(base + k) != (clip.frames.get(0).screen[k] & 255))
                        throw new AssertionError("Wrong cartridge frame " + k);
                System.out.println(
                        "PASS "
                                + model
                                + ": actual menu -> Run button -> absolute CPR -> resume paused machine -> exact first native frame; saved target survives preview");
            } finally {
                SwingUtilities.invokeAndWait(
                        () -> {
                            if (bar[0] != null && bar[0].plusVideo != null)
                                bar[0].plusVideo.dispatchEvent(
                                        new java.awt.event.WindowEvent(
                                                bar[0].plusVideo,
                                                java.awt.event.WindowEvent.WINDOW_CLOSING));
                        });
                c.dispose();
            }
        }
        System.exit(0);
    }
}
