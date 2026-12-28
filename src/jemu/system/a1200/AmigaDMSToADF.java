/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Amiga DMS To ADF hardware component for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Locale;

public class AmigaDMSToADF {

    private static final int HEADLEN = 56;
    private static final int THLEN = 20;
    private static final int TRACK_BUFFER_LEN = 32000;
    private static final int TEMP_BUFFER_LEN = 32000;

    private static final int QBITMASK = 0x00FF;
    private static final int MBITMASK = 0x3FFF;
    private static final int DBITMASK = 0x3FFF;

    private static final int F = 60;
    private static final int THRESHOLD = 2;
    private static final int N_CHAR = (256 - THRESHOLD + F);
    private static final int T = (N_CHAR * 2 - 1);
    private static final int R = (T - 1);
    private static final int MAX_FREQ = 0x8000;

    private static final int NC = 510;
    private static final int NPT = 20;
    private static final int N1 = 510;
    private static final int OFFSET = 253;

    private static final byte[] D_CODE =
            new byte[] {
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                        0x00, 0x00,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                        0x00, 0x00,
                0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01,
                        0x01, 0x01,
                0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02, 0x02,
                        0x02, 0x02,
                0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03,
                        0x03, 0x03,
                0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05,
                        0x05, 0x05,
                0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07,
                        0x07, 0x07,
                0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09,
                        0x09, 0x09,
                0x0A, 0x0A, 0x0A, 0x0A, 0x0A, 0x0A, 0x0A, 0x0A, 0x0B, 0x0B, 0x0B, 0x0B, 0x0B, 0x0B,
                        0x0B, 0x0B,
                0x0C, 0x0C, 0x0C, 0x0C, 0x0D, 0x0D, 0x0D, 0x0D, 0x0E, 0x0E, 0x0E, 0x0E, 0x0F, 0x0F,
                        0x0F, 0x0F,
                0x10, 0x10, 0x10, 0x10, 0x11, 0x11, 0x11, 0x11, 0x12, 0x12, 0x12, 0x12, 0x13, 0x13,
                        0x13, 0x13,
                0x14, 0x14, 0x14, 0x14, 0x15, 0x15, 0x15, 0x15, 0x16, 0x16, 0x16, 0x16, 0x17, 0x17,
                        0x17, 0x17,
                0x18, 0x18, 0x19, 0x19, 0x1A, 0x1A, 0x1B, 0x1B, 0x1C, 0x1C, 0x1D, 0x1D, 0x1E, 0x1E,
                        0x1F, 0x1F,
                0x20, 0x20, 0x21, 0x21, 0x22, 0x22, 0x23, 0x23, 0x24, 0x24, 0x25, 0x25, 0x26, 0x26,
                        0x27, 0x27,
                0x28, 0x28, 0x29, 0x29, 0x2A, 0x2A, 0x2B, 0x2B, 0x2C, 0x2C, 0x2D, 0x2D, 0x2E, 0x2E,
                        0x2F, 0x2F,
                0x30, 0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x3B, 0x3C, 0x3D,
                        0x3E, 0x3F
            };

    private static final byte[] D_LEN =
            new byte[] {
                0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03,
                        0x03, 0x03,
                0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03, 0x03,
                        0x03, 0x03,
                0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04,
                        0x04, 0x04,
                0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04,
                        0x04, 0x04,
                0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04,
                        0x04, 0x04,
                0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05,
                        0x05, 0x05,
                0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05,
                        0x05, 0x05,
                0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05,
                        0x05, 0x05,
                0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05, 0x05,
                        0x05, 0x05,
                0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06,
                        0x06, 0x06,
                0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06,
                        0x06, 0x06,
                0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06, 0x06,
                        0x06, 0x06,
                0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07,
                        0x07, 0x07,
                0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07,
                        0x07, 0x07,
                0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07, 0x07,
                        0x07, 0x07,
                0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08,
                        0x08, 0x08
            };

    private static final int[] CRC_TAB = createCRCTable();

    private final byte[] text = new byte[TEMP_BUFFER_LEN];

    private int quickTextLoc;
    private int mediumTextLoc;
    private int deepTextLoc;
    private int heavyTextLoc;

    private boolean initDeepTabs;

    private final int[] freq = new int[T + 1];
    private final int[] prnt = new int[T + N_CHAR];
    private final int[] son = new int[T];

    private final int[] left = new int[2 * NC - 1 + 16];
    private final int[] right = new int[2 * NC - 1 + 16];

    private final byte[] cLen = new byte[NC];
    private final byte[] ptLen = new byte[NPT];
    private final int[] cTable = new int[4096];
    private final int[] ptTable = new int[256];

    private int lastLen;
    private int np;

    private byte[] bitInput;
    private int bitInputPos;
    private int bitCount;
    private long bitBuf;

    private int pwdCrc;

    private int mkC;
    private int mkN;
    private int mkTblSiz;
    private int mkLen;
    private int mkDepth;
    private int mkMaxDepth;
    private int mkAvail;
    private int mkCodeword;
    private int mkBit;
    private int mkTabErr;
    private int[] mkTbl;
    private byte[] mkBlen;

    public String convertDMSToAdf(String file) throws IOException {
        return convertDMSToAdf(file, null);
    }

    public String convertDMSToAdf(String file, String password) throws IOException {
        if (file == null || file.trim().isEmpty()) {
            throw new IllegalArgumentException("file must not be null or empty");
        }

        Path input = Paths.get(file);
        byte[] dmsData = Files.readAllBytes(input);
        byte[] adfData = convert(dmsData, password);
        return saveAdf(file, adfData);
    }

    public byte[] convert(byte[] dmsData) throws IOException {
        return convert(dmsData, null);
    }

    public byte[] convert(byte[] dmsData, String password) throws IOException {
        if (dmsData == null || dmsData.length < HEADLEN) {
            throw new IOException("Invalid DMS file: file too short");
        }

        resetState();

        if (dmsData[0] != (byte) 'D'
                || dmsData[1] != (byte) 'M'
                || dmsData[2] != (byte) 'S'
                || dmsData[3] != (byte) '!') {
            throw new IOException("File is not a DMS archive");
        }

        int headerCrc = u16be(dmsData, HEADLEN - 2);
        int computedHeaderCrc = createCRC(dmsData, 4, HEADLEN - 6);
        if (headerCrc != computedHeaderCrc) {
            throw new IOException("DMS header CRC error");
        }

        int geninfo = u16be(dmsData, 10);
        int unpackedFileSize = u24be(dmsData, 25);
        int diskType = u16be(dmsData, 50);

        if (diskType == 7) {
            throw new IOException("FMS archives are not supported");
        }

        boolean encrypted = (geninfo & 2) != 0;
        boolean hasPassword = password != null;

        if (encrypted && !hasPassword) {
            throw new IOException("DMS archive is encrypted, password required");
        }

        if (hasPassword) {
            byte[] pwBytes = password.getBytes(StandardCharsets.ISO_8859_1);
            this.pwdCrc = createCRC(pwBytes, 0, pwBytes.length);
        } else {
            this.pwdCrc = 0;
        }

        initDecrunchers();

        ByteArrayOutputStream adfOut = new ByteArrayOutputStream(Math.max(unpackedFileSize, 32));
        int pos = HEADLEN;

        while (pos < dmsData.length) {
            if (dmsData.length - pos < THLEN) {
                break;
            }

            if (dmsData[pos] != (byte) 'T' || dmsData[pos + 1] != (byte) 'R') {
                break;
            }

            int trackHeaderCrc = u16be(dmsData, pos + THLEN - 2);
            int computedTrackHeaderCrc = createCRC(dmsData, pos, THLEN - 2);
            if (trackHeaderCrc != computedTrackHeaderCrc) {
                throw new IOException("Track header CRC error at offset " + pos);
            }

            int number = u16be(dmsData, pos + 2);
            int pklen1 = u16be(dmsData, pos + 6);
            int pklen2 = u16be(dmsData, pos + 8);
            int unpklen = u16be(dmsData, pos + 10);
            int flags = u8(dmsData[pos + 12]);
            int cmode = u8(dmsData[pos + 13]);
            int usum = u16be(dmsData, pos + 14);
            int dcrc = u16be(dmsData, pos + 16);

            pos += THLEN;

            if (pklen1 > TRACK_BUFFER_LEN
                    || pklen2 > TRACK_BUFFER_LEN
                    || unpklen > TRACK_BUFFER_LEN) {
                throw new IOException("Track too large: " + number);
            }

            if (pos + pklen1 > dmsData.length) {
                throw new IOException("Unexpected end of file while reading packed track data");
            }

            byte[] packed = Arrays.copyOfRange(dmsData, pos, pos + pklen1);
            pos += pklen1;

            int computedDataCrc = createCRC(packed, 0, pklen1);
            if (computedDataCrc != dcrc) {
                throw new IOException("Track data CRC error on track " + number);
            }

            if (hasPassword && number != 80) {
                dmsDecrypt(packed, pklen1);
            }

            if (number < 80 && unpklen > 2048) {
                byte[] unpacked;
                try {
                    unpacked = unpackTrack(packed, pklen2, unpklen, cmode, flags);
                } catch (IOException ex) {
                    if (hasPassword) {
                        throw new IOException(
                                "Error unpacking track " + number + " (wrong password possible)",
                                ex);
                    }
                    throw new IOException("Error unpacking track " + number, ex);
                }

                int checksum = calcChecksum(unpacked, 0, unpklen);
                if (checksum != usum) {
                    if (hasPassword) {
                        throw new IOException(
                                "Checksum error on track " + number + " (wrong password possible)");
                    }
                    throw new IOException("Checksum error after unpacking track " + number);
                }

                adfOut.write(unpacked, 0, unpklen);
            }
        }

        return adfOut.toByteArray();
    }

    private String saveAdf(String sourceDmsFile, byte[] adfData) throws IOException {
        Path output = Paths.get(toAdfFileName(sourceDmsFile));
        Files.write(output, adfData);
        return toAdfFileName(sourceDmsFile);
    }

    private String toAdfFileName(String file) {
        String lower = file.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".dms")) {
            return file.substring(0, file.length() - 4) + ".adf";
        }
        return file + ".adf";
    }

    private void resetState() {
        Arrays.fill(text, (byte) 0);

        Arrays.fill(freq, 0);
        Arrays.fill(prnt, 0);
        Arrays.fill(son, 0);

        Arrays.fill(left, 0);
        Arrays.fill(right, 0);
        Arrays.fill(cLen, (byte) 0);
        Arrays.fill(ptLen, (byte) 0);
        Arrays.fill(cTable, 0);
        Arrays.fill(ptTable, 0);

        lastLen = 0;
        np = 0;
        pwdCrc = 0;

        bitInput = null;
        bitInputPos = 0;
        bitCount = 0;
        bitBuf = 0L;

        initDeepTabs = true;
    }

    private void initDecrunchers() {
        quickTextLoc = 251;
        mediumTextLoc = 0x3FBE;
        heavyTextLoc = 0;
        deepTextLoc = 0x3FC4;
        initDeepTabs = true;
        Arrays.fill(text, (byte) 0);
    }

    private byte[] unpackTrack(byte[] packed, int pklen2, int unpklen, int cmode, int flags)
            throws IOException {
        byte[] out = new byte[unpklen];
        byte[] tmp = new byte[Math.max(unpklen, pklen2)];

        int rc;
        switch (cmode) {
            case 0:
                if (packed.length < unpklen) {
                    throw new IOException("Stored track is shorter than expected");
                }
                System.arraycopy(packed, 0, out, 0, unpklen);
                break;

            case 1:
                rc = unpackRLE(packed, out, unpklen);
                if (rc != 0) {
                    throw new IOException("RLE unpack failed");
                }
                break;

            case 2:
                rc = unpackQUICK(packed, tmp, pklen2);
                if (rc != 0) {
                    throw new IOException("QUICK unpack failed");
                }
                rc = unpackRLE(tmp, out, unpklen);
                if (rc != 0) {
                    throw new IOException("RLE unpack after QUICK failed");
                }
                break;

            case 3:
                rc = unpackMEDIUM(packed, tmp, pklen2);
                if (rc != 0) {
                    throw new IOException("MEDIUM unpack failed");
                }
                rc = unpackRLE(tmp, out, unpklen);
                if (rc != 0) {
                    throw new IOException("RLE unpack after MEDIUM failed");
                }
                break;

            case 4:
                rc = unpackDEEP(packed, tmp, pklen2);
                if (rc != 0) {
                    throw new IOException("DEEP unpack failed");
                }
                rc = unpackRLE(tmp, out, unpklen);
                if (rc != 0) {
                    throw new IOException("RLE unpack after DEEP failed");
                }
                break;

            case 5:
            case 6:
                rc = unpackHEAVY(packed, tmp, (cmode == 5) ? (flags & 7) : (flags | 8), pklen2);
                if (rc != 0) {
                    throw new IOException("HEAVY unpack failed");
                }
                if ((flags & 4) != 0) {
                    rc = unpackRLE(tmp, out, unpklen);
                    if (rc != 0) {
                        throw new IOException("RLE unpack after HEAVY failed");
                    }
                } else {
                    if (pklen2 < unpklen) {
                        throw new IOException("HEAVY output shorter than expected");
                    }
                    System.arraycopy(tmp, 0, out, 0, unpklen);
                }
                break;

            default:
                throw new IOException("Unknown compression mode: " + cmode);
        }

        if ((flags & 1) == 0) {
            initDecrunchers();
        }

        return out;
    }

    private int unpackRLE(byte[] in, byte[] out, int origsize) {
        int inPos = 0;
        int outPos = 0;

        while (outPos < origsize) {
            if (inPos >= in.length) {
                return 1;
            }

            int a = u8(in[inPos++]);
            if (a != 0x90) {
                out[outPos++] = (byte) a;
            } else {
                if (inPos >= in.length) {
                    return 1;
                }

                int b = u8(in[inPos++]);
                if (b == 0) {
                    out[outPos++] = (byte) a;
                } else {
                    if (inPos >= in.length) {
                        return 1;
                    }

                    a = u8(in[inPos++]);
                    int n;
                    if (b == 0xFF) {
                        if (inPos + 1 >= in.length) {
                            return 1;
                        }
                        n = (u8(in[inPos++]) << 8) | u8(in[inPos++]);
                    } else {
                        n = b;
                    }

                    if (outPos + n > origsize) {
                        return 1;
                    }

                    Arrays.fill(out, outPos, outPos + n, (byte) a);
                    outPos += n;
                }
            }
        }

        return 0;
    }

    private int unpackQUICK(byte[] in, byte[] out, int origsize) {
        initBitBuf(in);
        int outPos = 0;

        while (outPos < origsize) {
            if (getBits(1) != 0) {
                dropBits(1);
                int v = getBits(8);
                dropBits(8);

                out[outPos++] = (byte) v;
                text[quickTextLoc++ & QBITMASK] = (byte) v;
            } else {
                dropBits(1);

                int j = getBits(2) + 2;
                dropBits(2);

                int i = quickTextLoc - getBits(8) - 1;
                dropBits(8);

                while (j-- > 0) {
                    if (outPos >= origsize) {
                        return 1;
                    }
                    byte v = text[i++ & QBITMASK];
                    out[outPos++] = v;
                    text[quickTextLoc++ & QBITMASK] = v;
                }
            }
        }

        quickTextLoc = (quickTextLoc + 5) & QBITMASK;
        return 0;
    }

    private int unpackMEDIUM(byte[] in, byte[] out, int origsize) {
        initBitBuf(in);
        int outPos = 0;

        while (outPos < origsize) {
            if (getBits(1) != 0) {
                dropBits(1);
                int v = getBits(8);
                dropBits(8);

                out[outPos++] = (byte) v;
                text[mediumTextLoc++ & MBITMASK] = (byte) v;
            } else {
                dropBits(1);

                int c = getBits(8);
                dropBits(8);

                int j = D_CODE[c] + 3;
                int u = D_LEN[c];

                c = (((c << u) | getBits(u)) & 0xFF);
                dropBits(u);

                u = D_LEN[c];
                c = ((D_CODE[c] << 8) | (((c << u) | getBits(u)) & 0xFF));
                dropBits(u);

                int i = mediumTextLoc - c - 1;
                while (j-- > 0) {
                    if (outPos >= origsize) {
                        return 1;
                    }
                    byte v = text[i++ & MBITMASK];
                    out[outPos++] = v;
                    text[mediumTextLoc++ & MBITMASK] = v;
                }
            }
        }

        mediumTextLoc = (mediumTextLoc + 66) & MBITMASK;
        return 0;
    }

    private void initDeepTabs() {
        int i;
        int j;

        for (i = 0; i < N_CHAR; i++) {
            freq[i] = 1;
            son[i] = i + T;
            prnt[i + T] = i;
        }

        i = 0;
        j = N_CHAR;
        while (j <= R) {
            freq[j] = freq[i] + freq[i + 1];
            son[j] = i;
            prnt[i] = j;
            prnt[i + 1] = j;
            i += 2;
            j++;
        }

        freq[T] = 0xFFFF;
        prnt[R] = 0;
        initDeepTabs = false;
    }

    private int unpackDEEP(byte[] in, byte[] out, int origsize) {
        initBitBuf(in);
        if (initDeepTabs) {
            initDeepTabs();
        }

        int outPos = 0;
        while (outPos < origsize) {
            int c = decodeDeepChar();
            if (c < 256) {
                byte v = (byte) c;
                out[outPos++] = v;
                text[deepTextLoc++ & DBITMASK] = v;
            } else {
                int j = c - 255 + THRESHOLD;
                int i = deepTextLoc - decodeDeepPosition() - 1;

                while (j-- > 0) {
                    if (outPos >= origsize) {
                        return 1;
                    }
                    byte v = text[i++ & DBITMASK];
                    out[outPos++] = v;
                    text[deepTextLoc++ & DBITMASK] = v;
                }
            }
        }

        deepTextLoc = (deepTextLoc + 60) & DBITMASK;
        return 0;
    }

    private int decodeDeepChar() {
        int c = son[R];
        while (c < T) {
            c = son[c + getBits(1)];
            dropBits(1);
        }
        c -= T;
        updateDeep(c);
        return c;
    }

    private int decodeDeepPosition() {
        int i = getBits(8);
        dropBits(8);

        int c = (D_CODE[i] << 8);
        int j = D_LEN[i];

        i = (((i << j) | getBits(j)) & 0xFF);
        dropBits(j);

        return c | i;
    }

    private void reconstDeep() {
        int i;
        int j;
        int k;
        int f;
        int l;

        j = 0;
        for (i = 0; i < T; i++) {
            if (son[i] >= T) {
                freq[j] = (freq[i] + 1) / 2;
                son[j] = son[i];
                j++;
            }
        }

        for (i = 0, j = N_CHAR; j < T; i += 2, j++) {
            k = i + 1;
            f = freq[j] = freq[i] + freq[k];

            for (k = j - 1; f < freq[k]; k--) {
                // leer
            }
            k++;

            int count = j - k;
            if (count > 0) {
                System.arraycopy(freq, k, freq, k + 1, count);
                System.arraycopy(son, k, son, k + 1, count);
            }
            freq[k] = f;
            son[k] = i;
        }

        for (i = 0; i < T; i++) {
            k = son[i];
            if (k >= T) {
                prnt[k] = i;
            } else {
                prnt[k] = i;
                prnt[k + 1] = i;
            }
        }
    }

    private void updateDeep(int c) {
        if (freq[R] == MAX_FREQ) {
            reconstDeep();
        }

        c = prnt[c + T];
        do {
            int k = ++freq[c];
            int l = c + 1;

            if (k > freq[l]) {
                while (k > freq[++l]) {
                    // leer
                }
                l--;

                freq[c] = freq[l];
                freq[l] = k;

                int i = son[c];
                prnt[i] = l;
                if (i < T) {
                    prnt[i + 1] = l;
                }

                int j = son[l];
                son[l] = i;
                prnt[j] = c;
                if (j < T) {
                    prnt[j + 1] = c;
                }

                son[c] = j;
                c = l;
            }
        } while ((c = prnt[c]) != 0);
    }

    private int unpackHEAVY(byte[] in, byte[] out, int flags, int origsize) {
        int bitmask;
        if ((flags & 8) != 0) {
            np = 15;
            bitmask = 0x1FFF;
        } else {
            np = 14;
            bitmask = 0x0FFF;
        }

        initBitBuf(in);

        if ((flags & 2) != 0) {
            if (readTreeC() != 0) {
                return 1;
            }
            if (readTreeP() != 0) {
                return 2;
            }
        }

        int outPos = 0;
        while (outPos < origsize) {
            int c = decodeHeavyC();
            if (c < 256) {
                byte v = (byte) c;
                out[outPos++] = v;
                text[heavyTextLoc++ & bitmask] = v;
            } else {
                int j = c - OFFSET;
                int i = heavyTextLoc - decodeHeavyP() - 1;

                while (j-- > 0) {
                    if (outPos >= origsize) {
                        return 1;
                    }
                    byte v = text[i++ & bitmask];
                    out[outPos++] = v;
                    text[heavyTextLoc++ & bitmask] = v;
                }
            }
        }

        return 0;
    }

    private int decodeHeavyC() {
        int j = cTable[getBits(12)];
        if (j < N1) {
            dropBits(u8(cLen[j]));
        } else {
            dropBits(12);
            int i = getBits(16);
            int m = 0x8000;
            do {
                if ((i & m) != 0) {
                    j = right[j];
                } else {
                    j = left[j];
                }
                m >>= 1;
            } while (j >= N1);
            dropBits(u8(cLen[j]) - 12);
        }
        return j;
    }

    private int decodeHeavyP() {
        int j = ptTable[getBits(8)];
        if (j < np) {
            dropBits(u8(ptLen[j]));
        } else {
            dropBits(8);
            int i = getBits(16);
            int m = 0x8000;
            do {
                if ((i & m) != 0) {
                    j = right[j];
                } else {
                    j = left[j];
                }
                m >>= 1;
            } while (j >= np);
            dropBits(u8(ptLen[j]) - 8);
        }

        if (j != np - 1) {
            if (j > 0) {
                int bits = j - 1;
                j = getBits(bits) | (1 << bits);
                dropBits(bits);
            }
            lastLen = j;
        }

        return lastLen;
    }

    private int readTreeC() {
        int n = getBits(9);
        dropBits(9);

        if (n > 0) {
            for (int i = 0; i < n; i++) {
                cLen[i] = (byte) getBits(5);
                dropBits(5);
            }
            Arrays.fill(cLen, n, NC, (byte) 0);

            if (makeTable(NC, cLen, 12, cTable) != 0) {
                return 1;
            }
        } else {
            n = getBits(9);
            dropBits(9);
            Arrays.fill(cLen, (byte) 0);
            Arrays.fill(cTable, n);
        }

        return 0;
    }

    private int readTreeP() {
        int n = getBits(5);
        dropBits(5);

        if (n > 0) {
            for (int i = 0; i < n; i++) {
                ptLen[i] = (byte) getBits(4);
                dropBits(4);
            }
            Arrays.fill(ptLen, n, np, (byte) 0);

            if (makeTable(np, ptLen, 8, ptTable) != 0) {
                return 1;
            }
        } else {
            n = getBits(5);
            dropBits(5);
            Arrays.fill(ptLen, (byte) 0);
            Arrays.fill(ptTable, n);
        }

        return 0;
    }

    private int makeTable(int nchar, byte[] bitlen, int tablebits, int[] table) {
        mkN = mkAvail = nchar;
        mkBlen = bitlen;
        mkTbl = table;
        mkTblSiz = 1 << tablebits;
        mkBit = mkTblSiz / 2;
        mkMaxDepth = tablebits + 1;
        mkDepth = 1;
        mkLen = 1;
        mkC = -1;
        mkCodeword = 0;
        mkTabErr = 0;

        Arrays.fill(table, 0);

        mktbl();
        if (mkTabErr != 0) {
            return mkTabErr;
        }

        mktbl();
        if (mkTabErr != 0) {
            return mkTabErr;
        }

        if (mkCodeword != mkTblSiz) {
            return 5;
        }

        return 0;
    }

    private int mktbl() {
        int i = 0;

        if (mkTabErr != 0) {
            return 0;
        }

        if (mkLen == mkDepth) {
            while (++mkC < mkN) {
                if (u8(mkBlen[mkC]) == mkLen) {
                    i = mkCodeword;
                    mkCodeword += mkBit;
                    if (mkCodeword > mkTblSiz) {
                        mkTabErr = 1;
                        return 0;
                    }
                    while (i < mkCodeword) {
                        mkTbl[i++] = mkC;
                    }
                    return mkC;
                }
            }

            mkC = -1;
            mkLen++;
            mkBit >>= 1;
        }

        mkDepth++;
        if (mkDepth < mkMaxDepth) {
            mktbl();
            mktbl();
        } else if (mkDepth > 32) {
            mkTabErr = 2;
            return 0;
        } else {
            i = mkAvail++;
            if (i >= (2 * mkN - 1)) {
                mkTabErr = 3;
                return 0;
            }

            left[i] = mktbl();
            right[i] = mktbl();

            if (mkCodeword >= mkTblSiz) {
                mkTabErr = 4;
                return 0;
            }

            if (mkDepth == mkMaxDepth) {
                mkTbl[mkCodeword++] = i;
            }
        }

        mkDepth--;
        return i;
    }

    private void dmsDecrypt(byte[] p, int len) {
        for (int i = 0; i < len; i++) {
            int t = u8(p[i]);
            p[i] = (byte) (t ^ (pwdCrc & 0xFF));
            pwdCrc = ((pwdCrc >>> 1) + t) & 0xFFFF;
        }
    }

    private void initBitBuf(byte[] in) {
        bitInput = in;
        bitInputPos = 0;
        bitBuf = 0L;
        bitCount = 0;
        dropBits(0);
    }

    private int getBits(int n) {
        if (n == 0) {
            return 0;
        }
        return (int) (bitBuf >> (bitCount - n));
    }

    private void dropBits(int n) {
        bitCount -= n;
        bitBuf &= maskBits(bitCount);

        while (bitCount < 16) {
            int next = 0;
            if (bitInput != null && bitInputPos < bitInput.length) {
                next = u8(bitInput[bitInputPos++]);
            }
            bitBuf = ((bitBuf << 8) | next) & 0xFFFFFFFFL;
            bitCount += 8;
        }
    }

    private static long maskBits(int bits) {
        if (bits <= 0) {
            return 0L;
        }
        if (bits >= 32) {
            return 0xFFFFFFFFL;
        }
        return (1L << bits) - 1L;
    }

    private static int calcChecksum(byte[] mem, int off, int size) {
        int u = 0;
        for (int i = 0; i < size; i++) {
            u += u8(mem[off + i]);
        }
        return u & 0xFFFF;
    }

    private static int createCRC(byte[] mem, int off, int size) {
        int crc = 0;
        for (int i = 0; i < size; i++) {
            crc = CRC_TAB[(crc ^ u8(mem[off + i])) & 0xFF] ^ ((crc >> 8) & 0xFF);
        }
        return crc & 0xFFFF;
    }

    private static int[] createCRCTable() {
        int[] table = new int[256];
        for (int i = 0; i < 256; i++) {
            int crc = i;
            for (int j = 0; j < 8; j++) {
                if ((crc & 1) != 0) {
                    crc = (crc >>> 1) ^ 0xA001;
                } else {
                    crc >>>= 1;
                }
            }
            table[i] = crc & 0xFFFF;
        }
        return table;
    }

    private static int u8(byte b) {
        return b & 0xFF;
    }

    private static int u16be(byte[] data, int off) {
        return (u8(data[off]) << 8) | u8(data[off + 1]);
    }

    private static int u24be(byte[] data, int off) {
        return (u8(data[off]) << 16) | (u8(data[off + 1]) << 8) | u8(data[off + 2]);
    }
}
