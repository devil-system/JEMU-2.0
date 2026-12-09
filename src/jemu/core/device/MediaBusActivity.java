package jemu.core.device;

import java.util.function.IntConsumer;

/** Optional read-only disk-image telemetry (bytes returned or submitted). Positive counts are reads, negative writes. */
public final class MediaBusActivity {
    public interface Source { MediaBusActivity getMediaBusActivity(); }
    private volatile IntConsumer[] observers=new IntConsumer[0];
    public synchronized void add(IntConsumer observer) {
        for(IntConsumer old:observers)if(old==observer)return;
        IntConsumer[] next=java.util.Arrays.copyOf(observers,observers.length+1);
        next[next.length-1]=observer;observers=next;
    }
    public synchronized void remove(IntConsumer observer) {
        java.util.List<IntConsumer> next=new java.util.ArrayList<IntConsumer>(java.util.Arrays.asList(observers));
        next.remove(observer);observers=next.toArray(new IntConsumer[next.size()]);
    }
    public void transfer(int count) {if(!BoardTelemetry.ENABLED)return;for(IntConsumer observer:observers)observer.accept(count);}
}
