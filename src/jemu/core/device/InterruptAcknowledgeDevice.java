package jemu.core.device;

public interface InterruptAcknowledgeDevice {
    /**
     * Returns an interrupt vector number, or a negative value for autovector.
     */
    int acknowledgeInterrupt(int level);
}
