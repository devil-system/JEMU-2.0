/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Host controls for an existing cassette device.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.tape;

import java.io.File;
import java.util.Locale;
import java.util.function.*;
import jemu.core.device.Computer;

/** Host controls for an existing cassette device. No CPU clocks or ROM traps live here. */
public final class TapeDeck {
    private final Computer computer;
    private final BooleanSupplier loaded;
    private final String[] extensions;
    private Runnable play, pause, rewind, eject;
    private IntSupplier position = () -> -1, blockCount = () -> 0, currentBlock = () -> -1;
    private Supplier<String> status = () -> "Software-controlled cassette", name;
    private IntFunction<String> blockName;
    private IntConsumer seek;
    private String imagePath = "";
    private boolean directLoader;

    public TapeDeck(Computer computer, BooleanSupplier loaded, String... extensions) {
        this.computer = computer;
        this.loaded = loaded;
        this.extensions = extensions.clone();
    }

    public TapeDeck transport(Runnable play, Runnable pause, Runnable rewind, Runnable eject) {
        this.play = play;
        this.pause = pause;
        this.rewind = rewind;
        this.eject = eject;
        return this;
    }

    public TapeDeck progress(IntSupplier position) {
        this.position = position;
        return this;
    }

    public TapeDeck status(Supplier<String> status) {
        this.status = status;
        return this;
    }

    public TapeDeck name(Supplier<String> name) {
        this.name = name;
        return this;
    }

    public TapeDeck blocks(
            IntSupplier count, IntSupplier current, IntFunction<String> names, IntConsumer seek) {
        blockCount = count;
        currentBlock = current;
        blockName = names;
        this.seek = seek;
        return this;
    }

    public static TapeDeck directLoader(Computer c, String... extensions) {
        TapeDeck d = new TapeDeck(c, () -> false, extensions);
        d.directLoader = true;
        return d.status(
                () ->
                        "Cassette image loads directly into RAM; no running tape transport is emulated.");
    }

    public String[] getExtensions() {
        return extensions.clone();
    }

    public boolean accepts(String path) {
        String s = path.toLowerCase(Locale.ROOT);
        for (String ext : extensions) if (s.endsWith("." + ext)) return true;
        return false;
    }

    public boolean isLoaded() {
        return loaded.getAsBoolean();
    }

    public boolean isDirectLoader() {
        return directLoader;
    }

    public boolean canPlay() {
        return play != null;
    }

    public boolean canPause() {
        return pause != null;
    }

    public boolean canRewind() {
        return rewind != null;
    }

    public boolean canEject() {
        return eject != null;
    }

    public int getProgress() {
        return isLoaded() ? Math.max(-1, Math.min(100, position.getAsInt())) : -1;
    }

    public String getStatus() {
        return !isLoaded() && !directLoader ? "No cassette inserted" : status.get();
    }

    public int getBlockCount() {
        return isLoaded() ? blockCount.getAsInt() : 0;
    }

    public int getCurrentBlock() {
        return currentBlock.getAsInt();
    }

    public String getBlockName(int i) {
        return blockName == null ? "Block " + (i + 1) : blockName.apply(i);
    }

    public boolean canSeek() {
        return seek != null;
    }

    public void seek(int block) {
        if (seek == null)
            throw new UnsupportedOperationException("Block selection is not supported");
        seek.accept(block);
    }

    public void play() {
        require(play, "Play").run();
    }

    public void pause() {
        require(pause, "Pause").run();
    }

    public void rewind() {
        require(rewind, "Rewind").run();
    }

    public void eject() {
        require(eject, "Eject").run();
        imagePath = "";
        computer.forgetLastTapeMedia();
    }

    private Runnable require(Runnable action, String name) {
        if (action == null)
            throw new UnsupportedOperationException(name + " is not supported by this tape device");
        return action;
    }

    public void inserted(String path) {
        imagePath = path;
    }

    public String getImageName() {
        if (name != null && isLoaded()) {
            String value = name.get();
            if (value != null && !value.isEmpty()) return value;
        }
        String path = imagePath.isEmpty() ? computer.getLastMediaPath() : imagePath;
        return (isLoaded() || directLoader) && accepts(path)
                ? new File(path).getName()
                : isLoaded() ? "Cassette inserted" : "No cassette";
    }
}
