/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package jemu.core.cpu;

/**
 *
 * @author Markus
 */

/**
 * Z80 CPU extension handler interface.
 * The Z80 calls this when it encounters an ED FE sequence (custom hook opcode).
 */
public interface CpuExtensionHandler {
    /**
     * Handle a CPU extension at the given PC.
     * @param pc the address of the ED byte
     * @return true if handled (Z80 should skip past the hook and execute the 
     *         following C9/RET), false if not handled (execute normally)
     */
    boolean handleCpuExtension(int pc);
}