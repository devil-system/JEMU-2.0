/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Describes a computer/machine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

/**
 * Describes a computer/machine.
 *
 * @author Richard Wilson
 */
public class ComputerDescriptor {

    public String key, brand, name, className;
    public boolean shown;

    /** Creates a new instance of ComputerDescriptor */
    public ComputerDescriptor(
            String key, String brand, String name, String className, boolean shown) {
        this.key = key;
        this.brand = brand;
        this.name = name;
        this.className = className;
        this.shown = shown;
    }

    public String toString() {
        return name;
    }
}
