/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PET I/O Controller (PIA 6520 and VIA 6522 chips) Handles all I/O operations
 *               including keyboard, IEEE-488, and sound.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

/**
 * PET I/O Controller (PIA 6520 and VIA 6522 chips) Handles all I/O operations including keyboard,
 * IEEE-488, and sound
 */
public class PETIO {

    private PET system;
    private PETVideo video;
    private PETIEEE ieee;
    private PETKeyboard keyboard;
    private PETSound audio;

    private int[] keyrow = new int[10];

    // PIA1 registers
    private int pia1_pa_in = 0xF0;
    private int pia1_pa_out = 0;
    private int pia1_ddra = 0;
    private int pia1_cra = 0;
    private int pia1_pb_in = 0xFF;
    private int pia1_pb_out = 0;
    private int pia1_ddrb = 0;
    private int pia1_crb = 0;
    private int pia1_ca2 = 0;
    private int pia1_cb1 = 0;

    // PIA2 registers
    private int pia2_pa_in = 0;
    private int pia2_pa_out = 0;
    private int pia2_ddra = 0;
    private int pia2_cra = 0;
    private int pia2_pb_in = 0;
    private int pia2_pb_out = 0;
    private int pia2_ddrb = 0;
    private int pia2_crb = 0;

    // VIA registers
    private int via_drb_in = 0xFF;
    private int via_drb_out = 0;
    private int via_dra_in = 0xFF;
    private int via_dra_out = 0;
    private int via_ddrb = 0;
    private int via_ddra = 0;
    private int via_t1cl = 0xFF;
    private int via_t1ch = 0xFF;
    private int via_t1_1shot = 0;
    private int via_t1_undf = 0;
    private int via_t1ll = 0xFF;
    private int via_t1lh = 0xFF;
    private int via_t2cl = 0xFF;
    private int via_t2ch = 0xFF;
    private int via_t2ll = 0xFF;
    private int via_t2_1shot = 0;
    private int via_t2_undf = 0;
    private int via_sr = 0;
    private int via_sr_cntr = 0;
    private int via_sr_start = 0;
    private int via_acr = 0;
    private int via_pcr = 0;
    private int via_ifr = 0;
    private int via_ier = 0x80;
    private int via_cb1 = 1;
    private int via_cb2 = 1;

    private int audioSignal = 0;
    private int video_cycle = 0;

    // Video timing constants
    private static final int VSYNC_START = 3840;
    private static final int CYCLES_PER_FRAME = 16640;

    // ==================== Constructor ====================

    public PETIO(PET system, PETVideo video, PETIEEE ieee, PETKeyboard keyboard) {
        this.system = system;
        this.video = video;
        this.ieee = ieee;
        this.keyboard = keyboard;

        if (keyboard != null) {
            keyboard.setIO(this);
        }

        for (int i = 0; i < 10; i++) {
            keyrow[i] = 0xFF;
        }
    }

    public void setAudio(PETSound audio) {
        this.audio = audio;
    }

    // ==================== Reset ====================

    public void reset() {
        for (int i = 0; i < 10; i++) {
            keyrow[i] = 0xFF;
        }

        pia1_pa_in = 0xF0;
        pia1_pa_out = 0;
        pia1_ddra = 0;
        pia1_cra = 0;
        pia1_pb_in = 0xFF;
        pia1_pb_out = 0;
        pia1_ddrb = 0;
        pia1_crb = 0;
        pia1_ca2 = 0;
        pia1_cb1 = 0;

        pia2_pa_in = 0;
        pia2_pa_out = 0;
        pia2_ddra = 0;
        pia2_cra = 0;
        pia2_pb_in = 0;
        pia2_pb_out = 0;
        pia2_ddrb = 0;
        pia2_crb = 0;

        via_drb_in = 0xFF;
        via_drb_out = 0;
        via_dra_in = 0xFF;
        via_dra_out = 0;
        via_ddrb = 0;
        via_ddra = 0;
        via_t1cl = randomByte();
        via_t1ch = randomByte();
        via_t1_1shot = 0;
        via_t1_undf = 0;
        via_t1ll = randomByte();
        via_t1lh = randomByte();
        via_t2cl = randomByte();
        via_t2ch = randomByte();
        via_t2ll = randomByte();
        via_t2_1shot = 0;
        via_t2_undf = 0;
        via_sr = (int) (Math.random() * 255) & 0xFF;
        via_sr_cntr = 0;
        via_sr_start = 0;
        via_acr = 0;
        via_pcr = 0;
        via_ifr = 0;
        via_ier = 0x80;
        via_cb1 = 1;
        via_cb2 = 1;

        audioSignal = 0;
        video_cycle = 0;

        if (video != null) {
            video.setCharset(false);
        }
        if (ieee != null) {
            ieee.reset();
        }
    }

    private int randomByte() {
        return (int) (1 + Math.random() * 254) & 0xFF;
    }

    // ==================== IRQ Handling ====================

    public void updateIrq() {
        int irq = 0;

        if ((pia1_cra & 0x81) == 0x81
                || (pia1_cra & 0x48) == 0x48
                || (pia1_crb & 0x81) == 0x81
                || (pia1_crb & 0x48) == 0x48) {
            irq = 1;
        }

        if ((via_ifr & via_ier & 0x7F) != 0) {
            via_ifr |= 0x80;
            irq = 1;
        } else {
            via_ifr &= ~0x80;
        }

        system.irq_signal = irq;
    }

    // ==================== Keyboard Interface ====================

    public void setKeyrows(int[] rows) {
        for (int i = 0; i < 10; i++) {
            keyrow[i] = rows[i] & 0xFF;
        }

        if ((pia1_pa_out & 15) < 10) {
            pia1_pb_in = keyrow[pia1_pa_out & 15];
        } else {
            pia1_pb_in = 0xFF;
        }
    }

    // ==================== Sync Signal ====================

    public void sync(int sig) {
        if (sig != pia1_cb1) {
            if (((pia1_crb & 0x02) != 0 && sig != 0) || ((pia1_crb & 0x02) == 0 && sig == 0)) {
                pia1_crb |= 0x80;
                if ((pia1_crb & 0x01) != 0) {
                    updateIrq();
                }
            }
            pia1_cb1 = sig;
        }

        if (sig != 0) {
            via_drb_in |= 0x20;
        } else {
            via_drb_in &= ~0x20;
        }
    }

    // ==================== PIA1 ====================

    private int PIA1_read(int line) {
        switch (line) {
            case 0: // PA
                if ((pia1_cra & 0x04) != 0) {
                    if ((pia1_cra & 0xC0) != 0) {
                        pia1_cra &= 0x3F;
                        updateIrq();
                    }
                    if ((pia1_ddra & 0x40) == 0) {
                        if (ieee != null && ieee.EOIin()) {
                            pia1_pa_in |= 0x40;
                        } else {
                            pia1_pa_in &= 0xBF;
                        }
                    }
                    return (pia1_pa_in & ~pia1_ddra) | (pia1_pa_out & pia1_ddra);
                }
                return pia1_ddra;

            case 1: // CRA
                return pia1_cra;

            case 2: // PB
                if ((pia1_crb & 0x04) != 0) {
                    if ((pia1_crb & 0xC0) != 0) {
                        pia1_crb &= 0x3F;
                    }
                    updateIrq();
                    return (pia1_pb_in & ~pia1_ddrb) | (pia1_pb_out & pia1_ddrb);
                }
                return pia1_ddrb;

            case 3: // CRB
                return pia1_crb;
        }
        return 0xFF;
    }

    private void PIA1_write(int line, int d8) {
        switch (line) {
            case 0: // PA
                if ((pia1_cra & 0x04) != 0) {
                    pia1_pa_out = d8;
                    if ((pia1_pa_out & 15) < 10) {
                        pia1_pb_in = keyrow[pia1_pa_out & 15];
                    } else {
                        pia1_pb_in = 0xFF;
                    }
                } else {
                    pia1_ddra = d8;
                }
                break;

            case 1: // CRA
                pia1_cra = (pia1_cra & 0xC0) | (d8 & 0x3F);
                if ((pia1_cra & 0x38) == 0x38 && pia1_ca2 == 0) {
                    pia1_ca2 = 1;
                    if (video != null) {
                        video.setVideoBlank(false);
                    }
                    if (ieee != null) {
                        ieee.EOIout(true);
                    }
                } else if ((pia1_cra & 0x38) == 0x30 && pia1_ca2 != 0) {
                    pia1_ca2 = 0;
                    if (video != null) {
                        video.setVideoBlank(true);
                    }
                    if (ieee != null) {
                        ieee.EOIout(false);
                    }
                }
                break;

            case 2: // PB
                if ((pia1_crb & 0x04) != 0) {
                    pia1_pb_out = d8;
                } else {
                    pia1_ddrb = d8;
                }
                break;

            case 3: // CRB
                pia1_crb = (pia1_crb & 0xC0) | (d8 & 0x3F);
                updateIrq();
                break;
        }
    }

    // ==================== PIA2 ====================

    private int PIA2_read(int line) {
        switch (line) {
            case 0: // PA
                if ((pia2_cra & 0x04) != 0) {
                    if ((pia2_cra & 0xC0) != 0) {
                        pia2_cra &= 0x3F;
                        updateIrq();
                    }
                    if (pia2_ddra == 0 && ieee != null) {
                        pia2_pa_in = ieee.DIOin();
                    }
                    return (pia2_pa_in & ~pia2_ddra) | (pia2_pa_out & pia2_ddra);
                }
                return pia2_ddra;

            case 1: // CRA
                return pia2_cra;

            case 2: // PB
                if ((pia2_crb & 0x04) != 0) {
                    if ((pia2_crb & 0x3F) != 0) {
                        pia2_crb &= 0x3F;
                        updateIrq();
                    }
                    return (pia2_pb_in & ~pia2_ddrb) | (pia2_pb_out & pia2_ddrb);
                }
                return pia2_ddrb;

            case 3: // CRB
                if (ieee != null && ieee.SRQin()) {
                    pia2_crb |= 0x80;
                } else {
                    pia2_crb &= 0x7F;
                }
                return pia2_crb;
        }
        return 0xFF;
    }

    private void PIA2_write(int line, int d8) {
        switch (line) {
            case 0: // PA
                if ((pia2_cra & 0x04) != 0) {
                    pia2_pa_out = d8;
                } else {
                    pia2_ddra = d8;
                }
                break;

            case 1: // CRA
                pia2_cra = (pia2_cra & 0xC0) | (d8 & 0x3F);
                if (ieee != null) {
                    ieee.NDACout((pia2_cra & 0x08) != 0x00);
                }
                break;

            case 2: // PB
                if ((pia2_crb & 0x04) != 0) {
                    pia2_pb_out = d8;
                    if (pia2_ddrb == 0xFF && ieee != null) {
                        ieee.DIOout(pia2_pb_out);
                    }
                } else {
                    pia2_ddrb = d8;
                }
                break;

            case 3: // CRB
                pia2_crb = (pia2_crb & 0xC0) | (d8 & 0x3F);
                if (ieee != null) {
                    ieee.DAVout((pia2_crb & 0x08) != 0x00);
                }
                break;
        }
    }

    // ==================== VIA ====================

    private int VIA_read(int line) {
        switch (line) {
            case 0x0: // DRB
                if ((via_pcr & 0xA0) != 0x20) {
                    if ((via_ifr & 0x08) != 0) {
                        via_ifr &= ~0x08;
                        if ((via_ier & 0x08) != 0) {
                            updateIrq();
                        }
                    }
                }
                if ((via_ifr & 0x10) != 0) {
                    via_ifr &= ~0x10;
                    if ((via_ier & 0x10) != 0) {
                        updateIrq();
                    }
                }
                if (ieee != null) {
                    if ((via_ddrb & 0x80) == 0) {
                        via_drb_in = ieee.DAVin() ? (via_drb_in | 0x80) : (via_drb_in & 0x7F);
                    }
                    if ((via_ddrb & 0x40) == 0) {
                        via_drb_in = ieee.NRFDin() ? (via_drb_in | 0x40) : (via_drb_in & 0xBF);
                    }
                    if ((via_ddrb & 0x01) == 0) {
                        via_drb_in = ieee.NDACin() ? (via_drb_in | 0x01) : (via_drb_in & 0xFE);
                    }
                }
                return (via_drb_in & ~via_ddrb) | (via_drb_out & via_ddrb);

            case 0x1: // DRA
                if ((via_pcr & 0x0A) != 0x02) {
                    if ((via_ifr & 0x01) != 0) {
                        via_ifr &= ~0x01;
                        if ((via_ier & 0x01) != 0) {
                            updateIrq();
                        }
                    }
                }
                if ((via_ifr & 0x02) != 0) {
                    via_ifr &= ~0x02;
                    if ((via_ier & 0x02) != 0) {
                        updateIrq();
                    }
                }
                return (via_dra_in & ~via_ddra) | (via_dra_out & via_ddra);

            case 0x2:
                return via_ddrb;
            case 0x3:
                return via_ddra;

            case 0x4: // T1CL
                if ((via_ifr & 0x40) != 0) {
                    via_ifr &= ~0x40;
                    if ((via_ier & 0x40) != 0) {
                        updateIrq();
                    }
                }
                return via_t1cl;

            case 0x5:
                return via_t1ch;
            case 0x6:
                return via_t1ll;
            case 0x7:
                return via_t1lh;

            case 0x8: // T2CL
                if ((via_ifr & 0x20) != 0) {
                    via_ifr &= ~0x20;
                    if ((via_ier & 0x20) != 0) {
                        updateIrq();
                    }
                }
                return via_t2cl;

            case 0x9:
                return via_t2ch;

            case 0xA: // SR
                if ((via_ifr & 0x04) != 0) {
                    via_ifr &= ~0x04;
                    if ((via_ier & 0x04) != 0) {
                        updateIrq();
                    }
                }
                if ((via_acr & 0x1C) != 0 && via_sr_cntr == 0) {
                    via_sr_start = 1;
                }
                return via_sr;

            case 0xB:
                return via_acr;
            case 0xC:
                return via_pcr;
            case 0xD:
                return via_ifr;
            case 0xE:
                return via_ier;
            case 0xF:
                return (via_dra_in & ~via_ddra) | (via_dra_out & via_ddra);
        }
        return 0xFF;
    }

    private void VIA_write(int line, int d8) {
        switch (line) {
            case 0x0: // DRB
                if ((via_pcr & 0xA0) != 0x20) {
                    if ((via_ifr & 0x08) != 0) {
                        via_ifr &= ~0x08;
                        if ((via_ier & 0x08) != 0) {
                            updateIrq();
                        }
                    }
                }
                if ((via_ifr & 0x10) != 0) {
                    via_ifr &= ~0x10;
                    if ((via_ier & 0x10) != 0) {
                        updateIrq();
                    }
                }
                via_drb_out = d8;
                if (ieee != null) {
                    if ((via_ddrb & 0x04) != 0) {
                        ieee.ATNout((via_drb_out & 0x04) != 0x00);
                    }
                    if ((via_ddrb & 0x02) != 0) {
                        ieee.NRFDout((via_drb_out & 0x02) != 0x00);
                    }
                }
                break;

            case 0x1: // DRA
                if ((via_pcr & 0x0A) != 0x02) {
                    if ((via_ifr & 0x01) != 0) {
                        via_ifr &= ~0x01;
                        if ((via_ier & 0x01) != 0) {
                            updateIrq();
                        }
                    }
                }
                if ((via_ifr & 0x02) != 0) {
                    via_ifr &= ~0x02;
                    if ((via_ier & 0x02) != 0) {
                        updateIrq();
                    }
                }
                via_dra_out = d8;
                break;

            case 0x2:
                via_ddrb = d8;
                break;
            case 0x3:
                via_ddra = d8;
                break;

            case 0x4: // T1CL (latch)
                via_t1ll = d8;
                break;

            case 0x5: // T1CH
                if ((via_ifr & 0x40) != 0) {
                    via_ifr &= ~0x40;
                    if ((via_ier & 0x40) != 0) {
                        updateIrq();
                    }
                }
                via_t1lh = d8;
                via_t1_undf = 1;
                via_t1_1shot = 1;
                break;

            case 0x6:
                via_t1ll = d8;
                break;

            case 0x7: // T1LH
                if ((via_ifr & 0x40) != 0) {
                    via_ifr &= ~0x40;
                    if ((via_ier & 0x40) != 0) {
                        updateIrq();
                    }
                }
                via_t1lh = d8;
                break;

            case 0x8: // T2CL (latch)
                via_t2ll = d8;
                break;

            case 0x9: // T2CH
                if ((via_ifr & 0x20) != 0) {
                    via_ifr &= ~0x20;
                    if ((via_ier & 0x20) != 0) {
                        updateIrq();
                    }
                }
                if ((via_acr & 0x20) == 0) {
                    via_t2_1shot = 1;
                }
                via_t2cl = via_t2ll;
                via_t2ch = d8;
                if ((via_acr & 0x20) == 0) {
                    via_t2cl++;
                    if (via_t2cl > 0xFF) {
                        via_t2cl = 0;
                        via_t2ch++;
                        if (via_t2ch > 0xFF) {
                            via_t2ch = 0;
                        }
                    }
                }
                break;

            case 0xA: // SR
                if ((via_ifr & 0x04) != 0) {
                    via_ifr &= ~0x04;
                    if ((via_ier & 0x04) != 0) {
                        updateIrq();
                    }
                }
                if ((via_acr & 0x1C) != 0) {
                    via_sr_start = 1;
                }
                via_sr = d8;
                break;

            case 0xB: // ACR
                if ((d8 & 0x1C) == 0) {
                    via_sr_cntr = 0;
                    via_cb1 = 1;
                }
                via_acr = d8;
                break;

            case 0xC: // PCR - Peripheral Control Register
                // CA2 Control (Bits 1-3) steuert Character ROM
                if ((via_pcr & 0x0E) != (d8 & 0x0E)) {
                    if (video != null) {
                        // Bit 1: 0 = Graphics (Uppercase+Graphics), 1 = Text (Lowercase)
                        // POKE 59468,12 -> Bit 1 = 0 -> Graphics
                        // POKE 59468,14 -> Bit 1 = 1 -> Lowercase
                        boolean lowercase = (d8 & 0x02) != 0;
                        video.setCharset(lowercase);
                    }
                }

                // CB2 Control (Bits 5-7) für Audio
                if ((d8 & 0xC0) == 0xC0) {
                    via_cb2 = (d8 >> 5) & 1;
                } else if ((via_pcr & 0xC0) == 0xC0 && (via_t2ll == 0 || via_t2cl == 0)) {
                    audioSignal = 0;
                }
                via_pcr = d8;
                break;

            case 0xD: // IFR
                via_ifr &= ~(d8 & 0x7F);
                updateIrq();
                break;

            case 0xE: // IER
                if ((d8 & 0x80) != 0) {
                    via_ier |= d8;
                } else {
                    via_ier &= ~d8;
                }
                updateIrq();
                break;

            case 0xF: // ANH
                via_dra_out = d8;
                break;
        }
    }

    // ==================== VIA Cycle ====================

    private void VIA_cycle() {
        // Timer 1
        if (via_t1_undf != 0) {
            via_t1cl = via_t1ll;
            via_t1ch = via_t1lh;
            via_t1_undf = 0;
        } else if (via_t1cl-- == 0) {
            if (via_t1ch-- == 0) {
                via_t1_undf = 1;
                if (via_t1_1shot != 0) {
                    via_ifr |= 0x40;
                    if ((via_ier & 0x40) != 0) {
                        updateIrq();
                    }
                    if ((via_acr & 0x40) == 0) {
                        via_t1_1shot = 0;
                    }
                }
            }
        }
        via_t1cl &= 0xFF;
        via_t1ch &= 0xFF;

        // Timer 2
        if (via_t2_undf != 0) {
            via_t2cl = via_t2ll;
            if ((via_acr & 0x1C) == 0x10 && via_sr_cntr > 0) {
                via_cb1 = via_cb1 != 0 ? 0 : 1;
                if (via_cb1 != 0) {
                    via_sr = ((via_sr >> 7) | (via_sr << 1)) & 0xFF;
                    via_cb2 = via_sr & 1;
                }
            } else if ((via_acr & 0x0C) == 4 && via_sr_cntr > 0) {
                via_cb1 = via_cb1 != 0 ? 0 : 1;
                if (via_cb1 != 0) {
                    if ((via_acr & 0x10) != 0) {
                        via_sr = ((via_sr >> 7) | (via_sr << 1)) & 0xFF;
                    } else {
                        via_sr = ((via_sr << 1) | 1) & 0xFF;
                    }
                    via_cb2 = via_sr & 1;
                    if (--via_sr_cntr == 0) {
                        via_ifr |= 0x04;
                        if ((via_ier & 0x04) != 0) {
                            updateIrq();
                        }
                    }
                }
            }
            via_t2_undf = 0;
        } else if ((via_acr & 0x20) == 0 && via_t2cl-- == 0) {
            if ((via_acr & 0x14) != 0) {
                via_t2_undf = 1;
            }
            if (via_t2ch-- == 0) {
                if (via_t2_1shot != 0) {
                    via_ifr |= 0x20;
                    if ((via_ier & 0x20) != 0) {
                        updateIrq();
                    }
                    via_t2_1shot = 0;
                }
            }
        }
        via_t2cl &= 0xFF;
        via_t2ch &= 0xFF;

        // Shift register
        if (via_sr_cntr > 0 && (via_acr & 0x0C) == 8) {
            via_cb1 = via_cb1 != 0 ? 0 : 1;
            if (via_cb1 != 0) {
                if ((via_acr & 0x10) != 0) {
                    via_sr = ((via_sr >> 7) | (via_sr << 1)) & 0xFF;
                } else {
                    via_sr = ((via_sr << 1) | 1) & 0xFF;
                }
                via_cb2 = via_sr & 1;
                if (--via_sr_cntr == 0) {
                    via_ifr |= 0x04;
                    if ((via_ier & 0x04) != 0) {
                        updateIrq();
                    }
                }
            }
        }

        if (via_sr_start != 0) {
            via_sr_start = 0;
            via_sr_cntr = (via_acr & 0x10) == 0 ? 8 : 9;
        }

        // Audio signal
        if (audio != null) {
            if ((via_t2ll | via_t2cl) != 0 && (via_acr & 0x1C) == 0x10) {
                if (via_t2_undf == 0) {
                    audioSignal = via_cb2;
                }
            } else if ((via_pcr & 0xC0) == 0xC0) {
                audioSignal = via_cb2;
            } else {
                audioSignal = 0;
            }
            audio.writeSignal(audioSignal);
        }
    }

    // ==================== External Interface ====================

    public int read(int addr) {
        int cs = (addr >> 4) & 7;
        switch (cs) {
            case 0:
                return (addr >> 8) & 0xFF;
            case 1:
                return PIA1_read(addr & 3);
            case 2:
                return PIA2_read(addr & 3);
            case 3:
                return PIA1_read(addr & 3) & PIA2_read(addr & 3);
            case 4:
                return VIA_read(addr & 0xF);
            case 5:
                return PIA1_read(addr & 3) & VIA_read(addr & 0xF);
            case 6:
                return PIA2_read(addr & 3) & VIA_read(addr & 0xF);
            case 7:
                return PIA1_read(addr & 3) & PIA2_read(addr & 3) & VIA_read(addr & 0xF);
        }
        return 0xFF;
    }

    public void write(int addr, int value) {
        int cs = (addr >> 4) & 7;
        int d8 = value & 0xFF;
        switch (cs) {
            case 1:
                PIA1_write(addr & 3, d8);
                break;
            case 2:
                PIA2_write(addr & 3, d8);
                break;
            case 3:
                PIA1_write(addr & 3, d8);
                PIA2_write(addr & 3, d8);
                break;
            case 4:
                VIA_write(addr & 0xF, d8);
                break;
            case 5:
                PIA1_write(addr & 3, d8);
                VIA_write(addr & 0xF, d8);
                break;
            case 6:
                PIA2_write(addr & 3, d8);
                VIA_write(addr & 0xF, d8);
                break;
            case 7:
                PIA1_write(addr & 3, d8);
                PIA2_write(addr & 3, d8);
                VIA_write(addr & 0xF, d8);
                break;
        }
    }

    public int dump(int addr) {
        return read(addr);
    }

    // ==================== Main Cycle ====================

    public void cycle() {
        video_cycle++;

        // Video timing
        if (video_cycle == VSYNC_START) {
            sync(1);
            if (keyboard != null) {
                keyboard.sync();
            }
        } else if (video_cycle >= CYCLES_PER_FRAME) {
            sync(0);
            if (video != null) {
                video.endFrame();
            }
            video_cycle = 0;
            if (video != null) {
                video.startFrame();
            }
        }

        // Video rendering
        if (video != null) {
            video.cycle(video_cycle);
        }

        // VIA timers
        VIA_cycle();

        // IEEE timeouts
        if (ieee != null) {
            ieee.checkTimeout();
        }
    }

    public int getVideoCycle() {
        return video_cycle;
    }

    public boolean isInVBlank() {
        return video_cycle >= VSYNC_START && video_cycle < CYCLES_PER_FRAME;
    }
}
