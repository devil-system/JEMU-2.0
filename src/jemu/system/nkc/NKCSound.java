package jemu.system.nkc;
import jemu.core.device.sound.*;
/** Optional NKC SOUND board, AY-3-8910/12 at 2 MHz. */
final class NKCSound extends AY_3_8910 {
 private long sum;private int count;private double last,filtered;
 NKCSound(){super(new JavaSound16());setClockSpeed(2000000);}
 @Override public void reset(){super.reset();sum=0;count=0;last=filtered=0;}
 @Override public void cycle(){super.cycle();sum+=outA+outB+outC;count++;}
 void sample(boolean enabled){double value=enabled&&count>0?sum*90.0/count:0;filtered=value-last+.995*filtered;last=value;sum=0;count=0;if(!java.awt.GraphicsEnvironment.isHeadless()){int s=(int)Math.max(-32768,Math.min(32767,filtered));player.writeStereo16(s,s);}}
}
