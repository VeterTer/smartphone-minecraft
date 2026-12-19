package dev.minephone.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.UUID;

/** Short, bounded notifications. The game HUD shows names, not private conversation text. */
final class PhoneNotifications {
    private static final long LIFE=4_800_000_000L, FADE=250_000_000L;
    private static Alert current;
    private record Alert(UUID peer, boolean photo, int count, long since) {}
    private PhoneNotifications(){}

    static void message(UUID peer,boolean photo){
        long now=System.nanoTime();
        Alert before=current;
        int count=before!=null&&now-before.since()<LIFE&&peer.equals(before.peer())?Math.min(99,before.count()+1):1;
        current=new Alert(peer,photo,count,now);
    }

    static void reset(){current=null;}

    static void render(GuiGraphics g){
        if(current==null)return;
        long age=System.nanoTime()-current.since();
        if(age>=LIFE||PhoneSettings.get().doNotDisturb){reset();return;}
        if(Minecraft.getInstance().options.hideGui||g.guiWidth()<96||g.guiHeight()<55)return;
        int width=Math.min(170,g.guiWidth()-20),height=34;
        double t=Math.min(1,Math.min(age,LIFE-age)/(double)FADE);
        int x=g.guiWidth()-width-9,y=g.guiHeight()-height-9+(int)Math.round((1-t)*9);
        var f=Minecraft.getInstance().font;
        String name=f.plainSubstrByWidth(PhoneClient.name(current.peer()),width-43);
        String kind=current.count()>1?PhoneClient.tr("Новых сообщений: ","New messages: ")+current.count():
                current.photo()?PhoneClient.tr("Входящее фото","Incoming photo"):PhoneClient.tr("Новое сообщение","New message");
        g.drawManaged(()->{
            PhoneLook.pill(g,x+1,y+2,width,height,10,0x65101320);
            PhoneLook.pill(g,x,y,width,height,10,0xf3272835);
            PhoneLook.tile(g,x+8,y+7,20,20,6,0xff51df75,0xff169b46);
            PhoneLook.pill(g,x+12,y+11,12,10,4,0xfff4fff4);
            g.fill(x+14,y+19,x+16,y+22,0xfff4fff4);
            g.drawString(f,name,x+35,y+7,0xffffffff,false);
            g.drawString(f,f.plainSubstrByWidth(kind,width-42),x+35,y+19,0xffcbd0dc,false);
        });
    }
}
