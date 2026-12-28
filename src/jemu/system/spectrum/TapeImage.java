/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Handles ZX Spectrum TAP tape image files.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.spectrum;

import java.util.*;

/**
 * Handles ZX Spectrum TAP tape image files. Provides tape loading/saving emulation.
 *
 * @author Richard Wilson
 */
public class TapeImage {

    protected List<TapeBlock> blocks = new ArrayList<TapeBlock>();
    protected int currentBlock = 0;
    protected String filename;

    /** Creates a new TapeImage from TAP file data */
    public TapeImage(String name, byte[] data) {
        this.filename = name;
        parseTAP(data);
    }

    /** Parse TAP file format */
    protected void parseTAP(byte[] data) {
        int offset = 0;

        while (offset + 2 <= data.length) {
            // Read block length (2 bytes, LSB first)
            int blockLength = (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
            offset += 2;

            if (blockLength == 0 || offset + blockLength > data.length) {
                break;
            }

            // Extract block data
            byte[] blockData = new byte[blockLength];
            System.arraycopy(data, offset, blockData, 0, blockLength);
            offset += blockLength;

            // Create and add block
            TapeBlock block = new TapeBlock(blockData);
            blocks.add(block);
        }

        System.out.println("Loaded TAP: " + filename + " with " + blocks.size() + " blocks");
        for (int i = 0; i < blocks.size(); i++) {
            System.out.println("  Block " + i + ": " + blocks.get(i));
        }
    }

    /** Get number of blocks in tape */
    public int getBlockCount() {
        return blocks.size();
    }

    /** Get block at index */
    public TapeBlock getBlock(int index) {
        if (index >= 0 && index < blocks.size()) {
            return blocks.get(index);
        }
        return null;
    }

    /** Get current block index */
    public int getCurrentBlockIndex() {
        return currentBlock;
    }

    /** Get current block */
    public TapeBlock getCurrentBlock() {
        return getBlock(currentBlock);
    }

    /** Move to next block */
    public boolean nextBlock() {
        if (currentBlock < blocks.size() - 1) {
            currentBlock++;
            return true;
        }
        return false;
    }

    /** Move to previous block */
    public boolean previousBlock() {
        if (currentBlock > 0) {
            currentBlock--;
            return true;
        }
        return false;
    }

    /** Rewind tape to beginning */
    public void rewind() {
        currentBlock = 0;
    }

    /** Set current block */
    public void setCurrentBlock(int index) {
        if (index >= 0 && index < blocks.size()) {
            currentBlock = index;
        }
    }

    /** Check if at end of tape */
    public boolean isAtEnd() {
        return currentBlock >= blocks.size();
    }

    /** Get filename */
    public String getFilename() {
        return filename;
    }

    /** Find next header block from current position */
    public TapeBlock findNextHeader() {
        for (int i = currentBlock; i < blocks.size(); i++) {
            TapeBlock block = blocks.get(i);
            if (block.isHeader()) {
                currentBlock = i;
                return block;
            }
        }
        return null;
    }

    /** Find header by filename */
    public TapeBlock findHeader(String name) {
        for (int i = 0; i < blocks.size(); i++) {
            TapeBlock block = blocks.get(i);
            if (block.isHeader() && name.equalsIgnoreCase(block.getFilename())) {
                currentBlock = i;
                return block;
            }
        }
        return null;
    }
}
