package jemu.ui;

/**
 * Listener-Interface für FPS-Updates vom Display.
 * Implementierungen werden über die aktuelle Framerate informiert.
 */
public interface FPSListener {
    
    /**
     * Wird aufgerufen, wenn die FPS-Zahl aktualisiert wurde.
     * Typischerweise einmal pro Sekunde.
     * 
     * @param fps Die aktuell gemessenen Frames pro Sekunde
     */
    void fpsUpdated(int fps);
}