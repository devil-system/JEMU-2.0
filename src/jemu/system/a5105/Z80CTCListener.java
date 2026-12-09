/*
 * (c) 2008-2017 Jens Mueller
 *
 * Z80-Emulator
 *
 * Interface fuer das Empfangen von Nulldurchgaengen von CTC-Kanaelen
 */

package jemu.system.a5105;


public interface Z80CTCListener
{
  public void z80CTCUpdate( Z80CTC ctc, int timerNum );
}

