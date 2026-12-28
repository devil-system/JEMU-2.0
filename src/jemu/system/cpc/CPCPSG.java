/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CPC AY DAC curve from JavaCPC/JAMSI, integrated at the one-MHz chip clock.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.core.device.sound.*;
/** CPC AY DAC curve from JavaCPC/JAMSI, integrated at the one-MHz chip clock. */
public class CPCPSG extends AY_3_8910 {
    // Optional debugger telemetry; no listeners or allocations in normal use.
    private transient volatile java.util.function.IntConsumer[] boardObservers =
            new java.util.function.IntConsumer[0];

    public synchronized void addBoardObserver(java.util.function.IntConsumer observer) {
        for (java.util.function.IntConsumer old : boardObservers) if (old == observer) return;
        java.util.function.IntConsumer[] next =
                java.util.Arrays.copyOf(boardObservers, boardObservers.length + 1);
        next[next.length - 1] = observer;
        boardObservers = next;
    }

    public synchronized void removeBoardObserver(java.util.function.IntConsumer observer) {
        java.util.ArrayList<java.util.function.IntConsumer> next =
                new java.util.ArrayList<java.util.function.IntConsumer>();
        for (java.util.function.IntConsumer old : boardObservers)
            if (old != observer) next.add(old);
        boardObservers = next.toArray(new java.util.function.IntConsumer[next.size()]);
    }

    private void boardAccess(int register, boolean write) {
        if (!jemu.core.device.BoardTelemetry.ENABLED) return;
        // The base constructor may call an overridden method before field init.
        java.util.function.IntConsumer[] observers = boardObservers;
        if (observers == null) return;
        for (java.util.function.IntConsumer observer : observers)
            observer.accept((register & 15) | (write ? 256 : 0));
    }

    @Override
    public int readRegister(int register) {
        int value = super.readRegister(register);
        boardAccess(register, false);
        return value;
    }

    public static final double[] LOG_VOLUME_A = {
        0,
        0.291348135,
        0.377409018,
        0.405813687,
        0.599450675,
        0.741130694,
        1.12748913,
        2.08514534,
        2.36758984,
        4.09155413,
        5.64934768,
        6.96772717,
        8.8908217,
        10.8194095,
        12.9095903,
        15
    };
    private static final int[] DAC = new int[16];

    static {
        for (int i = 0; i < 16; i++) DAC[i] = (int) Math.round(LOG_VOLUME_A[i] / 15 * 32767);
    }

    private int a16, b16, c16, cycles;
    private long sumLeft, sumRight;
    private double previousLeft, previousRight, highLeft, highRight;

    public CPCPSG() {
        super();
        player.dispose();
        player = new JavaSound16();
        refreshOutput();
    }

    private void refreshOutput() {
        int mixer = regs[7];
        int a = (outputA | (mixer & 1)) & (outputNoise | ((mixer >>> 3) & 1)),
                b = (outputB | ((mixer >>> 1) & 1)) & (outputNoise | ((mixer >>> 4) & 1)),
                c = (outputC | ((mixer >>> 2) & 1)) & (outputNoise | ((mixer >>> 5) & 1));
        a16 = DAC[a * (envA ? volumeEnv : volumeA)];
        b16 = DAC[b * (envB ? volumeEnv : volumeB)];
        c16 = DAC[c * (envC ? volumeEnv : volumeC)];
        outA = (a16 + 128) / 256;
        outB = (b16 + 128) / 256;
        outC = (c16 + 128) / 256;
    }

    @Override
    public void setRegister(int register, int value) {
        super.setRegister(register, value);
        refreshOutput();
        boardAccess(register, true);
    }

    @Override
    public void cycle() {
        super.cycle();
        refreshOutput();
        sumLeft += a16 + b16;
        sumRight += b16 + c16;
        cycles++;
    }
    /** Time average prevents short DAC writes/tones vanishing between host samples. */
    public long sample16(int expansion, int tapeLeft, int tapeRight) {
        return sample16(expansion, tapeLeft, tapeRight, 0);
    }
    /** Speech has its own full-level input, independent of the legacy DAC mix. */
    public long sample16(int expansion, int tapeLeft, int tapeRight, int speech) {
        double left = cycles == 0 ? a16 + b16 : sumLeft / (double) cycles,
                right = cycles == 0 ? b16 + c16 : sumRight / (double) cycles;
        sumLeft = sumRight = 0;
        cycles = 0;
        if (expansion != Integer.MIN_VALUE) {
            left = left * .75 + expansion * .5;
            right = right * .75 + expansion * .5;
        }
        left += tapeLeft + speech;
        right += tapeRight + speech;
        highLeft = left - previousLeft + .999 * highLeft;
        highRight = right - previousRight + .999 * highRight;
        previousLeft = left;
        previousRight = right;
        int l = (int) Math.round(highLeft), r = (int) Math.round(highRight);
        return ((long) Math.max(-32768, Math.min(32767, l)) << 32)
                | (Math.max(-32768, Math.min(32767, r)) & 0xffffffffL);
    }

    @Override
    public void reset() {
        super.reset();
        a16 = b16 = c16 = cycles = 0;
        sumLeft = sumRight = 0;
        previousLeft = previousRight = highLeft = highRight = 0;
    }
}
