package jemu.system.genesis;

import jemu.core.device.sound.YM2612;

final class GenesisYM2612 extends YM2612 {

    GenesisYM2612(int clockSpeed) {
        super(clockSpeed);
    }

    /**
     * Get left channel output as a signed 16-bit value.
     * The YM core produces a sum of up to 6 channels, each with 14-bit output.
     * outputLeft is clamped to -32768..32767.
     */
    int getSignedLeftOutput() {
        return outputLeft;
    }

    int getSignedRightOutput() {
        return outputRight;
    }
}