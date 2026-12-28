/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the SIO Handler hardware component for Atari XL/XE.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import java.util.Arrays;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;

public class SIOHandler extends Drive {

    protected static final int SIO_DATA_OFFSET = 32;

    protected Atari800XL atari;
    protected int[] sioBuffer = new int[1024];
    protected int sioOutIndex = 0;
    protected int sioOutPhase = 0;
    protected int sioDataIndex = 0;
    protected int sioPendingCmd = 0;
    protected int sioPendingSector = 0;
    protected int sioPendingBytes = 0;
    protected int sioInIndex = 0;
    protected int sioInSize = 0;

    protected long serialOutDoneCycle = Long.MAX_VALUE;
    protected long serialOutNeedCycle = Long.MAX_VALUE;
    protected long serialInReadyCycle = Long.MAX_VALUE;

    // JAXL Default Timings
    protected static final int SERIAL_OUT_NEED_DELAY = 900;
    protected static final int SERIAL_OUT_DONE_DELAY = 1500;
    protected static final int SERIAL_IN_FIRST_DELAY = 3000;
    protected static final int SERIAL_IN_DELAY = 900;

    protected int[] diskData;
    protected int diskSize;

    public SIOHandler(Atari800XL atari) {
        // Initialisiere die Drive-Basisklasse (1-seitig als Standard für Atari)
        super(1);
        this.atari = atari;
        this.name = "Atari SIO Disk Drive";
    }

    @Override
    public boolean isReady() {
        // Überschreibt die Standard-Drive-Logik, da wir diskData anstelle von DiscImage nutzen
        return diskData != null && diskSize > 0;
    }

    public void reset() {
        sioOutIndex = 0;
        sioOutPhase = 0;
        sioDataIndex = 0;
        sioPendingCmd = 0;
        sioPendingSector = 0;
        sioPendingBytes = 0;
        sioInIndex = 0;
        sioInSize = 0;
        serialOutDoneCycle = Long.MAX_VALUE;
        serialOutNeedCycle = Long.MAX_VALUE;
        serialInReadyCycle = Long.MAX_VALUE;

        setActive(false); // UI: Laufwerks-LED aus
    }

    public void loadDisk(byte[] data, String name) {
        if (data != null) {
            diskData = new int[data.length];
            for (int i = 0; i < data.length; i++) {
                diskData[i] = data[i] & 0xFF;
            }
            diskSize = data.length;
        } else {
            diskData = null;
            diskSize = 0;
        }
        this.diskChanged = true; // Signalisiert dem UI einen Disk-Wechsel
    }

    public static int sioChecksum(int[] buffer, int offset, int size) {
        int ck = 0;
        for (int i = 0; i < size; i++) {
            int val = buffer[offset + i] & 0xFF;
            int sum = ck + val;
            ck = (sum & 0xFF) + ((sum >> 8) & 0xFF);
            ck &= 0xFF;
        }
        // 132, 46, 143
        if (ck != 132 && ck != 46 && ck != 143) System.out.println(ck);
        return ck;
    }

    protected int diskSectorSize() {
        if (diskData == null || diskData.length < 16) {
            return 128;
        }
        int s = (diskData[4] & 0xFF) | ((diskData[5] & 0xFF) << 8);
        return (s == 128 || s == 256) ? s : 128;
    }

    protected void sioSectorBytesAndOffset(int sectorIndex, int sectorSize, int[] result) {
        if (sectorIndex < 4) {
            result[0] = 128;
            result[1] = (sectorIndex - 1) * 128;
        } else {
            result[0] = sectorSize;
            result[1] = (sectorIndex - 4) * sectorSize + 128 * 3;
        }
    }

    public void tickTimers(long cycle) {
        byte[] ram = atari.getAtariMemory().getRam();

        if (cycle >= serialOutDoneCycle) {
            ram[POKEY.IO_IRQST] &= ~Atari800XL.IRQ_SERIAL_OUT_DONE;
            serialOutDoneCycle = Long.MAX_VALUE;
        }

        if (cycle >= serialOutNeedCycle) {
            ram[POKEY.IO_IRQST] &= ~Atari800XL.IRQ_SERIAL_OUT_NEED;
            serialOutNeedCycle = Long.MAX_VALUE;
        }

        if (cycle >= serialInReadyCycle) {
            ram[POKEY.IO_IRQST] &= ~Atari800XL.IRQ_SERIAL_IN_READY;
            serialInReadyCycle = Long.MAX_VALUE;
        }
    }

    public int handleSerin() {
        byte[] ram = atari.getAtariMemory().getRam();
        if (sioInSize > 0) {
            ram[POKEY.IO_SERIN] = (byte) (sioBuffer[sioInIndex++] & 0xFF);
            sioInSize--;
            if (sioInSize > 0) {
                serialInReadyCycle = atari.getCPU().getCycles() + SERIAL_IN_DELAY;
            } else {
                sioInIndex = 0;
                // Datenübertragung beendet -> Laufwerk ist nicht mehr aktiv
                setActive(false);
            }
        }
        return ram[POKEY.IO_SERIN] & 0xFF;
    }

    public void handleSerout(int value) {
        long now = atari.getCPU().getCycles();
        serialOutNeedCycle = now + SERIAL_OUT_NEED_DELAY;

        if (sioOutPhase == 1) {
            sioBuffer[SIO_DATA_OFFSET + sioDataIndex] = value & 0xFF;
            sioDataIndex++;
            int expected = sioPendingBytes + 1;

            if (sioDataIndex == expected) {
                serialOutDoneCycle = now + SERIAL_OUT_DONE_DELAY;

                int sectorSize = diskSectorSize();
                int[] result = new int[2];
                sioSectorBytesAndOffset(sioPendingSector, sectorSize, result);
                int bytesToRead = result[0];
                int offset = result[1];
                int provided = sioBuffer[SIO_DATA_OFFSET + sioPendingBytes];
                int calculated = sioChecksum(sioBuffer, SIO_DATA_OFFSET, sioPendingBytes);

                if (calculated != provided
                        || diskData == null
                        || sioPendingSector == 0
                        || offset + 16 >= diskSize
                        || bytesToRead != sioPendingBytes) {
                    sioBuffer[0] = 'N';
                    sioQueueSerinResponse(now, 1);
                } else {
                    if (sioPendingCmd != 0x56) {
                        for (int i = 0; i < bytesToRead; i++) {
                            diskData[16 + offset + i] = sioBuffer[SIO_DATA_OFFSET + i];
                        }
                    }
                    sioBuffer[0] = 'A';
                    sioBuffer[1] = 'C';
                    sioQueueSerinResponse(now, 2);
                }

                sioOutPhase = 0;
                sioDataIndex = 0;
                sioPendingCmd = 0;
                sioPendingSector = 0;
                sioPendingBytes = 0;
                sioOutIndex = 0;
            }
            return;
        }

        if (sioOutIndex == 0 && value > 0 && value < 255) {
            sioBuffer[sioOutIndex++] = value & 0xFF;
            // SIO Kommunikation gestartet -> Laufwerk ist aktiv (LED an)
            setActive(true);
        } else if (sioOutIndex > 0) {
            sioBuffer[sioOutIndex++] = value & 0xFF;
            if (sioOutIndex == 5) {
                int ck = sioChecksum(sioBuffer, 0, 4);
                if (ck == sioBuffer[4]) {
                    serialOutDoneCycle = now + SERIAL_OUT_DONE_DELAY;
                    processSioCommand(now);
                } else {
                    // Checksummen-Fehler, schalte Laufwerk wieder ab
                    setActive(false);
                }
                sioOutIndex = 0;
            }
        }
    }

    protected int diskTrack, lastTrack;

    protected void processSioCommand(long now) {
        int dev = sioBuffer[0] & 0xFF;

        // Blockiere alle nicht-Disk-Geräte
        if (dev < 0x31 || dev > 0x38) {
            setActive(false);
            return;
        }

        int cmd = sioBuffer[1] & 0xFF;
        int sectorSize = diskSectorSize();
        int sectorIndex = (sioBuffer[2] & 0xFF) | ((sioBuffer[3] & 0xFF) << 8);
        int[] result = new int[2];
        int bytesToRead, offset;

        switch (cmd) {
            case 0x52: // READ
                if (sectorIndex == 0) {
                    sioBuffer[0] = 'N';
                    sioQueueSerinResponse(now, 1);
                } else {
                    int sectorsPerTrack = (diskSize == 133136) ? 26 : 18;
                    diskTrack = (sectorIndex - 1) / sectorsPerTrack;
                    int sectorOnTrack = ((sectorIndex - 1) % sectorsPerTrack) + 1;
                    if (lastTrack < diskTrack) {
                        Samples.TRACK.play();
                    } else if (lastTrack > diskTrack) {
                        Samples.TRACKBACK.play();
                    }
                    lastTrack = diskTrack;

                    System.out.println(
                            "Reading Track "
                                    + diskTrack
                                    + ", Sector "
                                    + sectorOnTrack
                                    + " (Absolute Sector: "
                                    + sectorIndex
                                    + ")");
                    sioSectorBytesAndOffset(sectorIndex, sectorSize, result);
                    bytesToRead = result[0];
                    offset = result[1];
                    if (diskData == null || offset + 16 >= diskSize) {
                        sioBuffer[0] = 'N';
                        sioQueueSerinResponse(now, 1);
                    } else {
                        sioBuffer[0] = 'A';
                        sioBuffer[1] = 'C';
                        for (int i = 0; i < bytesToRead; i++) {
                            sioBuffer[2 + i] = diskData[16 + offset + i] & 0xFF;
                        }
                        sioBuffer[bytesToRead + 2] = sioChecksum(sioBuffer, 2, bytesToRead);
                        sioQueueSerinResponse(now, bytesToRead + 3);
                    }
                }
                break;

            case 0x53: // STATUS
                if (sectorSize == 128) {
                    sioBuffer[0] = 'A';
                    sioBuffer[1] = 'C';
                    sioBuffer[2] = 0x10;
                    sioBuffer[3] = 0x00;
                    sioBuffer[4] = 0x01;
                    sioBuffer[5] = 0x00;
                    sioBuffer[6] = 0x11;
                } else {
                    sioBuffer[0] = 'A';
                    sioBuffer[1] = 'C';
                    sioBuffer[2] = 0x30;
                    sioBuffer[3] = 0x00;
                    sioBuffer[4] = 0x01;
                    sioBuffer[5] = 0x00;
                    sioBuffer[6] = 0x31;
                }
                if (diskData != null && diskData.length > 0) {
                    sioQueueSerinResponse(now, 7);
                } else {
                    setActive(false);
                }
                break;

            case 0x50:
            case 0x57:
            case 0x56: // WRITE
                if (isWriteProtected() || sectorIndex == 0) {
                    sioBuffer[0] = 'N';
                    sioQueueSerinResponse(now, 1);
                } else {
                    sioSectorBytesAndOffset(sectorIndex, sectorSize, result);
                    bytesToRead = result[0];
                    offset = result[1];
                    if (diskData == null || offset + 16 >= diskSize) {
                        sioBuffer[0] = 'N';
                        sioQueueSerinResponse(now, 1);
                    } else {
                        int sectorsPerTrack = (diskSize == 133136) ? 26 : 18;
                        diskTrack = (sectorIndex - 1) / sectorsPerTrack;
                        int sectorOnTrack = ((sectorIndex - 1) % sectorsPerTrack) + 1;
                        if (lastTrack < diskTrack) {
                            Samples.TRACK.play();
                        } else if (lastTrack > diskTrack) {
                            Samples.TRACKBACK.play();
                        }
                        lastTrack = diskTrack;

                        System.out.println(
                                "Writing Track "
                                        + diskTrack
                                        + ", Sector "
                                        + sectorOnTrack
                                        + " (Absolute Sector: "
                                        + sectorIndex
                                        + ")");
                        sioOutPhase = 1;
                        sioDataIndex = 0;
                        sioPendingCmd = cmd;
                        sioPendingSector = sectorIndex;
                        sioPendingBytes = bytesToRead;
                        sioBuffer[0] = 'A';
                        sioQueueSerinResponse(now, 1);
                    }
                }
                break;

            case 0x21: // FORMAT
                if (isWriteProtected() || diskData == null || diskSize <= 16) {
                    sioBuffer[0] = 'N';
                    sioQueueSerinResponse(now, 1);
                } else {
                    Arrays.fill(diskData, 16, diskSize, 0);
                    sioBuffer[0] = 'A';
                    sioBuffer[1] = 'C';
                    sioQueueSerinResponse(now, 2);
                }
                break;

            default:
                setActive(false);
                break;
        }
    }

    protected void sioQueueSerinResponse(long now, int size) {
        sioInSize = size;
        sioInIndex = 0;
        serialInReadyCycle = now + SERIAL_IN_FIRST_DELAY;
    }
}
