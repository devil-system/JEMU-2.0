package jemu.system.atari_st;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

public class STKeyboard extends MatrixKeyboard {

    protected static final int[][] KEY_MAP = {
        {KeyEvent.VK_ESCAPE,        0x01},
        {KeyEvent.VK_1,             0x02},
        {KeyEvent.VK_2,             0x03},
        {KeyEvent.VK_3,             0x04},
        {KeyEvent.VK_4,             0x05},
        {KeyEvent.VK_5,             0x06},
        {KeyEvent.VK_6,             0x07},
        {KeyEvent.VK_7,             0x08},
        {KeyEvent.VK_8,             0x09},
        {KeyEvent.VK_9,             0x0A},
        {KeyEvent.VK_0,             0x0B},
        {KeyEvent.VK_MINUS,         0x0C},
        {KeyEvent.VK_EQUALS,        0x0D},
        {KeyEvent.VK_BACK_SPACE,    0x0E},
        {KeyEvent.VK_TAB,           0x0F},
        {KeyEvent.VK_Q,             0x10},
        {KeyEvent.VK_W,             0x11},
        {KeyEvent.VK_E,             0x12},
        {KeyEvent.VK_R,             0x13},
        {KeyEvent.VK_T,             0x14},
        {KeyEvent.VK_Y,             0x15},
        {KeyEvent.VK_U,             0x16},
        {KeyEvent.VK_I,             0x17},
        {KeyEvent.VK_O,             0x18},
        {KeyEvent.VK_P,             0x19},
        {KeyEvent.VK_OPEN_BRACKET,  0x1A},
        {KeyEvent.VK_CLOSE_BRACKET, 0x1B},
        {KeyEvent.VK_ENTER,         0x1C},
        {KeyEvent.VK_CONTROL,       0x1D},
        {KeyEvent.VK_A,             0x1E},
        {KeyEvent.VK_S,             0x1F},
        {KeyEvent.VK_D,             0x20},
        {KeyEvent.VK_F,             0x21},
        {KeyEvent.VK_G,             0x22},
        {KeyEvent.VK_H,             0x23},
        {KeyEvent.VK_J,             0x24},
        {KeyEvent.VK_K,             0x25},
        {KeyEvent.VK_L,             0x26},
        {KeyEvent.VK_SEMICOLON,     0x27},
        {KeyEvent.VK_QUOTE,         0x28},
        {KeyEvent.VK_BACK_QUOTE,    0x29},
        {KeyEvent.VK_SHIFT,         0x2A},
        {KeyEvent.VK_BACK_SLASH,    0x2B},
        {KeyEvent.VK_Z,             0x2C},
        {KeyEvent.VK_X,             0x2D},
        {KeyEvent.VK_C,             0x2E},
        {KeyEvent.VK_V,             0x2F},
        {KeyEvent.VK_B,             0x30},
        {KeyEvent.VK_N,             0x31},
        {KeyEvent.VK_M,             0x32},
        {KeyEvent.VK_COMMA,         0x33},
        {KeyEvent.VK_PERIOD,        0x34},
        {KeyEvent.VK_SLASH,         0x35},
        {KeyEvent.VK_ALT,           0x38},
        {KeyEvent.VK_SPACE,         0x39},
        {KeyEvent.VK_CAPS_LOCK,     0x3A},
        {KeyEvent.VK_F1,            0x3B},
        {KeyEvent.VK_F2,            0x3C},
        {KeyEvent.VK_F3,            0x3D},
        {KeyEvent.VK_F4,            0x3E},
        {KeyEvent.VK_F5,            0x3F},
        {KeyEvent.VK_F6,            0x40},
        {KeyEvent.VK_F7,            0x41},
        {KeyEvent.VK_F8,            0x42},
        {KeyEvent.VK_F9,            0x43},
        {KeyEvent.VK_F10,           0x44},
        {KeyEvent.VK_HOME,          0x47},
        {KeyEvent.VK_UP,            0x48},
        {KeyEvent.VK_LEFT,          0x4B},
        {KeyEvent.VK_RIGHT,         0x4D},
        {KeyEvent.VK_DOWN,          0x50},
        {KeyEvent.VK_INSERT,        0x52},
        {KeyEvent.VK_DELETE,        0x53},
    };

    protected AtariST computer;

    protected int[] sendBuffer = new int[1024];
    protected int sendHead  = 0;
    protected int sendTail  = 0;
    protected int sendCount = 0;

    protected int  cycleCount  = 0;
    protected static final int ACIA_CYCLES = 20;

    protected int ikbdCmdBytesLeft = 0;
    protected int ikbdCmd          = -1;

    protected STMouse mouse;
    protected boolean aciaIrqActive = false;
    protected boolean outputPaused = false;

    public STKeyboard(AtariST computer) {
        super("ST Keyboard", 16, 8);
        this.computer = computer;
        mouse = new STMouse(this);
    }

    public STMouse getMouse() {
        return mouse;
    }

    public void connectACIAInterrupt() {
        STMemory mem = (STMemory) computer.getMemory();
        if (mem.ikbdAcia != null) {
            mem.ikbdAcia.setIRQListener(active -> updateACIAInterrupt());
        }
        if (mem.midiAcia != null) {
            mem.midiAcia.setIRQListener(active -> updateACIAInterrupt());
        }
    }

    protected void updateACIAInterrupt() {
        STMemory mem = (STMemory) computer.getMemory();
        boolean ikbdIrq = mem.ikbdAcia != null
                && (mem.ikbdAcia.readStatus() & ACIA6850.SR_IRQ) != 0;
        boolean midiIrq = mem.midiAcia != null
                && (mem.midiAcia.readStatus() & ACIA6850.SR_IRQ) != 0;
        boolean newIrq = ikbdIrq || midiIrq;

        if (newIrq != aciaIrqActive) {
            aciaIrqActive = newIrq;
            if (mem.mfp != null) {
                mem.mfp.setGPIPLine(4, !newIrq);
            }
        }
    }

    @Override
    public void reset() {
        super.reset();
        sendHead         = 0;
        sendTail         = 0;
        sendCount        = 0;
        cycleCount       = 0;
        ikbdCmdBytesLeft = 0;
        ikbdCmd          = -1;
        aciaIrqActive    = false;
        outputPaused     = false;

        if (mouse != null) mouse.reset();

        STMemory mem = (STMemory) computer.getMemory();
        if (mem != null && mem.mfp != null) {
            mem.mfp.setGPIPLine(4, true);
        }
    }

    /**
     * Wird jeden HBL aufgerufen (~15.625 kHz).
     *
     * WICHTIG: Keine rxFull-Prüfung! Die ACIA wird immer beschrieben.
     * Wenn TOS noch nicht gelesen hat, wird das alte Byte verworfen
     * (Overrun). Das entspricht dem Verhalten einer echten seriellen
     * Leitung. Sobald TOS die ACIA konfiguriert (controlReg & 0x80),
     * löst das bereits wartende Byte sofort einen IRQ aus.
     */
    public void processCycle() {
        if (mouse != null) mouse.tick();

        if (++cycleCount < ACIA_CYCLES) return;
        cycleCount = 0;

        STMemory mem = (STMemory) computer.getMemory();
        ACIA6850 acia = mem.ikbdAcia;
        if (acia == null) return;

        if (outputPaused || sendCount <= 0 || acia.isRxFull()) return;

        int code = sendBuffer[sendHead];
        sendHead = (sendHead + 1) & (sendBuffer.length - 1);
        sendCount--;

        acia.receiveData(code);
    }

    void queueMousePacket(int header, int dx, int dy) {
        if (outputPaused) return;
        queueSendByte(header);
        queueSendByte(dx & 0xFF);
        queueSendByte(dy & 0xFF);
    }

    public void receiveFromCPU(int data) {
        data &= 0xFF;

        if (ikbdCmdBytesLeft > 0) {
            handleCommandParameter(data);
            return;
        }

        STMemory mem = (STMemory) computer.getMemory();
        if (mem.ikbdAcia != null && mem.ikbdAcia.isRxFull()) {
            mem.ikbdAcia.clearReceive();
        }

        ikbdCmd = data;

        switch (data) {
            case 0x80:
                ikbdCmdBytesLeft = 1;
                break;
            case 0x07: ikbdCmdBytesLeft = 1; break;
            case 0x08:
                if (mouse != null) {
                    mouse.setEnabled(true);
                    mouse.setRelativeMode(true);
                }
                break;
            case 0x09:
                if (mouse != null) {
                    mouse.setEnabled(true);
                    mouse.setRelativeMode(false);
                }
                ikbdCmdBytesLeft = 4;
                break;
            case 0x0A: ikbdCmdBytesLeft = 2; break;
            case 0x0B: ikbdCmdBytesLeft = 2; break;
            case 0x0C: ikbdCmdBytesLeft = 2; break;
            case 0x0E: ikbdCmdBytesLeft = 5; break;
            case 0x0F: case 0x10: break;
            case 0x11:
                outputPaused = false;
                break;
            case 0x12:
                if (mouse != null) mouse.setEnabled(false);
                break;
            case 0x13:
                outputPaused = true;
                break;
            case 0x14: case 0x15: break;
            case 0x16: ikbdCmdBytesLeft = 1; break;
            case 0x17: ikbdCmdBytesLeft = 1; break;
            case 0x1A: break;
            case 0x1B: ikbdCmdBytesLeft = 6; break;
            case 0x1C:
                queueSendByte(0xFC);
                queueSendByte(0x00);
                queueSendByte(0x01);
                queueSendByte(0x01);
                queueSendByte(0x00);
                queueSendByte(0x00);
                queueSendByte(0x00);
                break;
            default: break;
        }
    }

    protected void handleCommandParameter(int data) {
        ikbdCmdBytesLeft--;
        if (ikbdCmd == 0x80 && ikbdCmdBytesLeft == 0) {
            outputPaused = false;
            if (mouse != null) {
                mouse.reset();
                mouse.setEnabled(true);
                mouse.setRelativeMode(true);
            }
            queueSendByte(0xF1);
        }
    }

    void queueSendByte(int value) {
        if (sendCount < sendBuffer.length) {
            sendBuffer[sendTail] = value & 0xFF;
            sendTail  = (sendTail + 1) & (sendBuffer.length - 1);
            sendCount++;
        }
    }

    @Override
    public void keyPressed(int keyCode) {
        int scancode = javaKeyToST(keyCode);
        if (scancode >= 0) {
            queueSendByte(scancode);
        }
    }

    @Override
    public void keyReleased(int keyCode) {
        int scancode = javaKeyToST(keyCode);
        if (scancode >= 0) {
            queueSendByte(scancode | 0x80);
        }
    }

    protected int javaKeyToST(int vkCode) {
        for (int[] mapping : KEY_MAP) {
            if (mapping[0] == vkCode) {
                return mapping[1];
            }
        }
        return -1;
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
    }
}