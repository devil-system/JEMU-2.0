/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Adapter to access LR35902 CPU internals for save state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import jemu.core.cpu.LR35902;
import jemu.core.cpu.Processor;

/**
 * Adapter to access LR35902 CPU internals for save state. Wraps the CPU instance and delegates to
 * existing getters/setters.
 */
public class LR35902Accessor {

    private final LR35902 cpu;

    public LR35902Accessor(Processor proc) {
        this.cpu = (LR35902) proc;
    }

    public int getA() {
        return cpu.getA();
    }

    public int getF() {
        return cpu.getF();
    }

    public int getB() {
        return cpu.getB();
    }

    public int getC() {
        return cpu.getC();
    }

    public int getD() {
        return cpu.getD();
    }

    public int getE() {
        return cpu.getE();
    }

    public int getH() {
        return cpu.getH();
    }

    public int getL() {
        return cpu.getL();
    }

    public int getSP() {
        return cpu.getSP();
    }

    public int getPC() {
        return cpu.getPC();
    }

    public void setA(int v) {
        cpu.setA(v);
    }

    public void setF(int v) {
        cpu.setF(v);
    }

    public void setB(int v) {
        cpu.setB(v);
    }

    public void setC(int v) {
        cpu.setC(v);
    }

    public void setD(int v) {
        cpu.setD(v);
    }

    public void setE(int v) {
        cpu.setE(v);
    }

    public void setH(int v) {
        cpu.setH(v);
    }

    public void setL(int v) {
        cpu.setL(v);
    }

    public void setSP(int v) {
        cpu.setSP(v);
    }

    public void setPC(int v) {
        cpu.setPC(v);
    }

    public boolean isIME() {
        return cpu.isIME();
    }

    public void setIME(boolean v) {
        cpu.setIME(v);
    }

    public boolean isHalted() {
        return cpu.isHalted();
    }

    public void setHalted(boolean v) {
        cpu.setHalted(v);
    }

    public boolean getHaltBug() {
        return cpu.getHaltBug();
    }

    public void setHaltBug(boolean v) {
        cpu.setHaltBug(v);
    }

    public int getPendingIME() {
        return cpu.getPendingIME();
    }

    public void setPendingIME(int v) {
        cpu.setPendingIME(v);
    }

    public boolean isDoubleSpeed() {
        return cpu.isDoubleSpeed();
    }

    public void setDoubleSpeed(boolean v) {
        cpu.setDoubleSpeed(v);
    }

    public void setClock(int clock) {
        cpu.setClock(clock);
    }
}
