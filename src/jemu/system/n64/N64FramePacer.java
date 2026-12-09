package jemu.system.n64;

/** Monotonic emulated-cycle clock, independent of JavaSound queue progress. */
final class N64FramePacer {
    private long epochCycles,epochNanos;
    private boolean initialized;
    void reset(long cycles,long now){epochCycles=cycles;epochNanos=now;initialized=true;}
    long remaining(long cycles,long now){
        if(!initialized)reset(cycles,now);
        long delta=cycles-epochCycles;
        // Split the multiplication to remain safe during long sessions.
        long nanos=delta/R4300i.CLOCK*1000000000L+delta%R4300i.CLOCK*1000000000L/R4300i.CLOCK;
        long remaining=epochNanos+nanos-now;
        if(remaining < -100000000L){reset(cycles,now);return -100000000L;}
        return remaining;
    }
}
