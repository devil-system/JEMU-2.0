package jemu.system.a1200;

import jemu.core.device.storage.floppy.Drive;

/** LED-only adapter; never used by the floppy controller or image chooser. */
final class HardDriveActivity extends Drive {
    private int frames;
    HardDriveActivity(int unit) { super(1); name = "HD" + unit; }
    @Override public boolean isHardDisk() { return true; }
    void pulse() { frames = 3; setActive(true); }
    void frame() { if (frames > 0 && --frames == 0) setActive(false); }
    void clear() { frames = 0; setActive(false); }
}
