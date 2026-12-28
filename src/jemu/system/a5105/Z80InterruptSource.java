/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the Z80 Interrupt Source contract used by emulator components for
 *               Robotron A5105.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/*
 * (c) 2008-2019 Jens Mueller
 *
 * Z80-Emulator
 *
 * Interface fuer eine Interrupt-Quelle
 */

package jemu.system.a5105;

public interface Z80InterruptSource {
    public void appendInterruptStatusHTMLTo(StringBuilder buf);

    public int interruptAccept(); // RET: Interrupt-Vektor

    public boolean interruptFinish(int retiAddr);

    public boolean isInterruptAccepted();

    public boolean isInterruptRequested();
}
