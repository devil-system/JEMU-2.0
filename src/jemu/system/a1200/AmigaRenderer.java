/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Renders the emulated video output for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import java.util.Arrays;
import jemu.core.renderer.Renderer;

public final class AmigaRenderer extends Renderer {
    private final AmigaChipset chipset;
    private boolean rendering = true;

    AmigaRenderer(AmigaChipset chipset) {
        super("Amiga 500 Renderer");
        this.chipset = chipset;
    }

    public void setRendering(boolean rendering) {
        this.rendering = rendering;
    }

    public void renderFrame() {
        if (!rendering || pixels == null) return;
        chipset.renderFrame(pixels, Denise.OUT_WIDTH, Denise.OUT_HEIGHT);
    }

    public void clear(int rgb) {
        if (pixels != null) Arrays.fill(pixels, rgb);
    }
}
