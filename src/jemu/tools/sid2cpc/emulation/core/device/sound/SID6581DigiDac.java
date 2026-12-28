/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      DC transfer of the 6581 filter/mixer for the Mahoney sample DAC setup.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc.emulation.core.device.sound;

/**
 * DC transfer of the 6581 filter/mixer for the Mahoney sample DAC setup.
 *
 * <p>Generated with VICE's unmodified reSID Filter (Dag Lem): FC=$7ff, RES/FILT=$03, all three
 * pulse oscillators held high by TEST, ENV=$ff. Input to Filter.clock is (4095 - 0x380) * 255 on
 * each voice. After 100000 settling clocks, each MODE/VOL level is averaged over 1024 clocks. D418
 * only changes output switches/gain here, not the filter input. Values are signed 16-bit outputs,
 * BEFORE the external RC filter.
 *
 * <p>This is a restricted constant-input operating point, not a replacement for a dynamic filter.
 * Never use this table for other voice configurations or for an 8580. Source:
 * vice/src/resid/{voice.cc,filter.cc,filter.h}.
 */
final class SID6581DigiDac {
    private SID6581DigiDac() {}

    static int output(int modeVolume) {
        return LEVEL[modeVolume & 255];
    }

    static int output(int modeVolume, int e1, int e2, int e3) {
        if (e1 == 255 && e2 == 255 && e3 == 255) return output(modeVolume);
        return SID6581DigiEnvelope.output(modeVolume, e1, e2, e3);
    }

    private static final int[] LEVEL = {
        -8469, -7534, -6626, -5746, -4897, -4083, -3299, -2542, -1809, -1102, -419, 239, 872, 1483,
                2071, 2638,
        -8469, -8948, -9411, -9857, -10287, -10701, -11096, -11475, -11843, -12196, -12538, -12869,
                -13187, -13498, -13798, -14089,
        -8469, -7374, -6307, -5273, -4277, -3320, -2392, -1494, -627, 211, 1020, 1800, 2552, 3275,
                3970, 4638,
        -8469, -8699, -8922, -9137, -9345, -9547, -9741, -9930, -10112, -10289, -10459, -10623,
                -10784, -10938, -11087, -11234,
        -8469, -7643, -6840, -6064, -5313, -4591, -3902, -3237, -2594, -1973, -1374, -799, -241,
                294, 812, 1310,
        -8469, -8917, -9348, -9766, -10168, -10555, -10926, -11282, -11627, -11959, -12278, -12587,
                -12888, -13178, -13458, -13733,
        -8469, -7517, -6593, -5697, -4833, -4005, -3206, -2435, -1688, -968, -273, 396, 1043, 1665,
                2264, 2840,
        -8469, -8706, -8933, -9154, -9367, -9572, -9771, -9966, -10151, -10333, -10507, -10677,
                -10839, -10998, -11150, -11299,
        -8469, -8469, -8469, -8469, -8469, -8469, -8469, -8469, -8469, -8469, -8469, -8469, -8469,
                -8469, -8469, -8469,
        -8469, -10026, -11496, -12878, -14185, -15429, -16617, -17758, -18857, -19932, -20978,
                -21987, -22950, -23862, -24701, -25417,
        -8469, -8204, -7947, -7700, -7461, -7232, -7010, -6797, -6591, -6392, -6202, -6016, -5839,
                -5668, -5501, -5343,
        -8469, -9512, -10514, -11462, -12362, -13222, -14043, -14833, -15591, -16324, -17030,
                -17715, -18378, -19026, -19664, -20290,
        -8469, -8523, -8573, -8622, -8669, -8714, -8758, -8802, -8843, -8883, -8922, -8959, -8995,
                -9031, -9065, -9098,
        -8469, -9739, -10947, -12087, -13168, -14198, -15184, -16128, -17037, -17915, -18765,
                -19597, -20411, -21203, -21971, -22709,
        -8469, -8284, -8105, -7933, -7766, -7606, -7452, -7303, -7159, -7021, -6888, -6758, -6635,
                -6514, -6398, -6286,
        -8469, -9387, -10270, -11109, -11906, -12669, -13399, -14099, -14772, -15422, -16049,
                -16656, -17244, -17814, -18370, -18912
    };
}
