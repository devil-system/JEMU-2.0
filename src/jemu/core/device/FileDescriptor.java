/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Describes an emulator file, and provides optional instructions.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

/**
 * Describes an emulator file, and provides optional instructions.
 *
 * @author Richard Wilson
 */
public class FileDescriptor {

    public String description, filename, instructions;

    /** Creates a new instance of FileDescriptor */
    public FileDescriptor(String description, String filename, String instructions) {
        this.description = description;
        this.filename = filename;
        this.instructions = instructions;
    }

    public String toString() {
        return description;
    }
}
