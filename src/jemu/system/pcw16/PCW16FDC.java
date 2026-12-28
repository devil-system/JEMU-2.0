/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      The PcW16's Super-I/O FDC runs off a much faster clock than the classic PCW's
 *               uPD765.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

import jemu.core.device.storage.floppy.UPD765A;

/**
 * The PcW16's Super-I/O FDC runs off a much faster clock than the classic PCW's uPD765. The real
 * 1.44 MB drive delivers a byte every ~16 us (= ~256 cycles at 16 MHz) and the boot ROM's drain
 * loops are written for that. Stretch the data/seek timers accordingly so the ROM's non-DMA
 * transfer keeps up without overruns.
 */
final class PCW16FDC extends UPD765A {
    private static final int SCALE = 3; // 96 * 3 = 288 cycles ~ 18 us per byte

    PCW16FDC() {
        super(1);
        perByteInterrupt = true;
        stretch();
    }

    /**
     * A real uPD765 asserts INTRQ when the DOR reset line is released; the driver acknowledges it
     * with SENSE INTERRUPT STATUS. Rosanne's early init waits for exactly this edge (F8 bit 6)
     * before probing the drive, so the reset must latch the interrupt line here too.
     */
    @Override
    public void softReset() {
        super.softReset();
        raiseInterrupt();
    }

    private void stretch() {
        // PcW16 clocks this adapter at the CPU rate, unlike the 1 MHz DD
        // adapters. Keep its established HD byte period independent of the
        // base controller's DD timing constants.
        countMFM = 96 * SCALE;
        countFM = 192 * SCALE;
        countPoll *= SCALE;
        countTrack *= SCALE;
    }
}
