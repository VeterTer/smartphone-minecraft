package dev.minephone.client;

import net.minecraft.client.gui.GuiGraphics;

/** Original MineOS artwork drawn in logical screen pixels. */
final class PhoneLook {
    private static final int[][] PALETTES={
            {0xff142b48,0xff6694a7,0xff436c63,0xff102f35,0xffc7edd0},
            {0xff362645,0xffcd8d7c,0xff855365,0xff3f283f,0xffffdab3},
            {0xff0a3340,0xff58a491,0xff34776c,0xff133836,0xffc2e9bf},
            {0xff251d41,0xff8774a8,0xff575187,0xff252949,0xffe6d4ff}
    };
    private PhoneLook(){}

    static void wallpaper(GuiGraphics g,int w,int h,int index){
        int[] p=PALETTES[Math.floorMod(index,PALETTES.length)];
        g.drawManaged(()->{
            g.fillGradient(0,0,w,h,p[0],p[1]);
            pill(g,w*3/4-17,h/3-14,35,35,17,blend(p[1],p[4],.65));
            pill(g,w*3/4-13,h/3-10,27,27,13,p[4]);
            for(int i=0;i<17;i++){
                int x=Math.floorMod(i*37+13,w-10)+5,y=Math.floorMod(i*19+3,h/3-24)+23;
                g.fill(x,y,x+(i%4==0?2:1),y+1,0x83ffffff);
            }
            for(int layer=0;layer<3;layer++){
                int tint=blend(p[2],p[3],layer*.48);
                for(int x=0;x<w;x+=3){
                    double f=x/(double)w;
                    int y=(int)(h*(.53+layer*.095)
                            +16*Math.sin(f*(6.4+layer)+layer*1.35)
                            +7*Math.sin(f*(14+layer*2)-layer*1.2));
                    g.fill(x,y,Math.min(w,x+3),h,tint);
                }
            }
            for(int x=1;x<w;x+=11){
                int y=(int)(h*.72+11*Math.sin(x*.038+1.6)+6*Math.sin(x*.079));
                int height=13+Math.floorMod(x*37,24),tint=blend(p[3],p[0],.26);
                g.fill(x,y-height+1,Math.min(w,x+2),h,tint);
                for(int i=0;i<4;i++){
                    int start=y-height+2+i*4;
                    g.fill(Math.max(0,x-i),start,Math.min(w,x+i+2),start+5,tint);
                }
            }
            g.fillGradient(0,0,w,64,0x2d090d16,0x00090d16);
            g.fillGradient(0,185,w,h,0x000b1320,0x840b1320);
        });
    }

    static void pill(GuiGraphics g,int x,int y,int w,int h,int radius,int color){
        tile(g,x,y,w,h,radius,color,color);
    }

    static void tile(GuiGraphics g,int x,int y,int w,int h,int radius,int top,int bottom){
        int r=Math.min(radius,Math.min(w,h)/2);
        // Group contiguous strips to make translucent shapes without overlapping alpha.
        int row=0;
        while(row<h){
            int span=inset(row,h,r);
            int tint=top==bottom?top:blend(top,bottom,(row/3*3)/(double)Math.max(1,h-1));
            int end=row+1;
            while(end<h&&inset(end,h,r)==span
                    &&(top==bottom||end/3==row/3))end++;
            g.fill(x+span,y+row,x+w-span,y+end,tint);row=end;
        }
    }

    private static int inset(int row,int height,int r){
        int d=Math.min(row,height-1-row);
        if(d>=r||r<1)return 0;
        double dy=r-d-.5;
        return Math.max(0,r-(int)Math.round(Math.sqrt(r*r-dy*dy)));
    }

    static int blend(int a,int b,double t){
        t=Math.max(0,Math.min(1,t));
        int result=0;
        for(int shift=0;shift<=24;shift+=8){
            int aa=(a>>>shift)&255,bb=(b>>>shift)&255;
            result|=((int)Math.round(aa+(bb-aa)*t))<<shift;
        }
        return result;
    }
}
