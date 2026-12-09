package jemu.system.ngp;

import javax.sound.sampled.*;

/** Native 44.1 kHz PCM16 stereo, without a second emulation clock/thread. */
final class PocketAudio implements AutoCloseable {
    private SourceDataLine line;
    private final byte[] bytes=new byte[8192];
    PocketAudio(){
        try {
            AudioFormat f=new AudioFormat(44100,16,2,true,false);
            line=AudioSystem.getSourceDataLine(f);line.open(f,16384);line.start();
        }catch(Exception e){System.err.println("[NGP] Audio unavailable: "+e.getMessage());if(line!=null)line.close();line=null;}
    }
    void write(short[] samples,int frames){
        if(line==null)return;
        for(int i=0;i<frames*2;i++){int v=samples[i];bytes[i*2]=(byte)v;bytes[i*2+1]=(byte)(v>>8);}
        line.write(bytes,0,frames*4);
    }
    void flush(){if(line!=null)line.flush();}
    public void close(){if(line!=null){line.stop();line.flush();line.close();line=null;}}
}
