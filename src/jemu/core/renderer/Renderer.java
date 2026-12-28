/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Renders the emulated video output (Renderer).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.renderer;

import jemu.core.device.*;
import jemu.ui.*;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public class Renderer extends Device {

    protected Display display;
    public int[] pixels;

    public Renderer(String type) {
        super(type);
    }

    public void setDisplay(Display value) {
        display = value;
        pixels = display.getPixels();
    }

    public Display getDisplay() {
        return display;
    }

    public int[] getPixels() {
        return pixels;
    }
}
