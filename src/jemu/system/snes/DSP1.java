/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      High-level implementation of the Nintendo DSP-1 command port.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

/**
 * High-level implementation of the Nintendo DSP-1 command port.
 *
 * <p>The DSP-1 is a small NEC uPD77C25 signal processor used by early SNES polygon and Mode 7
 * games. Its program ROM is not part of a cartridge; this class therefore implements the public
 * byte protocol and the DSP-1's fixed-point command set directly. Values are little-endian signed
 * 16-bit words and angular values cover a full turn in 65536 steps.
 */
final class DSP1 {
    private static final double ANGLE_TO_RAD = Math.PI / 32768.0;

    /*
     * A real DSP-1 contains this microprocessor and a 8 KiB program/data ROM.
     * Keep the former Java command implementation below as a fallback for an
     * installation without the legal firmware, but prefer the real core for
     * every cartridge that supplies a DSP port.
     */
    UPD77C25 core;

    private final int[] parameters = new int[7];
    private int command = -1;
    private int expectedWords;
    private int parameterBytes;
    private boolean rasterStreaming;
    private int rasterVs;
    private byte[] output = new byte[0];
    private int outputIndex;

    private final int[][] matrices = new int[3][9];

    // Mode 7 projection state established by command $02.
    private double eyeX, eyeY, eyeZ;
    private double centreX, centreY, centreZ;
    private double normalX, normalY, normalZ;
    private double horizontalX, horizontalY;
    private double verticalX, verticalY, verticalZ;
    private double screenDistance;
    private double sinZenith, cosZenith, sinAzimuth, cosAzimuth;
    private double rasterHeight;

    // Fixed-point projection state used by DSP1 commands $02/$0A/$0E.  The
    // original DSP works with a signed mantissa plus exponent; retaining that
    // representation avoids the horizon discontinuities of the old floating
    // point approximation.
    private int fpSinAas, fpCosAas, fpSinAzs, fpCosAzs;
    private int fpCentreX, fpCentreY, fpVOffset;
    private int fpVPlaneCoefficient, fpVPlaneExponent;
    private int fpSecAzsC1, fpSecAzsE1, fpSecAzsC2, fpSecAzsE2;

    DSP1(SNES snes, boolean dsp1B) {
        try {
            String firmware =
                    dsp1B
                            ? "system/snes/rom/DSP1 B (World) (Enhancement Chip).bin"
                            : "system/snes/rom/DSP1 (World) (Enhancement Chip).bin";
            core = new UPD77C25(snes.getRom(firmware), snes.isPAL());
            System.out.println("  DSP-1 " + (dsp1B ? "B" : "") + " firmware core loaded");
        } catch (RuntimeException ex) {
            core = null;
            System.err.println(
                    "DSP-1 firmware unavailable; using compatibility HLE: " + ex.getMessage());
        }
        reset();
    }

    void reset() {
        if (core != null) {
            core.reset();
        }
        command = -1;
        expectedWords = 0;
        parameterBytes = 0;
        rasterStreaming = false;
        rasterVs = 0;
        output = new byte[0];
        outputIndex = 0;
        for (int matrix = 0; matrix < matrices.length; matrix++) {
            for (int i = 0; i < 9; i++) {
                matrices[matrix][i] = (i % 4 == 0) ? 0x4000 : 0;
            }
        }
        eyeX = eyeY = eyeZ = 0.0;
        centreX = centreY = centreZ = 0.0;
        normalX = 0.0;
        normalY = 0.0;
        normalZ = 1.0;
        horizontalX = 1.0;
        horizontalY = 0.0;
        verticalX = 0.0;
        verticalY = 1.0;
        verticalZ = 0.0;
        screenDistance = 1.0;
        sinZenith = 0.0;
        cosZenith = 1.0;
        sinAzimuth = 0.0;
        cosAzimuth = 1.0;
        rasterHeight = 1.0;
        fpSinAas = fpSinAzs = 0;
        fpCosAas = fpCosAzs = 0x7FFF;
        fpCentreX = fpCentreY = fpVOffset = 0;
        fpVPlaneCoefficient = 0;
        fpVPlaneExponent = 0;
        fpSecAzsC1 = fpSecAzsC2 = 0x7FFF;
        fpSecAzsE1 = fpSecAzsE2 = 0;
    }

    int readData() {
        if (core != null) {
            return core.readData();
        }
        if (outputIndex >= output.length) {
            return 0x80;
        }
        int value = output[outputIndex++] & 0xFF;
        if (outputIndex == output.length && rasterStreaming) {
            produceRasterMatrix();
        }
        return value;
    }

    /**
     * DSP-1 status port ($70xx).
     *
     * <p>This is a high-level DSP-1 implementation: data is accepted and made available
     * synchronously. The compatible Snes9x DSP-1 front-end consequently exposes RQM as permanently
     * asserted ($80) on the status mirror. In particular, its transient 16-bit DR latch is not
     * visible to the SNES program. Mario Kart relies on this while interleaving its Mode-7 raster
     * stream with projection commands.
     */
    int readStatus() {
        if (core != null) {
            return core.readStatus();
        }
        return 0x80;
    }

    void writeData(int value) {
        if (core != null) {
            core.writeData(value);
            return;
        }
        value &= 0xFF;

        // Command $0A/$1A has a special, hardware-visible handshake: while
        // raster output is pending, a write to the data port acknowledges one
        // output byte instead of beginning a new command.  In particular, a
        // byte that happens to be $00 must not be interpreted as opcode $00.
        // This is required by Mario Kart's scan-line update loop.
        if (rasterStreaming && outputIndex < output.length) {
            outputIndex++;
            return;
        }

        // The CPU has either consumed or acknowledged the last raster result,
        // so a subsequent write begins a normal command transaction.
        if (rasterStreaming) rasterStreaming = false;

        // A new command aborts unread response bytes.  This is also how the
        // hardware's raster stream is advanced when software starts a new job.
        if (command < 0) {
            beginCommand(value);
            return;
        }

        int byteIndex = parameterBytes++;
        int word = byteIndex >> 1;
        if ((byteIndex & 1) == 0) {
            parameters[word] = value;
        } else {
            parameters[word] |= value << 8;
        }

        if (parameterBytes == expectedWords * 2) {
            execute();
            command = -1;
            expectedWords = 0;
            parameterBytes = 0;
        }
    }

    void tick(int masterCycles) {
        if (core != null) {
            core.tick(masterCycles);
        }
    }

    private void beginCommand(int value) {
        output = new byte[0];
        outputIndex = 0;
        // $80 is the documented command-stream reset marker, not opcode $00.
        if (value == 0x80) {
            command = -1;
            expectedWords = 0;
            parameterBytes = 0;
            return;
        }
        command = canonicalCommand(value);
        expectedWords = parameterCount(command);
        parameterBytes = 0;
        if (expectedWords == 0) {
            command = -1;
        }
    }

    private static int canonicalCommand(int value) {
        switch (value & 0x3F) {
            case 0x30:
                return 0x10;
            case 0x24:
                return 0x04;
            case 0x2C:
                return 0x0C;
            case 0x3C:
                return 0x1C;
            case 0x12:
            case 0x22:
            case 0x32:
                return 0x02;
            case 0x1A:
            case 0x2A:
            case 0x3A:
                return 0x0A;
            case 0x16:
            case 0x26:
            case 0x36:
                return 0x06;
            case 0x1E:
            case 0x2E:
            case 0x3E:
                return 0x0E;
            case 0x31:
            case 0x35:
            case 0x05:
                return 0x01;
            case 0x15:
                return 0x11;
            case 0x25:
                return 0x21;
            case 0x09:
            case 0x39:
            case 0x3D:
                return 0x0D;
            case 0x19:
                return 0x1D;
            case 0x29:
                return 0x2D;
            case 0x33:
                return 0x03;
            case 0x3B:
                return 0x0B;
            case 0x34:
                return 0x14;
            case 0x27:
                return 0x2F;
            case 0x07:
                return 0x0F;
            default:
                return value & 0x3F;
        }
    }

    private static int parameterCount(int command) {
        switch (command) {
            case 0x00:
            case 0x20:
            case 0x10:
            case 0x04:
            case 0x0C:
            case 0x0E:
                return 2;
            case 0x08:
            case 0x28:
            case 0x06:
            case 0x0D:
            case 0x1D:
            case 0x2D:
            case 0x03:
            case 0x13:
            case 0x23:
            case 0x0B:
            case 0x1B:
            case 0x2B:
                return 3;
            case 0x18:
            case 0x38:
            case 0x01:
            case 0x11:
            case 0x21:
                return 4;
            case 0x1C:
            case 0x14:
                return 6;
            case 0x02:
                return 7;
            case 0x0A:
            case 0x0F:
            case 0x2F:
                return 1;
            default:
                return 0;
        }
    }

    private void execute() {
        switch (command) {
            case 0x00:
                setOutput(mul(s(0), s(1)));
                break;
            case 0x20:
                setOutput(word(mul(s(0), s(1)) + 1));
                break;
            case 0x10:
                executeInverse();
                break;
            case 0x04:
                setOutput(mul(sin(s(0)), u(1)), mul(cos(s(0)), u(1)));
                break;
            case 0x08:
                {
                    long lengthSquaredTwice =
                            2L * (long) s(0) * s(0)
                                    + 2L * (long) s(1) * s(1)
                                    + 2L * (long) s(2) * s(2);
                    setOutput((int) lengthSquaredTwice, (int) (lengthSquaredTwice >>> 16));
                    break;
                }
            case 0x18:
                executeRange(false);
                break;
            case 0x38:
                executeRange(true);
                break;
            case 0x28:
                setOutput(
                        word(
                                (int)
                                        Math.round(
                                                Math.sqrt(
                                                        (double) s(0) * s(0)
                                                                + (double) s(1) * s(1)
                                                                + (double) s(2) * s(2)))));
                break;
            case 0x0C:
                executeRotate2D();
                break;
            case 0x1C:
                executeRotate3D();
                break;
            case 0x02:
                configureProjection();
                break;
            case 0x0A:
                beginRasterStream();
                break;
            case 0x06:
                executeProject();
                break;
            case 0x0E:
                executeTarget();
                break;
            case 0x01:
                setMatrix(0);
                break;
            case 0x11:
                setMatrix(1);
                break;
            case 0x21:
                setMatrix(2);
                break;
            case 0x0D:
                transformByMatrix(0, false);
                break;
            case 0x1D:
                transformByMatrix(1, false);
                break;
            case 0x2D:
                transformByMatrix(2, false);
                break;
            case 0x03:
                transformByMatrix(0, true);
                break;
            case 0x13:
                transformByMatrix(1, true);
                break;
            case 0x23:
                transformByMatrix(2, true);
                break;
            case 0x0B:
                dotMatrix(0);
                break;
            case 0x1B:
                dotMatrix(1);
                break;
            case 0x2B:
                dotMatrix(2);
                break;
            case 0x14:
                executeRotateAngles();
                break;
            case 0x0F:
                setOutput(0);
                break;
            case 0x2F:
                setOutput(0x0100);
                break;
            default:
                break;
        }
    }

    private void executeInverse() {
        int coefficient = s(0);
        int exponent = s(1);
        if (coefficient == 0) {
            setOutput(0x7FFF, 0x002F);
            return;
        }
        double reciprocal = 32768.0 / coefficient * Math.pow(2.0, -exponent);
        int outputExponent = 0;
        while (Math.abs(reciprocal) > 32767.0 && outputExponent < 31) {
            reciprocal *= 0.5;
            outputExponent++;
        }
        while (Math.abs(reciprocal) < 16384.0 && outputExponent > -31) {
            reciprocal *= 2.0;
            outputExponent--;
        }
        setOutput(word((int) Math.round(reciprocal)), outputExponent);
    }

    private void executeRange(boolean rounded) {
        long delta =
                (long) s(0) * s(0) + (long) s(1) * s(1) + (long) s(2) * s(2) - (long) s(3) * s(3);
        int result = word((int) (delta >> 15));
        setOutput(rounded ? word(result + 1) : result);
    }

    private void executeRotate2D() {
        int angle = s(0), x = s(1), y = s(2);
        setOutput(
                word(mul(y, sin(angle)) + mul(x, cos(angle))),
                word(mul(y, cos(angle)) - mul(x, sin(angle))));
    }

    private void configureProjection() {
        int focusX = s(0), focusY = s(1), focusZ = s(2);
        int focalOffset = s(3), lens = s(4);
        int azimuth = s(5), zenith = s(6);
        sinAzimuth = qToDouble(sin(azimuth));
        cosAzimuth = qToDouble(cos(azimuth));
        sinZenith = qToDouble(sin(zenith));
        cosZenith = qToDouble(cos(zenith));

        normalX = -sinZenith * sinAzimuth;
        normalY = sinZenith * cosAzimuth;
        normalZ = cosZenith;
        centreX = focusX + focalOffset * normalX;
        centreY = focusY + focalOffset * normalY;
        centreZ = focusZ + focalOffset * normalZ;
        eyeX = centreX - lens * normalX;
        eyeY = centreY - lens * normalY;
        eyeZ = centreZ - lens * normalZ;
        horizontalX = cosAzimuth;
        horizontalY = sinAzimuth;
        verticalX = -cosZenith * sinAzimuth;
        verticalY = cosZenith * cosAzimuth;
        verticalZ = -sinZenith;
        screenDistance = Math.max(1.0, Math.abs(lens));
        rasterHeight = Math.max(1.0, Math.abs(centreZ));

        // The parameter command does not return the physical focal point.
        // It moves the raster's imaginary centre onto the ground plane and
        // returns the vertical position at which that centre crosses the
        // screen.  The previous implementation used the reciprocal ratio
        // (tan instead of cot), producing a displacement of roughly eleven
        // times the hardware value for Mario Kart's normal camera angle.
        if (Math.abs(cosZenith) > 1.0e-6) {
            double groundCentreShift = centreZ * sinZenith / cosZenith;
            centreX += groundCentreShift * sinAzimuth;
            centreY -= groundCentreShift * cosAzimuth;
        }
        configureProjectionFixed();
    }

    /** Direct translation of the fixed-point state setup in DSP1_Parameter. */
    private void configureProjectionFixed() {
        int fx = s(0), fy = s(1), fz = s(2), lfe = s(3), les = s(4);
        int azimuth = s(5), zenith = s(6);
        fpSinAas = sin(azimuth);
        fpCosAas = cos(azimuth);
        fpSinAzs = sin(zenith);
        fpCosAzs = cos(zenith);
        int nx = mul(fpSinAzs, -fpSinAas);
        int ny = mul(fpSinAzs, fpCosAas);
        int nz = mul(fpCosAzs, 0x7FFF);
        int centreX = word(fx + mul(lfe, nx));
        int centreY = word(fy + mul(lfe, ny));
        int centreZ = word(fz + mul(lfe, nz));

        long vplane = normalizeFixed(centreZ, 0);
        fpVPlaneCoefficient = fixedCoefficient(vplane);
        fpVPlaneExponent = fixedExponent(vplane);

        // The hardware clips the zenith before calculating its secant.
        final int[] maxZenith = {
            0x38B4, 0x38B7, 0x38BA, 0x38BE, 0x38C0, 0x38C4, 0x38C7, 0x38CA, 0x38CE, 0x38D0, 0x38D4,
            0x38D7, 0x38DA, 0x38DD, 0x38E0, 0x38E4
        };
        int maxIndex = Math.max(0, Math.min(15, -fpVPlaneExponent));
        int clippedZenith = zenith;
        int max = maxZenith[maxIndex];
        if (clippedZenith < 0) clippedZenith = Math.max(clippedZenith, -max + 1);
        else clippedZenith = Math.min(clippedZenith, max);
        int clippedSin = sin(clippedZenith);
        int clippedCos = cos(clippedZenith);

        long sec1 = inverseFixed(clippedCos, 0);
        fpSecAzsC1 = fixedCoefficient(sec1);
        fpSecAzsE1 = fixedExponent(sec1);
        long shift = normalizeFixed(mul(fpVPlaneCoefficient, fpSecAzsC1), fpVPlaneExponent);
        int shiftCoefficient =
                truncateFixed(fixedCoefficient(shift), fixedExponent(shift) + fpSecAzsE1);
        shiftCoefficient = mul(shiftCoefficient, clippedSin);
        fpCentreX = word(centreX + mul(shiftCoefficient, fpSinAas));
        fpCentreY = word(centreY - mul(shiftCoefficient, fpCosAas));

        fpVOffset = mul(les, clippedCos);
        long secSin = inverseFixed(clippedSin, 0);
        long vva = normalizeFixed(mul(fpVOffset, fixedCoefficient(secSin)), fpVPlaneExponent);
        int vvaCoefficient = fixedCoefficient(vva);
        int vvaExponent = fixedExponent(vva) + fixedExponent(secSin);
        int outputVva = truncateFixed(-vvaCoefficient, vvaExponent);

        long sec2 = inverseFixed(clippedCos, 0);
        fpSecAzsC2 = fixedCoefficient(sec2);
        fpSecAzsE2 = fixedExponent(sec2);
        setOutput(0, outputVva, fpCentreX, fpCentreY);
    }

    private void beginRasterStream() {
        rasterVs = s(0);
        rasterStreaming = true;
        produceRasterMatrix();
    }

    private void produceRasterMatrix() {
        // Exact mantissa/exponent path of DSP1_Raster.
        long inverse = inverseFixed(word(mul(rasterVs, fpSinAzs) + fpVOffset), 7);
        int coefficient = fixedCoefficient(inverse);
        int exponent = fixedExponent(inverse) + fpVPlaneExponent;
        int c1 = mul(coefficient, fpVPlaneCoefficient);
        int e1 = exponent + fpSecAzsE2;

        long horizontal = normalizeFixed(c1, exponent);
        int hScale = truncateFixed(fixedCoefficient(horizontal), fixedExponent(horizontal));
        int a = mul(hScale, fpCosAas);
        int c = mul(hScale, fpSinAas);

        long vertical = normalizeFixed(mul(c1, fpSecAzsC2), e1);
        int vScale = truncateFixed(fixedCoefficient(vertical), fixedExponent(vertical));
        int b = mul(vScale, -fpSinAas);
        int d = mul(vScale, fpCosAas);
        setOutput(a, b, c, d);
        rasterVs = word(rasterVs + 1);
        return;

        /*
        // The DSP raster matrix is in 8.8-style screen units. VS first
        // contributes in the native coordinate scale; the final reciprocal
        // conversion supplies the factor of 256.
        double denominator = screenDistance * cosZenith + rasterVs * sinZenith;
        if (Math.abs(denominator) < 1.0) {
            denominator = denominator < 0.0 ? -1.0 : 1.0;
        }
        double scale = 256.0 * centreZ / denominator;
        double verticalScale = Math.abs(cosZenith) < 1.0e-6
                ? scale : scale / cosZenith;
        // DSP1_Truncate saturates a perspective value that no longer fits in
        // the 16-bit output register.  Java's narrowing conversion wraps
        // instead, which turns a line close to the horizon into a seemingly
        // unrelated Mode-7 matrix and makes Mario Kart's road flicker.
        setOutput(clampedWord(scale * horizontalX),
                clampedWord(-verticalScale * sinAzimuth),
                clampedWord(scale * sinAzimuth),
                clampedWord(verticalScale * cosAzimuth));
        rasterVs = word(rasterVs + 1);
        */
    }

    private void executeProject() {
        double dx = s(0) - eyeX, dy = s(1) - eyeY, dz = s(2) - eyeZ;
        // DSP1_Project measures the perspective denominator from the
        // projection plane, not simply along the eye-to-point axis.  In the
        // hardware algorithm this is ``LES - (P . N)`` (C10/C2 in the DSP-1
        // microcode).  Using P.N here projects the Mode-7 ground but sends
        // all dynamic objects to invalid H/V/M values in Mario Kart.
        double denominator = screenDistance - (dx * normalX + dy * normalY + dz * normalZ);
        if (Math.abs(denominator) < 1.0) {
            denominator = denominator < 0.0 ? -1.0 : 1.0;
        }
        double factor = screenDistance / denominator;
        double hValue = (dx * horizontalX + dy * horizontalY) * factor;
        double vValue = (dx * verticalX + dy * verticalY + dz * verticalZ) * factor;
        double mValue = factor * 256.0;
        int h = clampedWord(hValue);
        int v = clampedWord(vValue);
        int m = clampedWord(mValue);
        setOutput(h, v, m);
    }

    private void executeTarget() {
        double h = s(0) * 256.0, v = s(1) * 256.0;
        double denominator = screenDistance * cosZenith + (s(1) * sinZenith);
        if (Math.abs(denominator) < 1.0) denominator = denominator < 0.0 ? -1.0 : 1.0;
        double scale = rasterHeight / denominator;
        double x = centreX + scale * (h * horizontalX + v * verticalX);
        double y = centreY + scale * (h * horizontalY + v * verticalY);
        setOutput(word((int) Math.round(x)), word((int) Math.round(y)));
    }

    private void setMatrix(int index) {
        int scale = s(0) >> 1;
        int sz = sin(s(1)), cz = cos(s(1));
        int sy = sin(s(2)), cy = cos(s(2));
        int sx = sin(s(3)), cx = cos(s(3));
        int[] m = matrices[index];
        m[0] = mul(mul(scale, cz), cy);
        m[1] = -mul(mul(scale, sz), cy);
        m[2] = mul(scale, sy);
        m[3] = word(mul(mul(scale, sz), cx) + mul(mul(mul(scale, cz), sx), sy));
        m[4] = word(mul(mul(scale, cz), cx) - mul(mul(mul(scale, sz), sx), sy));
        m[5] = -mul(mul(scale, sx), cy);
        m[6] = word(mul(mul(scale, sz), sx) - mul(mul(mul(scale, cz), cx), sy));
        m[7] = word(mul(mul(scale, cz), sx) + mul(mul(mul(scale, sz), cx), sy));
        m[8] = mul(mul(scale, cx), cy);
    }

    private void transformByMatrix(int index, boolean transpose) {
        int[] m = matrices[index];
        int x = s(0), y = s(1), z = s(2);
        if (transpose) {
            setOutput(
                    word(mul(x, m[0]) + mul(y, m[3]) + mul(z, m[6])),
                    word(mul(x, m[1]) + mul(y, m[4]) + mul(z, m[7])),
                    word(mul(x, m[2]) + mul(y, m[5]) + mul(z, m[8])));
        } else {
            setOutput(
                    word(mul(x, m[0]) + mul(y, m[1]) + mul(z, m[2])),
                    word(mul(x, m[3]) + mul(y, m[4]) + mul(z, m[5])),
                    word(mul(x, m[6]) + mul(y, m[7]) + mul(z, m[8])));
        }
    }

    private void dotMatrix(int index) {
        int[] m = matrices[index];
        setOutput(word(mul(s(0), m[0]) + mul(s(1), m[1]) + mul(s(2), m[2])));
    }

    private void executeRotate3D() {
        int zAngle = s(0), yAngle = s(1), xAngle = s(2);
        int x = s(3), y = s(4), z = s(5);
        int x1 = word(mul(y, sin(zAngle)) + mul(x, cos(zAngle)));
        int y1 = word(mul(y, cos(zAngle)) - mul(x, sin(zAngle)));
        int z1 = word(mul(x1, sin(yAngle)) + mul(z, cos(yAngle)));
        int x2 = word(mul(x1, cos(yAngle)) - mul(z, sin(yAngle)));
        int y2 = word(mul(z1, sin(xAngle)) + mul(y1, cos(xAngle)));
        int z2 = word(mul(z1, cos(xAngle)) - mul(y1, sin(xAngle)));
        setOutput(x2, y2, z2);
    }

    private void executeRotateAngles() {
        double x = s(1) * ANGLE_TO_RAD;
        double y = s(2) * ANGLE_TO_RAD;
        double u = s(3) / 32768.0, f = s(4) / 32768.0, l = s(5) / 32768.0;
        double safeCosX = Math.abs(Math.cos(x)) < 1.0e-6 ? 1.0e-6 : Math.cos(x);
        int zOut =
                word(
                        (int)
                                Math.round(
                                        s(0)
                                                + Math.atan2(
                                                                u * Math.cos(y) - f * Math.sin(y),
                                                                safeCosX)
                                                        / ANGLE_TO_RAD));
        int xOut = word((int) Math.round(s(1) + (u * Math.sin(y) + f * Math.cos(y)) * 32768.0));
        int yOut =
                word(
                        (int)
                                Math.round(
                                        s(2)
                                                + l
                                                - Math.tan(x)
                                                        * (u * Math.cos(y) + f * Math.sin(y))
                                                        * 32768.0));
        setOutput(zOut, xOut, yOut);
    }

    private int s(int index) {
        return (short) parameters[index];
    }

    private int u(int index) {
        return parameters[index] & 0xFFFF;
    }

    private static int word(int value) {
        return (short) value;
    }

    private static long packFixed(int coefficient, int exponent) {
        return ((long) exponent << 32) | (coefficient & 0xFFFFL);
    }

    private static int fixedCoefficient(long value) {
        return (short) value;
    }

    private static int fixedExponent(long value) {
        return (int) (value >> 32);
    }

    // Matches DSP1_Normalize for the signed 16-bit intermediate values used
    // by the projection/raster microcode. A represented number is retained as
    // a normalised mantissa together with its binary exponent.
    private static long normalizeFixed(int value, int exponent) {
        int shifts;
        if (value == 0) shifts = 15;
        else if (value < 0) shifts = Integer.numberOfLeadingZeros(~value) - 17;
        else shifts = Integer.numberOfLeadingZeros(value) - 17;
        if (shifts < 0) shifts = 0;
        int coefficient = shifts == 0 ? value : word(value << shifts);
        return packFixed(coefficient, exponent - shifts);
    }

    // DSP1_Inverse's normalised output. The DSP's table/Newton iteration is
    // an implementation detail; this calculates the same mantissa/exponent
    // representation without the approximation table.
    private static long inverseFixed(int coefficient, int exponent) {
        if (coefficient == 0) return packFixed(0x7FFF, 0x002F);
        double value = coefficient / 32768.0 * Math.scalb(1.0, exponent);
        double inverse = 1.0 / value;
        int outExponent = (int) Math.ceil(Math.log(Math.abs(inverse)) / Math.log(2.0));
        double mantissa = inverse / Math.scalb(1.0, outExponent);
        int outCoefficient = clampedWord(mantissa * 32768.0);
        return packFixed(outCoefficient, outExponent);
    }

    private static int truncateFixed(int coefficient, int exponent) {
        if (exponent > 0) return coefficient < 0 ? -32767 : coefficient > 0 ? 32767 : 0;
        if (exponent == 0) return coefficient;
        int shift = -exponent;
        if (shift >= 15) return coefficient < 0 ? -1 : 0;
        return (int) (((long) coefficient * (1 << (15 - shift))) >> 15);
    }

    private static int clampedWord(double value) {
        if (value >= 32767.0) return 32767;
        if (value <= -32767.0) return -32767;
        return (int) Math.round(value);
    }

    private static int mul(int a, int b) {
        return (int) (((long) a * b) >> 15);
    }

    private static int sin(int angle) {
        return q15(Math.sin((short) angle * ANGLE_TO_RAD));
    }

    private static int cos(int angle) {
        return q15(Math.cos((short) angle * ANGLE_TO_RAD));
    }

    private static int q15(double value) {
        return (int) Math.max(-32768, Math.min(32767, Math.round(value * 32768.0)));
    }

    private static double qToDouble(int value) {
        return value / 32768.0;
    }

    private void setOutput(int... words) {
        output = new byte[words.length * 2];
        for (int i = 0; i < words.length; i++) {
            output[i * 2] = (byte) words[i];
            output[i * 2 + 1] = (byte) (words[i] >>> 8);
        }
        outputIndex = 0;
    }
}
