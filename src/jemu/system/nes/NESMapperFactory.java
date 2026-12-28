/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Mapper Factory hardware component for Nintendo Entertainment
 *               System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

import jemu.system.nes.mapper.*;

/** NES Mapper Factory */
public class NESMapperFactory {

    public static NESMapper createMapper(int mapperNumber, NES nes) throws Exception {
        switch (mapperNumber) {
            case 0:
                return new NESMapperNROM(nes);
            case 1:
                return new NESMapperMMC1(nes);
            case 2:
                return new NESMapperUxROM(nes);
            case 3:
                return new NESMapperCNROM(nes);
            case 4:
                return new NESMapperMMC3(nes);
            case 7:
                return new NESMapperAxROM(nes);
            case 9:
                return new NESMapperMMC2(nes);
            case 10:
                return new NESMapperMMC4(nes);
            case 11:
                return new NESMapperColorDreams(nes);
            case 34:
                return new NESMapperBNROM(nes);
            case 66:
                return new NESMapperGxROM(nes);
            case 69:
                return new NESMapperSunsoftFME7(nes);
            case 71:
                return new NESMapperCamerica(nes);
            case 78:
                return new NESMapperIrem(nes);
            case 79:
                return new NESMapperNINA(nes);
            case 87:
                return new NESMapperJaleco87(nes);
            case 128:
                return new NESMapper128(nes);
            case 140:
                return new NESMapperJaleco140(nes);
            case 180:
                return new NESMapper180(nes);
            case 184:
                return new NESMapperSunsoft184(nes);
            case 206:
                return new NESMapperNamco206(nes);
            case 211:
                return new NESMapper211(nes);
            default:
                throw new Exception(
                        "Unsupported mapper: "
                                + mapperNumber
                                + " ("
                                + getMapperName(mapperNumber)
                                + ")");
        }
    }

    public static String getMapperName(int mapperNumber) {
        switch (mapperNumber) {
            case 0:
                return "NROM";
            case 1:
                return "MMC1/SxROM";
            case 2:
                return "UxROM";
            case 3:
                return "CNROM";
            case 4:
                return "MMC3/TxROM";
            case 5:
                return "MMC5/ExROM";
            case 7:
                return "AxROM";
            case 9:
                return "MMC2/PxROM";
            case 10:
                return "MMC4/FxROM";
            case 11:
                return "Color Dreams";
            case 34:
                return "BNROM/NINA-001";
            case 66:
                return "GxROM/MxROM";
            case 69:
                return "Sunsoft FME-7";
            case 71:
                return "Camerica";
            case 78:
                return "Irem 74HC161/32";
            case 79:
                return "NINA-03/06";
            case 87:
                return "Jaleco/Konami";
            case 128:
                return "Jaleco JF-17";
            case 140:
                return "Jaleco JF-11/14";
            case 180:
                return "UNROM (reversed)";
            case 184:
                return "Sunsoft-1";
            case 206:
                return "Namco 108/DxROM";
            case 211:
                return "J.Y. Cmp Type C";
            default:
                return "Unknown";
        }
    }
}
