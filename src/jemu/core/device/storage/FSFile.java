/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared FS File emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage;

/**
 * A file on a FileSystem
 *
 * @author Richard Wilson
 */
public class FSFile {

    protected FileSystem fs;
    protected FSFile parent; // Parent Directory
    protected String name;
    protected int attributes;
    protected long size;
    protected long created;
    protected long modified;
}
