/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the IEC Host contract used by emulator components.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.io;

/**
 * Interface für Computer, die den IEC-Bus (Commodore Serial Bus) nutzen. Wird von C64, Plus/4,
 * C128, VIC-20 etc. implementiert.
 */
public interface IECHost {

    /**
     * Liest den aktuellen Zustand der IEC-Ausgangsleitungen des Hosts.
     *
     * @return Bitmuster: Bit 3 (0x08): ATN wird auf LOW gezogen Bit 4 (0x10): CLK wird auf LOW
     *     gezogen Bit 5 (0x20): DATA wird auf LOW gezogen
     */
    int readIECOutput();

    /**
     * Wird aufgerufen, wenn das Laufwerk ein Byte über Fast Serial gesendet hat (1571 CIA SDR →
     * C128 CIA2 SP).
     *
     * <p>Nur relevant für C128 mit 1571. Andere Hosts können die Default-Implementierung nutzen (=
     * ignorieren).
     *
     * <p>VICE: iec_fast_drive_write() → iecbus.c → maincpu CIA2 SP interrupt
     *
     * @param value Das gesendete Byte (0x00-0xFF)
     */
    default void fastSerialByteReady(int value) {
        // Standard: ignorieren (C64, VIC-20, Plus/4 unterstützen kein Fast Serial)
    }

    /**
     * Gibt an, ob dieser Host Fast Serial unterstützt. C128 überschreibt dies mit {@code return
     * true}.
     *
     * @return true wenn Fast Serial (CIA SP/CNT) unterstützt wird
     */
    default boolean supportsFastSerial() {
        return false;
    }

    /** Optionale Methode für Debugging. */
    default String getHostName() {
        return "IEC Host";
    }
}
