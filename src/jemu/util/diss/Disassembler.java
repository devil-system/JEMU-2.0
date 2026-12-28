/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Decodes machine instructions for debugger listings (Disassembler).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.*;
import jemu.core.device.memory.*;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public abstract class Disassembler {

    protected Object config;
    protected int addrMask = 0xffff;

    /** Maximale Instruktionslänge als Sicherheitsbegrenzung */
    protected static final int MAX_INSTRUCTION_LENGTH = 8;

    protected int nextAddress(int[] address) {
        int result = address[0];
        address[0] = (result + 1) & addrMask;
        return result;
    }

    public abstract String disassemble(Memory memory, int[] address);

    public String disassemble(Memory memory, int[] address, boolean showAddr, int dataPos) {
        int start = address[0];
        String addressText = addrMask == 0xFFFFFFFF ? Util.hex(start) : Util.hex((short) start);
        String result = (showAddr ? addressText + ": " : "") + disassemble(memory, address);

        if (dataPos != 0) {
            // Berechne die Anzahl konsumierter Bytes sicher
            int bytesConsumed = (address[0] - start) & addrMask;

            // Sicherheitsbegrenzung: Verhindere Endlosschleife bei
            // fehlerhafter Instruktionsdekodierung
            if (bytesConsumed == 0 || bytesConsumed > MAX_INSTRUCTION_LENGTH) {
                bytesConsumed =
                        Math.min(bytesConsumed == 0 ? 1 : bytesConsumed, MAX_INSTRUCTION_LENGTH);
            }

            // Auffüllen bis zur Datenposition
            StringBuilder sb = new StringBuilder(result);
            while (sb.length() < dataPos) {
                sb.append(' ');
            }

            // Hex-Dump der Instruktionsbytes
            for (int i = 0; i < bytesConsumed; i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                int addr = (start + i) & addrMask;
                sb.append(Util.hex((byte) memory.readByte(addr, config)));
            }

            result = sb.toString();
        }

        return result;
    }

    public void setMemoryConfiguration(Object value) {
        config = value;
    }

    public Object getMemoryConfiguration() {
        return config;
    }
}
