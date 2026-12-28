/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Dragon Data Dragon 32/64 computer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.dragon;

import java.util.Arrays;
import jemu.system.coco.Coco;
import jemu.system.coco.CocoMemory;

/**
 * Dragon Data Dragon 32/64 computer.
 *
 * <p>The Dragon and the early CoCo share the MC6809, MC6847, MC6821 PIAs and SAM-style memory/video
 * organisation. JEMU reuses the mature CoCo video, PIA and sound devices while supplying the Dragon
 * keyboard, PAL timing, Dragon ROM selection and Dragon 64 memory extension.
 *
 * <p>The system ROM is intentionally not bundled. Put a legally obtained DRAGON32.ROM or
 * DRAGON64.ROM in system/dragon/rom/.
 */
public class Dragon extends Coco {

    protected static final int DRAGON_LINES_PER_FRAME = 312;
    protected static final int DRAGON_LINES_PER_SECOND = 50 * DRAGON_LINES_PER_FRAME;

    protected final boolean dragon64;
    protected DragonMemory dragonMemory;

    public Dragon(String name) {
        super(name);
        dragon64 = name.toUpperCase().contains("64");

        // The base constructor creates a CoCo-compatible device set first.
        // Replace the memory and keyboard with their Dragon variants and
        // reconnect the already-created CPU/video devices.
        model = CocoMemory.MODEL_1;
        dragonMemory = new DragonMemory(this, dragon64);
        memory = dragonMemory;
        keyboard = new DragonKeyboard();
        memory.setKeyboard(keyboard);
        memory.debugCpu = cpu;
        cpu.setMemoryDevice(memory);
        video.setMemory(memory);
        addDevice(dragonMemory);
        addDevice(dragonMemory.fdc);
        addDevice(keyboard);

        wireSound();

        if (dragon64) {
            // PB2 has an external pull-up while configured as an input, so
            // the machine starts in its normal 32K ROM configuration.
            dragonMemory.pia1.bInput =
                    new jemu.system.coco.PIA6522.IntSupplier() {
                        public int get() {
                            return 0x05;
                        }
                    };

            // On the Dragon 64 the ROM-select signal is PIA1 PB2 ($FF22),
            // not the keyboard port PIA0 PB2 ($FF02).  Preserve the normal
            // CoCo/Dragon sound callback and add the ROM paging callback.
            final Runnable soundCallback = dragonMemory.pia1.onBDataWrite;
            dragonMemory.pia1.onBDataWrite =
                    new Runnable() {
                        public void run() {
                            if (soundCallback != null) soundCallback.run();
                            dragonMemory.setRomSelect(
                                    dragonMemory.pia1.bOutput(), dragonMemory.pia1.bDDR());
                        }
                    };
        }
        setBasePath("dragon");
    }

    public boolean isDragon64() {
        return dragon64;
    }

    public DragonMemory getDragonMemory() {
        return dragonMemory;
    }

    private byte[] tryRom(String name) {
        if (!hasRom(romPath + name)) return null;
        // Missing aliases are optional; a present but unreadable or malformed
        // ROM must reach the startup help instead of leaving an empty machine.
        byte[] data = getRom(romPath + name);
        int size = data.length;
        boolean combined = name.equals("DRAGON64.ROM") || name.equals("DRAGON64.BIN");
        if (size != 0x4000 && !(combined && size == 0x8000)) {
            throw new IllegalArgumentException(
                    "Invalid Dragon ROM size: "
                            + romPath
                            + name
                            + " ("
                            + size
                            + " bytes; expected "
                            + (combined ? "16384 or 32768" : "16384")
                            + ")");
        }
        return data;
    }

    @Override
    protected void loadROMs() {
        if (dragon64) {
            // Some distributions provide a concatenated 32 KiB image, while
            // MAME/XRoar-style sets provide the two physical 16 KiB ROMs.
            // Bank 0 is the normal 32K-mode ROM; bank 1 is the 64K-mode ROM.
            // Prefer the explicit pair if both forms are present, because it
            // identifies the physical ROMs unambiguously.
            byte[] bank0 =
                    tryFirstRom(
                            new String[] {
                                "DRAGON64_1.ROM", "DRAGON64_1.BIN", "D64_1.ROM", "d64_1.rom"
                            });
            byte[] bank1 =
                    tryFirstRom(
                            new String[] {
                                "DRAGON64_2.ROM", "DRAGON64_2.BIN", "D64_2.ROM", "d64_2.rom"
                            });
            if (bank0 != null) {
                byte[] image = new byte[0x8000];
                Arrays.fill(image, (byte) 0xFF);
                System.arraycopy(bank0, 0, image, 0, Math.min(bank0.length, 0x4000));
                if (bank1 != null) {
                    System.arraycopy(bank1, 0, image, 0x4000, Math.min(bank1.length, 0x4000));
                }
                dragonMemory.setDragonRom(image);
                System.out.println(
                        "Dragon 64 ROM banks loaded: bank 1 ("
                                + bank0.length
                                + " bytes)"
                                + (bank1 == null
                                        ? ", bank 2 missing"
                                        : ", bank 2 (" + bank1.length + " bytes)"));
                return;
            }

            byte[] combined = tryRom("DRAGON64.ROM");
            if (combined == null) combined = tryRom("DRAGON64.BIN");
            if (combined != null && combined.length >= 0x8000) {
                dragonMemory.setDragonRom(combined);
                System.out.println(
                        "Dragon 64 ROM loaded: DRAGON64 (" + combined.length + " bytes, combined)");
                return;
            }

            // A 16 KiB DRAGON64.ROM or a Dragon 32 image is also accepted as
            // a bank-0-only fallback, permitting 32K-mode startup.
            if (combined == null) {
                combined = tryFirstRom(new String[] {"DRAGON32.ROM", "DRAGON32.BIN", "DRAGON.ROM"});
            }
            if (combined != null) {
                dragonMemory.setDragonRom(combined);
                System.out.println(
                        "Dragon 64 bank 1 loaded (" + combined.length + " bytes; bank 2 missing)");
                return;
            }
        } else {
            String[] candidates = {"DRAGON32.ROM", "DRAGON32.BIN", "DRAGON.ROM"};
            for (int i = 0; i < candidates.length; i++) {
                byte[] data = tryRom(candidates[i]);
                if (data != null) {
                    dragonMemory.setDragonRom(data);
                    System.out.println(
                            "Dragon 32 ROM loaded: "
                                    + candidates[i]
                                    + " ("
                                    + data.length
                                    + " bytes)");
                    return;
                }
            }
        }
        throw new IllegalStateException(
                "Dragon " + (dragon64 ? "64" : "32") + " ROM missing in " + romPath);
    }

    private byte[] tryFirstRom(String[] names) {
        for (int i = 0; i < names.length; i++) {
            byte[] data = tryRom(names[i]);
            if (data != null) return data;
        }
        return null;
    }

    /** PAL Dragon frame timing: 50 Hz and 312 active/display timing lines. */
    @Override
    public void cycle() {
        frameCycles += 50;
        lineCycles += DRAGON_LINES_PER_SECOND;

        if (!basicBootstrap && player != null) {
            audioCount += audioAdd;
            if ((audioCount & AUDIO_TEST) != 0) {
                audioCount -= AUDIO_TEST;
                player.writeMono(soundSample());
            }
        }

        if (lineCycles >= CYCLES_PER_SECOND) {
            lineCycles -= CYCLES_PER_SECOND;
            memory.pulseHsync();
        }

        if ((++interruptDivider & 3) == 0) pollInterrupts();

        if (frameCycles >= CYCLES_PER_SECOND) {
            frameCycles -= CYCLES_PER_SECOND;
            memory.pulseFsync();
            if (!basicBootstrap) {
                if (frameSkip == 0) video.renderFrame();
                vSync();
            }
        }
    }
}
