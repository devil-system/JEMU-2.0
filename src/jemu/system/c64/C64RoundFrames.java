package jemu.system.c64;
import jemu.ui.Display;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
/** Consecutive-frame visual regression for Round 1's raster road. */
public final class C64RoundFrames {
    static class Machine extends C64 {
        int frame;
        Machine(){super(null,"C64");}
        protected void syncProcessor() { }
        public int writeByte(int a,int v) {
            if(frame==140 && vic.raster>=155 && vic.raster<175 && (a==0xd020 || a==0xd021 || a==0xd026))
                System.out.printf("COLOR %d:%d reg=%04x val=%02x%n",vic.raster,vic.cycle,a,v);
            return super.writeByte(a,v);
        }
        public void cycle() {
            super.cycle();
            if(frame==140 && vic.cycle==35 && vic.raster>=155 && vic.raster<190) {
                System.out.printf("LINE %d mask175=%02x color=%d%n",vic.raster,vic.spriteMaskBuf[175],vic.spriteLineBuf[175]);
                for(int i=1;i<=4;i++) {VICII.Sprite s=vic.sprite[i];System.out.printf("S%d x=%d out=%d active=%s mc=%d base=%d data=%s color=%d expand=%s%n",i,s.x,s.outputX,s.outputActive,s.mc,s.mcBase,java.util.Arrays.toString(s.data),s.color,s.xExpand);}
            }
        }
    }
    public static void main(String[] args)throws Exception {
        Machine c=new Machine(); Display d=new Display();
        d.setImageSize(c.getDisplaySize(false),c.getDisplayScale(false));c.setDisplay(d);c.initialise();
        c.loadD64("system/c64/file/round1.d64");c.loadFile(0,"system/c64/file/round1gfx.vsf");c.applyWarp(true);
        BufferedImage sheet=new BufferedImage(384*4,272*4,1);
        int frames=args.length>1?Integer.parseInt(args[1]):160;
        if(frames<16)throw new IllegalArgumentException("At least 16 frames required");
        int sampleStep=(frames+15)/16;
        int frame=0,old=c.vic.raster;
        while(frame<frames && !c.cpu.isHalted()) {
            c.cpu.step();
            if(c.vic.raster<old) {
                if(frame>0) {
                    int[] px=d.getPixels();
                    for(int y=0;y<272;y++) {
                        int left=px[y*384+167],right=px[y*384+176];
                        if(left==right && (left==VICII.RGB_VALUES[4] || left==VICII.RGB_VALUES[6] || left==VICII.RGB_VALUES[9]))
                            for(int x=168;x<176;x++) if(px[y*384+x]!=left)
                                throw new AssertionError("Road hole frame="+frame+" x="+x+" y="+y);
                    }
                }
                if(frame%sampleStep==0) {
                    int tile=frame/sampleStep;
                    sheet.setRGB(tile%4*384,tile/4*272,384,272,d.getPixels(),0,384);
                }
                frame++;
                c.frame=frame;
            }
            old=c.vic.raster;
        }
        if(c.cpu.isHalted())throw new AssertionError("CPU halted at frame "+frame);
        ImageIO.write(sheet,"png",new File(args[0]));System.out.println(frames+" consecutive frames: central road continuity PASS");System.exit(0);
    }
}
