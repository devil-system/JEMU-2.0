/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the FPS Listener contract used by emulator components.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

/**
 * Listener-Interface für FPS-Updates vom Display. Implementierungen werden über die aktuelle
 * Framerate informiert.
 */
public interface FPSListener {

    /**
     * Wird aufgerufen, wenn die FPS-Zahl aktualisiert wurde. Typischerweise einmal pro Sekunde.
     *
     * @param fps Die aktuell gemessenen Frames pro Sekunde
     */
    void fpsUpdated(int fps);
}
