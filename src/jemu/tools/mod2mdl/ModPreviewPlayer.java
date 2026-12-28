/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Pure Java MOD replay, extracted from JEMU AdfEditor, independent of emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.mod2mdl;

import java.util.Arrays;
import java.nio.charset.StandardCharsets;
/** Pure Java MOD replay, extracted from JEMU AdfEditor, independent of emulation. */
public final class ModPreviewPlayer {

    private static int readU16BE(byte[] data, int at) {
        return ((data[at] & 255) << 8) | (data[at + 1] & 255);
    }

    public static ModPlayer fromModule(ModConverter.Module m) {
        byte[] data = new byte[1084 + m.referencedPatterns * 1024 + m.sampleBytes];
        System.arraycopy(m.bytes, 0, data, 0, 20 + 30 * m.instruments);
        int originalOrder = 20 + 30 * m.instruments;
        System.arraycopy(m.bytes, originalOrder, data, 950, 130);
        data[1080] = 'M';
        data[1081] = '.';
        data[1082] = 'K';
        data[1083] = '.';
        System.arraycopy(m.bytes, m.header, data, 1084, m.referencedPatterns * 1024);
        System.arraycopy(
                m.bytes,
                m.header + m.patterns * 1024,
                data,
                1084 + m.referencedPatterns * 1024,
                m.sampleBytes);
        return new ModPlayer(data);
    }

    private static final double PAL_CIA = 7093789.36;
    private static final int[] PERIOD_TABLE = {
        1712, 1616, 1525, 1440, 1357, 1281, 1209, 1141, 1077, 1017, 961, 907,
        856, 808, 762, 720, 678, 640, 604, 570, 538, 508, 480, 453,
        428, 404, 381, 360, 339, 320, 302, 285, 269, 254, 240, 226,
        214, 202, 190, 180, 170, 160, 151, 143, 135, 127, 120, 113,
        107, 101, 95, 90, 85, 80, 75, 71, 67, 63, 60, 56
    };
    private static final int[][] FINETUNE_TABLE = buildFinetuneTable();

    private static int[][] buildFinetuneTable() {
        int[][] t = new int[16][60];
        for (int ft = 0; ft < 16; ft++) {
            int sign = 1;
            int val = ft < 8 ? ft : ft - 16;
            for (int n = 0; n < 60; n++) {
                double factor = Math.pow(2.0, sign * val / (12.0 * 8.0));
                t[ft][n] = Math.max(1, (int) Math.round(PERIOD_TABLE[n] / factor));
            }
        }
        return t;
    }

    private static int periodToNote(int period, int fineTune) {
        int best = 0, bestDiff = Integer.MAX_VALUE;
        int[] table =
                (fineTune >= 0 && fineTune < 16) ? FINETUNE_TABLE[fineTune] : FINETUNE_TABLE[0];
        for (int n = 0; n < 60; n++) {
            int diff = Math.abs(table[n] - period);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = n;
            }
        }
        return best;
    }

    public static class ModPlayer {
        String songName;
        int numChannels;
        int songLength, restartPos;
        int[] patternOrder = new int[128];
        int highestPattern;

        String[] sampleNames = new String[31];
        int[] sampleLen = new int[31], sampleFineTune = new int[31];
        int[] sampleVol = new int[31], sampleLoopStart = new int[31], sampleLoopLen = new int[31];
        byte[][] sampleData = new byte[31][];

        byte[][] patterns; // [pattern][row*channels*4]

        // Playback
        private volatile javax.sound.sampled.SourceDataLine audioLine;
        private Thread playThread;
        volatile boolean playing, paused;
        private volatile String playbackError;

        public String getError() {
            return playbackError;
        }

        private int bpm = 125, speed = 6;
        private volatile int curOrder, curRow, curTick;
        private int patBreakRow = -1, jumpOrder = -1;
        private int[] chBasePeriod = new int[8], chEffect = new int[8], chParam = new int[8];
        int[] chPeriod = new int[8], chSample = new int[8], chVol = new int[8];
        double[] chPos = new double[8];
        boolean[] chNoteOn = new boolean[8], chLooped = new boolean[8];
        int[] chFineTune = new int[8];
        private int[] chArpNotes = new int[8]; // arpeggio current note offset
        private int[] chArp0 = new int[8], chArp1 = new int[8]; // arpeggio params
        private int[] chPortaSpeed = new int[8], chPortaTarget = new int[8];
        private boolean[] chPortaActive = new boolean[8];
        private int[] chTonePortaNote = new int[8];
        private int[] chVibPos = new int[8], chVibSpeed = new int[8], chVibDepth = new int[8];
        private int[] chRetrigger = new int[8], chRetriggerCount = new int[8];

        public ModPlayer(byte[] data) {
            Arrays.fill(chVol, 64);
            parseMod(data);
        }

        public String getInfo() {
            return songName
                    + " | "
                    + numChannels
                    + "ch | "
                    + songLength
                    + " pos | "
                    + (highestPattern + 1)
                    + " pat";
        }

        private void parseMod(byte[] data) {
            if (data.length < 1084) throw new IllegalArgumentException("Too small for MOD");
            songName = readModString(data, 0, 20);

            for (int i = 0; i < 31; i++) {
                int off = 20 + i * 30;
                sampleNames[i] = readModString(data, off, 22);
                sampleLen[i] = readU16BE(data, off + 22) * 2;
                int ft = data[off + 24] & 0xFF;
                sampleFineTune[i] = ft & 15;
                sampleVol[i] = data[off + 25] & 0xFF;
                sampleLoopStart[i] = readU16BE(data, off + 26) * 2;
                sampleLoopLen[i] = readU16BE(data, off + 28) * 2;
            }

            songLength = data[950] & 0xFF;
            restartPos = data[951] & 0xFF;
            for (int i = 0; i < 128; i++) patternOrder[i] = data[952 + i] & 0xFF;
            highestPattern = 0;
            for (int i = 0; i < songLength; i++)
                highestPattern = Math.max(highestPattern, patternOrder[i]);

            String magic = new String(data, 1080, 4, StandardCharsets.ISO_8859_1);
            switch (magic) {
                case "6CHN":
                    numChannels = 6;
                    break;
                case "8CHN":
                case "FLT8":
                case "28CH":
                    numChannels = 8;
                    break;
                default:
                    numChannels = 4;
                    break;
            }

            // Parse patterns
            patterns = new byte[highestPattern + 1][];
            int dataOff = 1084;
            for (int p = 0; p <= highestPattern; p++) {
                int sz = 64 * numChannels * 4;
                patterns[p] = new byte[sz];
                System.arraycopy(data, dataOff, patterns[p], 0, sz);
                dataOff += sz;
            }

            // Read sample data
            for (int i = 0; i < 31; i++) {
                if (sampleLen[i] > 0 && dataOff + sampleLen[i] <= data.length) {
                    sampleData[i] = new byte[sampleLen[i]];
                    System.arraycopy(data, dataOff, sampleData[i], 0, sampleLen[i]);
                    dataOff += sampleLen[i];
                } else {
                    sampleData[i] = new byte[0];
                    dataOff += sampleLen[i];
                }
            }
        }

        private static String readModString(byte[] d, int off, int len) {
            int end = off;
            for (int i = off; i < off + len && i < d.length; i++) {
                if (d[i] == 0) break;
                end = i + 1;
            }
            return new String(d, off, end - off, StandardCharsets.ISO_8859_1).trim();
        }

        public void start() {
            if (playing) return;
            playing = true;
            paused = false;
            curOrder = 0;
            curRow = 0;
            curTick = 0;
            bpm = 125;
            speed = 6;
            Arrays.fill(chNoteOn, false);
            Arrays.fill(chPos, 0);
            Arrays.fill(chPortaActive, false);
            Arrays.fill(chVibPos, 0);
            Arrays.fill(chRetrigger, 0);
            patBreakRow = -1;

            try {
                javax.sound.sampled.AudioFormat fmt =
                        new javax.sound.sampled.AudioFormat(44100, 16, 2, true, false);
                audioLine = javax.sound.sampled.AudioSystem.getSourceDataLine(fmt);
                audioLine.open(fmt, 8820);
                audioLine.start();
            } catch (Exception e) {
                playing = false;
                return;
            }

            playThread =
                    new Thread(
                            () -> {
                                try {
                                    playLoop();
                                } catch (RuntimeException ex) {
                                    if (playing) playbackError = ex.toString();
                                } finally {
                                    playing = false;
                                }
                            },
                            "MOD preview");
            playThread.setDaemon(true);
            playThread.start();
        }

        public void stop() {
            playing = false;
            paused = false;
            if (playThread != null) {
                playThread.interrupt();
                playThread = null;
            }
            if (audioLine != null) {
                audioLine.close();
                audioLine = null;
            }
        }

        public void togglePause() {
            paused = !paused;
        }

        public boolean isPlaying() {
            return playing;
        }

        public boolean isPaused() {
            return paused;
        }

        public int getOrder() {
            return curOrder;
        }

        public int getRow() {
            return curRow;
        }

        private void playLoop() {
            while (playing) {
                if (paused) {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        break;
                    }
                    continue;
                }

                int spt = Math.max(1, (int) (44100.0 * 2.5 / bpm));
                short[] tickBuf = new short[spt * 2];

                for (int tick = 0; tick < speed; tick++) {
                    if (!playing) return;
                    curTick = tick;
                    if (tick == 0) processRow();
                    processTickEffects();

                    // Recalculate in case BPM changed
                    spt = Math.max(1, (int) (44100.0 * 2.5 / bpm));
                    if (tickBuf.length < spt * 2) tickBuf = new short[spt * 2];

                    mixBuffer(tickBuf, 0, spt);

                    // Write audio
                    byte[] out = new byte[spt * 4];
                    for (int i = 0; i < spt * 2; i++) {
                        out[i * 2] = (byte) (tickBuf[i] & 0xFF);
                        out[i * 2 + 1] = (byte) (tickBuf[i] >> 8);
                    }
                    javax.sound.sampled.SourceDataLine output = audioLine;
                    if (playing && output != null && output.isOpen())
                        output.write(out, 0, out.length);
                }

                // Advance row
                curRow++;
                if (jumpOrder >= 0) {
                    curOrder = jumpOrder;
                    curRow = patBreakRow >= 0 ? patBreakRow : 0;
                    jumpOrder = -1;
                    patBreakRow = -1;
                } else if (patBreakRow >= 0) {
                    curOrder++;
                    if (curOrder >= songLength) curOrder = 0;
                    curRow = patBreakRow;
                    patBreakRow = -1;
                }
                if (curRow >= 64) {
                    curRow = 0;
                    curOrder++;
                    if (curOrder >= songLength) curOrder = 0;
                }
            }
        }

        private void processRow() {
            int pat = (curOrder < songLength) ? patternOrder[curOrder] : 0;
            if (pat > highestPattern || patterns[pat] == null) return;
            byte[] p = patterns[pat];

            for (int ch = 0; ch < numChannels; ch++) {
                int off = (curRow * numChannels + ch) * 4;
                if (off + 3 >= p.length) continue;
                int smpHi = (p[off] & 0xF0) >> 4;
                int smpLo = p[off + 2] >> 4;
                int sample = (smpHi << 4) | (smpLo & 0xF);
                int period = ((p[off] & 0x0F) << 8) | (p[off + 1] & 0xFF);
                int effect = p[off + 2] & 0x0F;
                int param = p[off + 3] & 0xFF;
                chEffect[ch] = effect;
                chParam[ch] = param;
                chPeriod[ch] = chBasePeriod[ch];
                chPortaActive[ch] =
                        effect == 1 || effect == 2 || effect == 3 || effect == 5 || effect == 6;
                chArp0[ch] = chArp1[ch] = 0;

                // Set sample
                if (sample > 0) {
                    chSample[ch] = sample - 1;
                    chVol[ch] = Math.min(64, sampleVol[chSample[ch]]);
                    chFineTune[ch] = sampleFineTune[chSample[ch]];
                }

                // Set period (note)
                if (period > 0) {
                    chPortaActive[ch] = false;
                    int note = periodToNote(period, chFineTune[ch]);
                    if (effect == 3 || effect == 5) {
                        // Tone portamento - don't reset position, just set target
                        chPortaTarget[ch] = FINETUNE_TABLE[chFineTune[ch]][note];
                        chPortaActive[ch] = true;
                        chTonePortaNote[ch] = note;
                    } else {
                        chPeriod[ch] = FINETUNE_TABLE[chFineTune[ch]][note];
                        chNoteOn[ch] = true;
                        chPos[ch] = 0;
                        chLooped[ch] = false;
                    }
                    chArp0[ch] = 0;
                    chArp1[ch] = 0;
                    chArpNotes[ch] = 0;
                }

                // Process effects
                switch (effect) {
                    case 0x0: // Arpeggio
                        if (param != 0) {
                            chArp0[ch] = (param >> 4) & 0xF;
                            chArp1[ch] = param & 0xF;
                            chArpNotes[ch] = 0;
                        } else {
                            chArp0[ch] = 0;
                            chArp1[ch] = 0;
                        }
                        break;
                    case 0x1:
                        chPortaSpeed[ch] = -param;
                        chPortaTarget[ch] = 0;
                        chPortaActive[ch] = true;
                        break; // Porta up
                    case 0x2:
                        chPortaSpeed[ch] = param;
                        chPortaTarget[ch] = 0;
                        chPortaActive[ch] = true;
                        break; // Porta down
                    case 0x3: // Tone portamento
                        if (param > 0) chPortaSpeed[ch] = param;
                        chPortaActive[ch] = true;
                        break;
                    case 0x4: // Vibrato
                        if ((param >> 4) > 0) chVibSpeed[ch] = param >> 4;
                        if ((param & 0xF) > 0) chVibDepth[ch] = param & 0xF;
                        break;
                    case 0x9: // Sample offset
                        chPos[ch] = param * 256.0;
                        break;
                    case 0xB: // Position jump
                        jumpOrder = Math.min(param, songLength - 1);
                        break;
                    case 0xC: // Set volume
                        chVol[ch] = Math.min(64, param);
                        break;
                    case 0xD: // Pattern break
                        patBreakRow = ((param >> 4) * 10 + (param & 0xF));
                        break;
                    case 0xE:
                        switch (param >> 4) {
                            case 0x9:
                                chRetrigger[ch] = param & 0xF;
                                chRetriggerCount[ch] = 0;
                                break;
                            case 0xA:
                                chVol[ch] = Math.max(0, chVol[ch] + (param & 0xF));
                                break;
                            case 0xB:
                                chVol[ch] = Math.max(0, chVol[ch] - (param & 0xF));
                                break;
                            case 0xC:
                                chNoteOn[ch] = false;
                                break; // note cut
                            case 0xD:
                                if (curTick == 0) chNoteOn[ch] = true;
                                break; // note delay (simplified)
                        }
                        break;
                    case 0xF: // Set speed/BPM
                        if (param > 0 && param < 32) speed = param;
                        else if (param >= 32) bpm = param;
                        break;
                }
                chBasePeriod[ch] = chPeriod[ch];
            }
        }

        private void processTickEffects() {
            for (int ch = 0; ch < numChannels; ch++) {
                chPeriod[ch] = chBasePeriod[ch];
                // Portamento
                if (curTick > 0 && chPortaActive[ch] && chPortaSpeed[ch] != 0) {
                    if (chPortaTarget[ch] > 0) {
                        // Tone portamento
                        if (chPeriod[ch] > chPortaTarget[ch])
                            chPeriod[ch] =
                                    Math.max(
                                            chPortaTarget[ch],
                                            chPeriod[ch] - Math.abs(chPortaSpeed[ch]));
                        else if (chPeriod[ch] < chPortaTarget[ch])
                            chPeriod[ch] =
                                    Math.min(
                                            chPortaTarget[ch],
                                            chPeriod[ch] + Math.abs(chPortaSpeed[ch]));
                    } else {
                        chPeriod[ch] = Math.max(113, chPeriod[ch] + chPortaSpeed[ch]);
                    }
                }

                chBasePeriod[ch] = chPeriod[ch];
                if (curTick > 0 && (chEffect[ch] == 10 || chEffect[ch] == 5 || chEffect[ch] == 6)) {
                    int up = chParam[ch] >>> 4, down = chParam[ch] & 15;
                    chVol[ch] = Math.max(0, Math.min(64, chVol[ch] + (up > 0 ? up : -down)));
                }
                // Arpeggio
                if (chArp0[ch] > 0 || chArp1[ch] > 0) {
                    int baseNote = periodToNote(chPeriod[ch], chFineTune[ch]);
                    int[] table = FINETUNE_TABLE[chFineTune[ch]];
                    chArpNotes[ch] = curTick % 3;
                    int offset =
                            (chArpNotes[ch] == 0)
                                    ? 0
                                    : (chArpNotes[ch] == 1) ? chArp0[ch] : chArp1[ch];
                    int arpedNote = Math.min(59, baseNote + offset);
                    chPeriod[ch] = table[arpedNote];
                }

                // Vibrato
                if ((chEffect[ch] == 4 || chEffect[ch] == 6) && chVibDepth[ch] > 0) {
                    int vibVal =
                            (int) (Math.sin(chVibPos[ch] * Math.PI / 32.0) * chVibDepth[ch] * 2);
                    chPeriod[ch] = Math.max(113, chPeriod[ch] + vibVal);
                    chVibPos[ch] = (chVibPos[ch] + chVibSpeed[ch]) & 0x3F;
                }

                // Retrigger
                if (chRetrigger[ch] > 0) {
                    chRetriggerCount[ch]++;
                    if (chRetriggerCount[ch] >= chRetrigger[ch]) {
                        chPos[ch] = 0;
                        chRetriggerCount[ch] = 0;
                    }
                }
            }
        }

        private void mixBuffer(short[] buffer, int offset, int samples) {
            for (int i = 0; i < samples * 2; i++) buffer[offset + i] = 0;

            for (int ch = 0; ch < numChannels; ch++) {
                if (!chNoteOn[ch] || chPeriod[ch] <= 0 || chSample[ch] < 0 || chSample[ch] >= 31)
                    continue;
                byte[] sdata = sampleData[chSample[ch]];
                if (sdata == null || sdata.length == 0) continue;

                double step = (PAL_CIA / (2.0 * chPeriod[ch])) / 44100.0;
                int sLen = sampleLen[chSample[ch]];
                int lStart = sampleLoopStart[chSample[ch]];
                int lLen = sampleLoopLen[chSample[ch]];
                int vol = chVol[ch];
                boolean doLoop = lLen > 2;

                // Amiga hard-panning: ch 0,3 → L; ch 1,2 → R (extended for 6/8ch)
                boolean panLeft = (ch == 0 || ch == 3 || ch == 4 || ch == 7);
                boolean panRight = !panLeft;

                for (int i = 0; i < samples; i++) {
                    int idx = (int) chPos[ch];
                    if (idx < 0) idx = 0;

                    int end = chLooped[ch] ? lStart + lLen : sLen;
                    if (doLoop && idx >= end) {
                        idx = lStart + (idx - end) % lLen;
                        chLooped[ch] = true;
                        chPos[ch] = idx;
                    }

                    if ((!doLoop && idx >= sLen) || idx >= sdata.length) {
                        chNoteOn[ch] = false;
                        break;
                    }

                    // 8-bit signed sample: Java byte is already signed two's complement
                    // Range: -128..127, where 0 = silence
                    int sample = (int) sdata[idx];

                    // Scale to 16-bit with volume, leave headroom for mixing
                    // Max per channel: 127 * 64 = 8128; 4ch sum = 32512 < 32767
                    // For 8ch we divide by 2 to stay in range
                    int div = numChannels > 4 ? 2 : 1;
                    int val = sample * vol / div;

                    int bufL = offset + i * 2;
                    int bufR = bufL + 1;

                    if (panLeft) {
                        buffer[bufL] =
                                (short)
                                        Math.max(
                                                Short.MIN_VALUE,
                                                Math.min(Short.MAX_VALUE, buffer[bufL] + val));
                    }
                    if (panRight) {
                        buffer[bufR] =
                                (short)
                                        Math.max(
                                                Short.MIN_VALUE,
                                                Math.min(Short.MAX_VALUE, buffer[bufR] + val));
                    }

                    chPos[ch] += step;
                }
            }
        }
    }
}
