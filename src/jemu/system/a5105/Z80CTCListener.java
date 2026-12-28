/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the Z80 CTC Listener contract used by emulator components for Robotron
 *               A5105.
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
 * Interface fuer das Empfangen von Nulldurchgaengen von CTC-Kanaelen
 */

package jemu.system.a5105;

public interface Z80CTCListener {
    public void z80CTCUpdate(Z80CTC ctc, int timerNum);
}
