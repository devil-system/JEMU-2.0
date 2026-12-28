/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the Z80 PIO Port Listener contract used by emulator components for
 *               Robotron A5105.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/*
 * (c) 2008-2017 Jens Mueller
 *
 * Z80-Emulator
 *
 * Interface fuer das Empfangen von Ereignissen,
 * wenn sich der IO-Zustand eines PIO-Ports geaendert hat.
 */

package jemu.system.a5105;

public interface Z80PIOPortListener {
    public void z80PIOPortStatusChanged(Z80PIO pio, Z80PIO.PortInfo port, Z80PIO.Status status);
}
