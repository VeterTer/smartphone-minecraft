package dev.minephone.client;

import dev.minephone.PhoneWire;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.DoubleConsumer;

import static dev.minephone.client.PhoneClient.tr;

/** MineOS draws at one logical resolution. PhoneDisplay projects this surface and its hit targets together. */
final class PhoneScreen extends Screen {
    private static final int W=206,H=306, M=11, BOTTOM=282;
    private static final int WHITE=0xfff3f7ff, LIGHT_MUTED=0xffc7d9f6, SKY=0xff64dedc,
            PRIMARY=0xff007aff, POSITIVE=0xff197748, DANGER=0xffd53146, SCRIM=0xc00a1529;
    private static final int KEY_ESC=256, KEY_ENTER=257, KEY_TAB=258, KEY_KP_ENTER=335;
    private static final DateTimeFormatter MESSAGE_TIME=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter PHOTO_TIME=DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault());
    private enum Page { LOCK, HOME, CONTACTS, CONTACT, THREADS, CHAT, PHONE, CAMERA, GALLERY, SETTINGS, WALLPAPER, WALLPAPER_FILE, INBOX, CALL }
    private enum Field { NONE, SEARCH, ALIAS, MESSAGE, WALLPAPER_PATH }
    private enum Icon { PHONE, CHAT, CONTACT, CAMERA, GALLERY, VIDEO, SETTINGS, BELL, ARROW, MIC, SPEAKER, SWITCH, CLOSE, MINIMISE, HANGUP }
    private record Hit(int x,int y,int w,int h,Runnable act) {
        boolean has(double mx,double my){return mx>=x&&my>=y&&mx<x+w&&my<y+h;}
    }

    private final ArrayList<Hit> hits=new ArrayList<>();
    private final PhoneImages images=new PhoneImages();
    private final PhoneSettings settings=PhoneSettings.get();
    private final ArrayList<PhoneClient.Contact> rows=new ArrayList<>();
    private Page page=Page.LOCK, previous=Page.HOME;
    private Field field=Field.NONE;
    private EditBox input;
    private String preview="", fullMessage="", pendingShare="", typedNotice="", search="";
    private PhoneGallery.Entry albumEntry;
    private UUID videoAutoPresent, lastRead, typingTo;
    private String lastViewedMessage;
    private long typingSent, typingUntil, transitionSince, shutterFlash;
    private boolean wallpaperGallery, photoSelecting, videoDirectory, photoZoom, favoritesOnly, swipeActive, aimDrag;
    private double swipeY;
    private int listOffset, messageOffset, fullOffset, settingsOffset, galleryOffset, nameColor, dimColor, panelColor, cardColor, baseColor;
    private String shownCapture="";

    PhoneScreen() {
        super(Component.literal("SmartPhone"));
        if (!PhoneClient.stagedPhoto.isEmpty()) page=Page.CAMERA;
        var c=PhoneClient.call;
        if(c!=null){page=Page.CALL;videoAutoPresent=c.id();}
    }

    @Override protected void init() {
        Field previousField=field;
        String previousText=input==null?"":input.getValue();
        boolean retainFocus=input!=null&&input.isFocused();
        field=Field.NONE;
        input=addWidget(new EditBox(font,M,246,W-2*M,19,Component.empty()));
        input.setVisible(false);
        input.setResponder(this::inputChanged);
        configureInput();
        if(field!=Field.NONE&&field==previousField){
            input.setValue(previousText);
            if(retainFocus)setFocused(input);
        }
    }

    @Override public void render(GuiGraphics graphics,int mx,int my,float delta) {
        PhoneDisplay.render(graphics,mx,my,delta,this::renderDisplay);
    }

    void renderCarried(GuiGraphics graphics,float delta){
        PhoneDisplay.render(graphics,-1,-1,delta,this::renderDisplay);
    }

    private void renderDisplay(GuiGraphics g,int mx,int my,float delta) {
        hits.clear();
        if(PhoneClient.retaining(this)){mx=-1;my=-1;}
        else handleIncoming();
        PhoneCameraInput.update(this);
        boolean hero=page==Page.LOCK||page==Page.HOME;
        if(!hero){
            nameColor=settings.light?0xff14151b:WHITE;
            dimColor=settings.light?0xff626772:0xffaeb2be;
            panelColor=settings.light?0xffe9e9ee:0xff1d1d24;
            cardColor=settings.light?0xffdcdee6:0xff2e2e38;
            baseColor=settings.light?0xfff7f7fa:0xff14141c;
        }else{nameColor=WHITE;dimColor=LIGHT_MUTED;panelColor=SCRIM;cardColor=0xc02d4d86;baseColor=0xff0c152c;}
        g.fill(0,0,W,H,baseColor);
        if(hero) wallpaper(g);
        configureInput();
        if(page==Page.CALL&&PhoneClient.call!=null)call(g,mx,my);
        else if(photoSelecting)directory(g,mx,my,false);
        else if(!preview.isEmpty()||albumEntry!=null||!PhoneClient.stagedPhoto.isEmpty())photo(g,mx,my);
        else if(!fullMessage.isEmpty())fullMessage(g,mx,my);
        else switch(page) {
            case LOCK -> lock(g,mx,my);
            case HOME -> home(g,mx,my);
            case CONTACTS -> directory(g,mx,my,false);
            case THREADS -> directory(g,mx,my,true);
            case CONTACT -> contact(g,mx,my);
            case CHAT -> chat(g,mx,my);
            case PHONE -> dialer(g,mx,my);
            case CAMERA -> camera(g,mx,my);
            case GALLERY -> gallery(g,mx,my);
            case SETTINGS -> settings(g,mx,my);
            case WALLPAPER -> wallpaperSettings(g,mx,my);
            case WALLPAPER_FILE -> wallpaperFile(g,mx,my);
            case INBOX -> inbox(g,mx,my);
            case CALL -> dialer(g,mx,my);
        }
        if(videoPage()){nameColor=WHITE;dimColor=LIGHT_MUTED;baseColor=0xff121617;}
        status(g,mx,my);
        if(canCarry()){
            String hint=PhoneClient.toggleLabel()+(PhoneClient.retaining(this)?tr(": поднять",": raise"):tr(": опустить",": lower"));
            g.drawString(font,fit(hint,66),8,294,WHITE,false);
        }
        homePill(g,mx,my);
        if(input.isVisible())input.render(g,mx,my,delta);
        if(!PhoneClient.toast.isEmpty()&&System.currentTimeMillis()-transitionSince>250){
            int yy=PAGE_TOAST(); rounded(g,9,yy,W-18,17,SCRIM);
            g.drawCenteredString(font,fit(PhoneClient.toast,W-28),W/2,yy+5,WHITE);
        }
        if(settings.animation>0){
            long age=System.currentTimeMillis()-transitionSince;
            int alpha=(int)(Math.max(0,1-age/135.0)*70*settings.animation);
            if(alpha>0)g.fill(0,21,W,284,alpha<<24|0x080f1f);
            long flashAge=System.currentTimeMillis()-shutterFlash;
            int flash=(int)(Math.max(0,1-flashAge/125.0)*125*settings.animation);
            if(flash>0)g.fill(0,0,W,H,(flash<<24)|0xffffff);
        }
    }

    private int PAGE_TOAST(){return videoPage()?125:page==Page.CHAT?63:258;}
    boolean allowsWorldMovement(){
        return (videoPage()||liveCameraPage())&&(input==null||!input.isFocused());
    }
    boolean liveCameraPage(){
        return page==Page.CAMERA&&preview.isEmpty()&&albumEntry==null&&PhoneClient.stagedPhoto.isEmpty()
                && fullMessage.isEmpty()&&!photoSelecting;
    }
    boolean canCarry(){return liveCameraPage()||videoPage();}
    private boolean videoPage(){
        var c=PhoneClient.call;
        return page==Page.CALL&&c!=null&&c.active()&&c.video();
    }
    private void configureInput(){
        Field want=Field.NONE;
        if(photoSelecting&&page!=Page.CALL)want=Field.SEARCH;
        else if(preview.isEmpty()&&albumEntry==null&&PhoneClient.stagedPhoto.isEmpty()&&fullMessage.isEmpty()){
            if(page==Page.CHAT&&PhoneClient.selected!=null)want=Field.MESSAGE;
            else if(page==Page.PHONE||page==Page.CALL&&PhoneClient.call==null||page==Page.CONTACTS||page==Page.THREADS)want=Field.SEARCH;
            else if(page==Page.CONTACT)want=Field.ALIAS;
            else if(page==Page.WALLPAPER_FILE)want=Field.WALLPAPER_PATH;
        }
        if(want==field)return;
        field=want;
        input.setFocused(false);
        input.setEditable(want!=Field.NONE);
        input.setVisible(want!=Field.NONE);
        input.setBordered(true);
        input.setTextColor(0xffe0e0e0);
        switch(want) {
            case MESSAGE -> {
                input.setBordered(false);
                input.setTextColor(settings.light?0xff16161c:0xfff7f7fa);
                placeInput(44,265,126,PhoneWire.MAX_TEXT,tr("Сообщение","Message"),"");
            }
            case WALLPAPER_PATH -> placeInput(M,93,W-2*M,4096,tr("Полный путь к фото","Full path to photo"),"");
            case SEARCH -> placeInput(M,49,W-2*M,48,tr("Ник или имя контакта…","Nickname or contact name…"),search);
            case ALIAS -> {
                var c=selectedContact();
                placeInput(M,131,W-61,36,tr("Имя контакта","Contact name"),c==null?"":c.alias());
            }
            default -> {}
        }
    }

    private void placeInput(int x,int y,int w,int max,String hint,String value){
        input.setX(x);input.setY(y);input.setWidth(w);input.setMaxLength(max);
        input.setHint(Component.literal(hint));
        input.setValue(value);
    }

    private void inputChanged(String value){
        if(field==Field.SEARCH){search=value;listOffset=0;return;}
        if(field!=Field.MESSAGE||PhoneClient.selected==null)return;
        if(value.isBlank()){stopTyping();return;}
        typingTo=PhoneClient.selected;
        long now=System.currentTimeMillis();
        if(now-typingSent>=850){PhoneClient.typing(typingTo,true);typingSent=now;}
        typingUntil=now+1900;
    }

    private void stopTyping(){
        if(typingTo!=null){PhoneClient.typing(typingTo,false);typingTo=null;}
        typingUntil=0;
    }

    @Override public void tick(){
        super.tick();
        PhoneCameraInput.update(this);
        if(typingTo!=null&&System.currentTimeMillis()>=typingUntil)stopTyping();
        if(page==Page.CHAT&&preview.isEmpty()&&fullMessage.isEmpty()&&!photoSelecting&&messageOffset==0&&PhoneClient.stagedPhoto.isEmpty()){
            UUID peer=PhoneClient.selected;
            if(peer!=null){
                var messages=PhoneClient.conversation();
                String latest=null;
                for(int i=messages.size()-1;i>=0;--i)
                    if(!Objects.equals(messages.get(i).from(),PhoneClient.me())){latest=messages.get(i).id();break;}
                if(latest!=null&&(!peer.equals(lastRead)||!Objects.equals(latest,lastViewedMessage))){
                    PhoneClient.read(peer);lastRead=peer;lastViewedMessage=latest;
                }
            }
        }
    }

    private void handleIncoming(){
        var c=PhoneClient.call;
        if(c==null){if(page==Page.CALL)page=Page.PHONE;if(videoAutoPresent!=null)images.clearVideos();videoAutoPresent=null;return;}
        if(!Objects.equals(c.id(),videoAutoPresent)){
            images.clearVideos();
            videoAutoPresent=c.id();
            if(c.mode().equals("ringing")||c.mode().equals("outgoing"))go(Page.CALL);
        }
    }

    private void status(GuiGraphics g,int mx,int my){
        label(g,clock(),14,8,nameColor);
        if(PhoneClient.call!=null&&page!=Page.CALL){
            boolean unread=PhoneClient.call.mode().equals("ringing");
            var hit=addHit(66,4,74,16,()->go(Page.CALL));
            PhoneLook.pill(g,66,4,74,16,8,hit.has(mx,my)?0xff218c53:0xff15643e);
            g.drawCenteredString(font,unread?tr("Вызов","Incoming"):timer(),103,8,WHITE);
        }else PhoneLook.pill(g,W/2-13,5,26,8,4,0xff080a10);
        if(settings.silent||settings.doNotDisturb)label(g,"◌",W-65,8,dimColor);
        int signal=PhoneClient.connected?nameColor:dimColor;
        for(int i=0;i<4;i++)g.fill(W-49+i*3,15-i*2,W-47+i*3,17,signal);
        PhoneLook.pill(g,W-32,8,18,10,3,dimColor);
        PhoneLook.pill(g,W-31,9,16,8,2,baseColor);
        PhoneLook.pill(g,W-30,10,13,6,1,signal);
        g.fill(W-13,11,W-11,15,dimColor);
        if(PhoneClient.call==null&&!photoSelecting&&page!=Page.CALL)addHit(W-54,2,47,19,()->go(Page.INBOX));
    }

    private void wallpaper(GuiGraphics g){
        if(settings.wallpaper!=PhoneWallpaper.CUSTOM || !PhoneWallpaper.draw(g,0,0,W,H))
            PhoneLook.wallpaper(g,W,H,settings.wallpaper==PhoneWallpaper.CUSTOM?0:settings.wallpaper);
    }

    private void lock(GuiGraphics g,int mx,int my){
        var level=Minecraft.getInstance().level;
        long day=level==null?1:Math.floorDiv(level.getDayTime(),24000)+1;
        g.drawCenteredString(font,tr("День ","Day ")+day,W/2,44,WHITE);
        g.pose().pushPose();
        g.pose().translate(W/2f,58,0);
        g.pose().scale(3.55f,3.55f,1);
        g.drawCenteredString(font,clock(),0,0,WHITE);
        g.pose().popPose();
        if(unreadCount()>0||!PhoneClient.recents.isEmpty()){
            var hit=addHit(18,144,W-36,36,()->go(Page.INBOX));
            PhoneLook.pill(g,18,144,W-36,36,11,hit.has(mx,my)?0xbb24213e:0x9f24213e);
            icon(g,Icon.BELL,28,154,WHITE);
            label(g,tr("Уведомления","Notifications")+" · "+unreadCount(),49,157,WHITE);
        }
        var camera=addHit(W-53,239,36,36,()->go(Page.CAMERA));
        PhoneLook.pill(g,W-53,239,36,36,18,camera.has(mx,my)?0xd5151622:0xae151622);
        icon(g,Icon.CAMERA,W-43,249,WHITE);
        label(g,tr("Открыть","Unlock"),36,251,WHITE);
        addHit(18,239,110,33,()->go(Page.HOME));
    }

    private void home(GuiGraphics g,int mx,int my){
        g.drawManaged(()->{
            app(g,13,44,tr("Контакты","Contacts"),Icon.CONTACT,0xfff0e2d0,0xffb5a18e,mx,my,()->go(Page.CONTACTS));
            app(g,61,44,tr("Видео","Video"),Icon.VIDEO,0xff58e676,0xff18ae60,mx,my,()->openPhone(true));
            app(g,109,44,tr("Фото","Photos"),Icon.GALLERY,0xffffffff,0xffe6e9ef,mx,my,()->go(Page.GALLERY));
            app(g,157,44,tr("Камера","Camera"),Icon.CAMERA,0xffe4e6eb,0xff9aa0a9,mx,my,()->go(Page.CAMERA));
            app(g,13,102,tr("Настройки","Settings"),Icon.SETTINGS,0xffd0d5df,0xff737a86,mx,my,()->go(Page.SETTINGS));
            app(g,61,102,tr("Недавние","Recents"),Icon.BELL,0xff6ebcff,0xff2163dc,mx,my,()->go(Page.INBOX));
            PhoneLook.pill(g,9,229,W-18,54,17,0x52ffffff);
            PhoneLook.tile(g,10,230,W-20,52,16,0x713b5060,0x99404e5f);
            app(g,13,238,"",Icon.PHONE,0xff5ce875,0xff17ad5b,mx,my,()->openPhone(false));
            app(g,61,238,"",Icon.CHAT,0xff62eb77,0xff1aab59,mx,my,()->go(Page.THREADS));
            app(g,109,238,"",Icon.VIDEO,0xff5ae584,0xff0aa45a,mx,my,()->openPhone(true));
            app(g,157,238,"",Icon.CAMERA,0xffe4e6eb,0xff9aa0a9,mx,my,()->go(Page.CAMERA));
            PhoneLook.pill(g,100,215,6,6,3,0xeaffffff);
            if(unreadCount()>0){
                PhoneLook.pill(g,84,232,18,14,7,DANGER);
                g.drawCenteredString(font,Integer.toString(Math.min(99,unreadCount())),93,235,WHITE);
            }
        });
    }

    private void app(GuiGraphics g,int x,int y,String caption,Icon icon,int top,int bottom,int mx,int my,Runnable act){
        Hit hit=addHit(x-4,y-4,44,caption.isBlank()?44:52,act);
        PhoneLook.pill(g,x+1,y+2,36,36,9,0x62201335);
        if(hit.has(mx,my)){top=brighten(top);bottom=brighten(bottom);}
        PhoneLook.tile(g,x,y,36,36,9,top,bottom);
        appGlyph(g,icon,x+8,y+8);
        if(!caption.isBlank()){
            g.pose().pushPose();
            g.pose().translate(x+18,y+41,0);
            g.pose().scale(.83f,.83f,1);
            g.drawCenteredString(font,fit(caption,55),0,0,WHITE);
            g.pose().popPose();
        }
    }

    /** Launcher artwork has its own palette, rather than enlarging the tiny toolbar symbols. */
    private static void appGlyph(GuiGraphics g,Icon icon,int x,int y){
        int ink=0xff252b35;
        switch(icon){
            case CHAT -> {
                PhoneLook.pill(g,x+1,y+2,18,14,7,WHITE);
                g.fill(x+4,y+12,x+8,y+16,WHITE);
                g.fill(x+3,y+16,x+6,y+17,WHITE);
                g.fill(x+3,y+17,x+5,y+18,WHITE);
            }
            case PHONE -> {
                // A curved, diagonal receiver with separate rounded mouth- and earpieces.
                rounded(g,x+2,y+2,6,7,WHITE);
                g.fill(x+3,y+7,x+7,y+11,WHITE);
                g.fill(x+4,y+10,x+8,y+13,WHITE);
                g.fill(x+6,y+12,x+11,y+15,WHITE);
                g.fill(x+8,y+14,x+13,y+17,WHITE);
                rounded(g,x+11,y+12,7,6,WHITE);
            }
            case VIDEO -> {
                rounded(g,x+1,y+4,12,12,WHITE);
                g.fill(x+12,y+7,x+15,y+13,WHITE);
                g.fill(x+14,y+6,x+16,y+14,WHITE);
                g.fill(x+16,y+5,x+18,y+15,WHITE);
                g.fill(x+18,y+4,x+19,y+16,WHITE);
            }
            case GALLERY -> {
                // Original flower made of eight offset translucent petals.
                PhoneLook.pill(g,x+7,y+0,6,10,3,0xdffd504f);
                PhoneLook.pill(g,x+11,y+2,7,9,3,0xdfff9430);
                PhoneLook.pill(g,x+12,y+7,8,6,3,0xdffff040);
                PhoneLook.pill(g,x+11,y+11,7,7,3,0xdf79cd48);
                PhoneLook.pill(g,x+7,y+12,6,8,3,0xdf36bf8d);
                PhoneLook.pill(g,x+2,y+11,8,7,3,0xdf39a5ee);
                PhoneLook.pill(g,x+0,y+7,9,6,3,0xdf6e70d8);
                PhoneLook.pill(g,x+2,y+2,8,9,3,0xdfeb72c9);
                PhoneLook.pill(g,x+7,y+7,6,6,3,WHITE);
            }
            case CAMERA -> {
                rounded(g,x+1,y+5,18,12,ink);
                PhoneLook.pill(g,x+6,y+3,7,4,2,ink);
                PhoneLook.pill(g,x+5,y+6,10,10,5,0xffabb2be);
                PhoneLook.pill(g,x+7,y+8,6,6,3,0xff171e2b);
                g.fill(x+9,y+9,x+11,y+11,0xff566b8d);
                g.fill(x+15,y+7,x+17,y+8,0xffecf0f5);
            }
            case SETTINGS -> {
                PhoneLook.pill(g,x+1,y+1,18,18,9,0xff525966);
                PhoneLook.pill(g,x+2,y+2,16,16,8,0xffbfc7d1);
                PhoneLook.pill(g,x+4,y+4,12,12,6,0xff606978);
                for(int n=0;n<8;n++){
                    double th=n*Math.PI/4;
                    int dx=(int)Math.round(6*Math.cos(th)),dy=(int)Math.round(6*Math.sin(th));
                    g.fill(x+9+dx,y+9+dy,x+11+dx,y+11+dy,0xff606978);
                }
                g.fill(x+9,y+4,x+11,y+16,0xffbfc7d1);
                g.fill(x+5,y+9,x+15,y+11,0xffbfc7d1);
                PhoneLook.pill(g,x+7,y+7,6,6,3,0xffdce0e7);
                PhoneLook.pill(g,x+9,y+9,2,2,1,0xff515966);
            }
            case CONTACT -> {
                rounded(g,x+1,y+1,16,18,0xfff9eee2);
                g.fill(x+16,y+3,x+19,y+6,0xffef8368);
                g.fill(x+16,y+8,x+19,y+11,0xff77c88a);
                g.fill(x+16,y+13,x+19,y+16,0xff68a4e7);
                PhoneLook.pill(g,x+5,y+4,8,8,4,0xff6f6157);
                PhoneLook.pill(g,x+3,y+12,12,5,3,0xff6f6157);
            }
            case BELL -> { // Recents uses a clock on the launcher; notification bells remain unchanged.
                PhoneLook.pill(g,x+1,y+1,18,18,9,WHITE);
                PhoneLook.pill(g,x+3,y+3,14,14,7,0xff367de6);
                g.fill(x+9,y+5,x+11,y+11,WHITE);
                g.fill(x+10,y+10,x+14,y+12,WHITE);
            }
            default -> icon(g,icon,x+2,y+2,WHITE);
        }
    }

    private void directory(GuiGraphics g,int mx,int my,boolean threads){
        playerList(g,mx,my,threads,false);
    }

    private void playerList(GuiGraphics g,int mx,int my,boolean threads,boolean calling){
        String heading=photoSelecting?tr("Кому отправить?","Choose a recipient")
                :calling?(videoDirectory?tr("Видеозвонки","Video calls"):tr("Телефон","Phone"))
                :threads?tr("Сообщения","Messages"):tr("Контакты","Contacts");
        title(g,heading,"");
        rows.clear();
        // Messages and photo sharing still support saved offline recipients.
        boolean onlineOnly=!threads&&!photoSelecting;
        String query=search.strip().toLowerCase(Locale.ROOT);
        if(query.startsWith("@"))query=query.substring(1);
        for(var c:PhoneClient.contacts){
            if(onlineOnly&&!c.online())continue;
            if(!query.isEmpty()&&!name(c).toLowerCase(Locale.ROOT).contains(query)
                    &&!c.name().toLowerCase(Locale.ROOT).contains(query))continue;
            rows.add(c);
        }
        String exact=PhoneWire.nickname(search);
        boolean lookedUp=!exact.isEmpty()&&exact.equalsIgnoreCase(PhoneClient.lookupNickname);
        var resolved=PhoneClient.lookupResult;
        if(lookedUp&&resolved!=null&&!onlineOnly&&rows.stream().noneMatch(c->c.id().equals(resolved.id())))rows.add(resolved);
        rows.sort(Comparator.comparing((PhoneClient.Contact c)->threads&&c.unread()>0).reversed()
                .thenComparing(Comparator.comparing(PhoneClient.Contact::favorite).reversed())
                .thenComparing(Comparator.comparing(PhoneClient.Contact::saved).reversed())
                .thenComparing(Comparator.comparing(PhoneClient.Contact::online).reversed())
                .thenComparing(PhoneScreen::name,String.CASE_INSENSITIVE_ORDER));
        int y=74, max=(249-y)/34;
        listOffset=clamp(listOffset,0,Math.max(0,rows.size()-max));
        if(rows.isEmpty()){
            String noMatch=lookedUp&&PhoneClient.lookupPending?tr("Ищем ник…","Looking up…")
                    :lookedUp?(PhoneClient.lookupAnswered?(onlineOnly?tr("Игрок не в сети или не найден","Player offline or not found"):tr("Игрок не найден","Player not found"))
                            :tr("Сервер не ответил","Server did not reply"))
                    :tr("Нет подходящих контактов","No matching contacts");
            g.drawCenteredString(font,fit(noMatch,W-24),W/2,y+26,dimColor);
        }
        for(int i=0;i<max&&listOffset+i<rows.size();i++){
            var c=rows.get(listOffset+i);int yy=y+i*34;
            boolean canCall=calling&&canCall(c);
            click(g,M,yy,W-2*M,30,cardColor,mx,my,()->{
                if(photoSelecting){
                    PhoneClient.history(c.id());
                    if(!pendingShare.isEmpty()&&PhoneClient.share(pendingShare)){
                        pendingShare="";preview="";albumEntry=null;
                        PhoneClient.stagedPhoto="";
                        photoSelecting=false;go(Page.CHAT);
                    }
                }
                else if(threads)openChat(c.id());
                else if(canCall)dial(c.id(),videoDirectory);
                else {PhoneClient.history(c.id());go(Page.CONTACT);}
            });
            avatar(g,c.id(),name(c),M+5,yy+6,18);
            label(g,fit((c.favorite()?"★ ":"")+name(c),W-85),M+29,yy+5,nameColor);
            String state=calling&&c.phone()&&c.voice()&&!c.blocked()&&!PhoneClient.voiceAvailable
                    ?tr("в сети · нужна голосовая связь","online · voice required"):contactState(c);
            String detail=c.alias().isBlank()?state:"@"+c.name()+" · "+state;
            label(g,fit(detail,W-65),M+29,yy+17,dimColor);
            if(canCall)icon(g,videoDirectory?Icon.VIDEO:Icon.PHONE,W-33,yy+7,settings.light?PRIMARY:SKY);
            else if(c.unread()>0)g.drawCenteredString(font,Integer.toString(c.unread()),W-24,yy+10,settings.light?0xff2355ab:SKY);
        }
        button(g,M,253,89,20,tr("Найти по нику","Find by nickname"),PRIMARY,mx,my,this::lookup);
        if(photoSelecting)button(g,106,253,89,20,tr("К фотографии","Back to photo"),cardColor,mx,my,()->{photoSelecting=false;pendingShare="";});
        else if(calling)button(g,106,253,89,20,tr("Недавние","Recents"),cardColor,mx,my,()->go(Page.INBOX));
        else button(g,106,253,89,20,tr("Обновить","Refresh"),cardColor,mx,my,PhoneClient::refresh);
    }

    private static boolean canCall(PhoneClient.Contact c){
        return c!=null&&c.online()&&c.phone()&&c.voice()&&!c.blocked()&&PhoneClient.voiceAvailable;
    }

    private String contactState(PhoneClient.Contact c){
        if(!c.online())return tr("не в сети","offline");
        if(c.blocked())return tr("в сети · заблокирован","online · blocked");
        if(!c.phone())return tr("в сети · без телефона","online · no phone");
        if(!c.voice())return tr("в сети · без голосовой связи","online · no voice");
        return tr("в сети","online");
    }

    private void contact(GuiGraphics g,int mx,int my){
        var c=selectedContact();UUID peer=PhoneClient.selected;
        if(peer==null){go(Page.CONTACTS);return;}
        title(g,fit(c==null?PhoneClient.name(peer):name(c),W-22),c==null?"":"@"+c.name());
        avatar(g,peer,c==null?PhoneClient.name(peer):name(c),W/2-19,61,38);
        button(g,M,105,59,19,tr("Написать","Message"),PRIMARY,mx,my,()->openChat(peer));
        if(canCall(c)){
            button(g,M+62,105,59,19,tr("Звонок","Call"),cardColor,mx,my,()->dial(peer,false));
            button(g,M+124,105,59,19,tr("Видео","Video"),cardColor,mx,my,()->dial(peer,true));
        }else{
            String reason=c==null?tr("Вызов недоступен","Cannot call"):contactState(c);
            if(c!=null&&c.online()&&c.phone()&&c.voice()&&!c.blocked()&&!PhoneClient.voiceAvailable)
                reason=tr("У вас нет голосовой связи","Your voice is offline");
            label(g,fit(reason,117),M+62,110,dimColor);
        }
        button(g,W-45,131,34,19,tr("Имя","Rename"),PRIMARY,mx,my,()->PhoneClient.contact(peer,"rename",input.getValue(),true));
        if(c!=null){
            button(g,M,162,W-2*M,21,c.saved()?tr("Удалить из контактов","Remove from contacts"):tr("Сохранить контакт","Save contact"),cardColor,mx,my,
                    ()->PhoneClient.contact(peer,c.saved()?"remove":"save","",!c.saved()));
            button(g,M,188,W-2*M,21,c.favorite()?tr("Убрать из избранного","Remove favorite"):tr("В избранное","Add to favorites"),cardColor,mx,my,
                    ()->PhoneClient.contact(peer,"favorite","",!c.favorite()));
            button(g,M,214,W-2*M,21,c.blocked()?tr("Разблокировать","Unblock"):tr("Заблокировать","Block"),DANGER,mx,my,
                    ()->PhoneClient.contact(peer,"block","",!c.blocked()));
        }
        button(g,M,241,W-2*M,22,tr("Удалить переписку у себя","Delete my conversation"),DANGER,mx,my,()->{
            String check=tr("Нажми ещё раз для удаления","Tap again to delete");
            if(!check.equals(typedNotice)){typedNotice=check;PhoneClient.notice(check);return;}
            typedNotice="";PhoneClient.deleteHistory(peer);
        });
    }

    private void dialer(GuiGraphics g,int mx,int my){
        playerList(g,mx,my,false,true);
    }

    private void lookup(){
        if(!PhoneWire.nickname(search).isEmpty())PhoneClient.lookup(search);
        else PhoneClient.notice(tr("Введи точный игровой ник","Enter the exact Minecraft nickname"));
    }

    private boolean chatAttachments;

    private void chat(GuiGraphics g,int mx,int my){
        var peer=PhoneClient.selected;
        if(peer==null){go(Page.THREADS);return;}
        boolean light=settings.light;
        int paper=light?0xfffbfbfd:0xff111113;
        int header=light?0xfff9f9fc:0xff19191d;
        int line=light?0xffdadbe2:0xff35353c;
        int secondary=light?0xff5d6270:0xffa4a4b0;
        int content=light?0xff17171a:0xfff5f5f8;
        int blue=light?0xff0073ea:0xff0b74e9;
        int accent=light?0xff0066cf:0xff64abff;
        int incoming=light?0xffe9e9ee:0xff303035;
        g.fill(0,0,W,H,paper);
        g.fill(0,0,W,74,header);
        g.fill(0,73,W,74,line);
        var backHit=addHit(7,25,32,31,()->{chatAttachments=false;go(Page.THREADS);});
        if(backHit.has(mx,my))chatRound(g,10,27,25,27,9,incoming);
        for(int n=0;n<7;n++){
            g.fill(15+n,39-n,17+n,40-n,accent);
            g.fill(15+n,39+n,17+n,40+n,accent);
        }
        addHit(51,26,103,43,()->{chatAttachments=false;go(Page.CONTACT);});
        PhoneLook.tile(g,W/2-14,24,28,28,14,0xff9aa6bd,0xff6e7e9c);
        avatar(g,peer,PhoneClient.name(peer),W/2-9,29,18);
        g.drawCenteredString(font,fit(PhoneClient.name(peer),101),W/2,58,content);
        chatAction(g,165,40,11,Icon.PHONE,accent,header,incoming,mx,my,()->{chatAttachments=false;dial(peer,false);});
        chatAction(g,190,40,11,Icon.VIDEO,accent,header,incoming,mx,my,()->{chatAttachments=false;dial(peer,true);});

        boolean typing=Objects.equals(PhoneClient.typingPeer,peer);
        String transfer=PhoneClient.photoStatus(peer);
        boolean photoPending="pending".equals(transfer),photoFailed="failed".equals(transfer)&&PhoneClient.canRetryPhoto();
        int typingY=246-(photoPending||photoFailed?17:0);
        int top=82, bottom=typing?typingY-5:253-(photoPending||photoFailed?17:0);
        List<PhoneClient.Message> list=PhoneClient.conversation();
        if(list.isEmpty())g.drawCenteredString(font,fit(tr("Напиши первое сообщение","Send the first message"),W-25),W/2,137,secondary);
        messageOffset=clamp(messageOffset,0,Math.max(0,list.size()-1));
        int yy=bottom;
        for(int i=list.size()-1-messageOffset;i>=0;i--){
            var m=list.get(i);
            boolean mine=Objects.equals(m.from(),PhoneClient.me()), pic=m.kind().equals("photo");
            List<FormattedCharSequence> lines=pic?List.of():font.split(Component.literal(m.text()),128);
            int count=Math.min(lines.size(),6),bh=pic?76:18+Math.max(1,count)*10;
            String metadata=time(m.time())+(mine?(m.read()?" · ✓✓":m.delivered()?" · ✓":" · …"):"")+(lines.size()>6?" ›":"");
            int width=font.width(metadata);
            for(int l=0;l<count;l++)width=Math.max(width,font.width(lines.get(l)));
            int bw=pic?126:Math.min(144,Math.max(49,width+16));
            int xx=mine?W-M-bw:M;yy-=bh;
            if(yy<top)break;
            int color=mine?blue:incoming, textColor=mine?0xffffffff:content;
            chatRound(g,xx,yy,bw,bh,12,color);
            int edge=mine?xx+bw:xx;
            for(int tail=0;tail<4;tail++){
                int length=tail+1;
                if(mine)g.fill(edge-9,yy+bh-7+tail,edge+length-1,yy+bh-6+tail,color);
                else g.fill(edge-length+1,yy+bh-7+tail,edge+9,yy+bh-6+tail,color);
            }
            if(pic){
                if(images.draw(g,m.data(),xx+5,yy+5,bw-10,bh-19))
                    addHit(xx,yy,bw,bh,()->{chatAttachments=false;preview=m.data();photoZoom=false;});
                else label(g,tr("Вложение","Attachment"),xx+8,yy+10,textColor);
            }else{
                for(int l=0;l<count;l++)
                    g.drawString(font,lines.get(l),xx+8,yy+5+l*10,textColor,false);
                if(lines.size()>6)addHit(xx,yy,bw,bh,()->{chatAttachments=false;fullMessage=m.text();fullOffset=0;});
            }
            int metaX=xx+bw-font.width(metadata)-8;
            label(g,metadata,metaX,yy+bh-11,mine?0xffe3efff:secondary);
            yy-=6;
        }
        if(typing)label(g,tr("Печатает…","Typing…"),M,typingY,secondary);
        if(photoPending)label(g,tr("Отправка фотографии…","Sending photograph…"),M,241,secondary);
        else if(photoFailed)button(g,M,237,W-2*M,16,tr("Повторить отправку фото","Retry photo transfer"),DANGER,mx,my,PhoneClient::retryPhoto);

        chatRound(g,35,257,159,24,12,line);
        chatRound(g,36,258,157,22,11,paper);
        var attachHit=addHit(9,256,26,26,()->chatAttachments=!chatAttachments);
        chatRound(g,10,258,22,22,11,attachHit.has(mx,my)?line:incoming);
        g.fill(16,268,26,270,content);
        g.fill(20,264,22,274,content);
        boolean canSend=!input.getValue().isBlank();
        var sendHit=addHit(172,258,22,22,this::sendText);
        chatRound(g,174,260,18,18,9,canSend?(sendHit.has(mx,my)?brighten(blue):blue):incoming);
        int arrow=canSend?0xffffffff:secondary;
        g.fill(182,264,184,274,arrow);
        for(int n=0;n<4;n++){
            g.fill(179+n,268-n,181+n,269-n,arrow);
            g.fill(185-n,268-n,187-n,269-n,arrow);
        }
        if(chatAttachments){
            chatRound(g,9,195,112,59,12,line);
            chatRound(g,10,196,110,57,11,header);
            chatAction(g,24,211,9,Icon.CAMERA,accent,header,incoming,mx,my,()->{chatAttachments=false;go(Page.CAMERA);});
            addHit(34,200,84,24,()->{chatAttachments=false;go(Page.CAMERA);});
            label(g,tr("Камера","Camera"),37,207,content);
            g.fill(16,225,114,226,line);
            chatAction(g,24,239,9,Icon.GALLERY,accent,header,incoming,mx,my,()->{chatAttachments=false;go(Page.GALLERY);});
            addHit(34,228,84,23,()->{chatAttachments=false;go(Page.GALLERY);});
            label(g,tr("Фотографии","Photos"),37,235,content);
        }
    }

    private void chatAction(GuiGraphics g,int cx,int cy,int radius,Icon glyph,int foreground,
                            int base,int hover,int mx,int my,Runnable action){
        var hit=addHit(cx-radius,cy-radius,radius*2,radius*2,action);
        chatRound(g,cx-radius,cy-radius,radius*2,radius*2,radius,hit.has(mx,my)?hover:base);
        icon(g,glyph,cx-8,cy-8,foreground);
    }

    /** Single scanline span per pixel: rounded fill without overlapping translucent edges. */
    private static void chatRound(GuiGraphics g,int x,int y,int w,int h,int radius,int color){
        int r=Math.min(radius,Math.min(w,h)/2);
        g.drawManaged(()->{
            // Group equal adjacent insets to keep this inexpensive at the handset's redraw rate.
            for(int row=0;row<r;){
                int inset=chatInset(r,row),end=row+1;
                while(end<r&&chatInset(r,end)==inset)end++;
                g.fill(x+inset,y+row,x+w-inset,y+end,color);
                g.fill(x+inset,y+h-end,x+w-inset,y+h-row,color);
                row=end;
            }
            if(h>2*r)g.fill(x,y+r,x+w,y+h-r,color);
        });
    }
    private static int chatInset(int radius,int row){
        double distance=radius-row-.5;
        return radius-(int)Math.round(Math.sqrt(radius*radius-distance*distance));
    }

    private void sendText(){
        if(field!=Field.MESSAGE||input.getValue().isBlank())return;
        PhoneClient.text(input.getValue());input.setValue("");stopTyping();messageOffset=0;
    }
    private void openChat(UUID peer){
        PhoneClient.history(peer);go(Page.CHAT);chatAttachments=false;messageOffset=0;lastRead=null;lastViewedMessage=null;
        if(input!=null&&field==Field.MESSAGE)input.setValue("");
    }
    private void dial(UUID peer,boolean video){PhoneClient.history(peer);PhoneClient.dial(video);}
    private void openPhone(boolean video){videoDirectory=video;go(Page.PHONE);}
    
    private void call(GuiGraphics g,int mx,int my){
        var c=PhoneClient.call;
        if(c==null)return;
        if(c.active()&&c.video()){videoCall(g,c,mx,my);return;}
        images.clearVideos();
        String callType=c.video()?tr("Видеозвонок","Video call"):tr("Голосовой вызов","Voice call");
        title(g,fit(PhoneClient.name(c.peer()),W-24),callType+(c.active()?" · "+timer():""));
        int yy=59,hh=147;
        rounded(g,M,yy,W-2*M,hh,panelColor);
        if(!c.active()){
            boolean incoming=c.mode().equals("ringing");
            avatar(g,c.peer(),c.name(),W/2-24,80,48);
            g.drawCenteredString(font,incoming?tr("Входящий вызов","Incoming call"):tr("Ожидаем ответа…","Waiting for answer…"),W/2,148,nameColor);
            if(incoming)button(g,M,230,89,31,tr("Ответить","Accept"),POSITIVE,mx,my,()->PhoneClient.callCommand("accept"));
            button(g,incoming?106:M,230,incoming?89:W-2*M,31,incoming?tr("Отклонить","Decline"):tr("Отмена","Cancel"),DANGER,mx,my,()->PhoneClient.callCommand(incoming?"reject":"end"));
            return;
        }
        avatar(g,c.peer(),c.name(),W/2-27,84,54);
        g.drawCenteredString(font,tr("На связи","Connected")+" · "+timer(),W/2,154,nameColor);
        if(c.speaker()||c.remoteSpeaker()){
            rounded(g,M+4,yy+hh-20,W-2*M-8,16,DANGER);
            g.drawCenteredString(font,fit(tr("Громкая связь: слышно рядом","Speaker: audible nearby"),W-33),W/2,yy+hh-16,WHITE);
        }
        button(g,M,211,59,19,c.mute()?tr("Микр. выкл.","Muted"):tr("Микрофон","Mic"),c.mute()?DANGER:cardColor,mx,my,()->PhoneClient.switchCall("mute",!c.mute()));
        button(g,M+62,211,59,19,c.speaker()?tr("Громко","Speaker on"):tr("Динамик","Speaker"),c.speaker()?DANGER:cardColor,mx,my,()->PhoneClient.switchCall("speaker",!c.speaker()));
        if(c.remoteVideoRequest()){
            button(g,M+124,211,59,19,tr("Не сейчас","Not now"),DANGER,mx,my,()->PhoneClient.callCommand("video_decline"));
            button(g,M,234,W-2*M,18,tr("Принять видеозвонок","Accept video call"),POSITIVE,mx,my,()->PhoneClient.callCommand("video_accept"));
        }else button(g,M+124,211,59,19,c.videoRequest()?tr("Запрошено","Requested"):tr("Видео","Video"),cardColor,mx,my,()->{
            if(!c.videoRequest())PhoneClient.switchCall("video",true);
        });
        if(!c.remoteVideoRequest()){
            button(g,M,234,89,18,percentage(settings.callVolume)+" −",cardColor,mx,my,()->adjustCallVolume(-0.1));
            button(g,106,234,89,18,percentage(settings.callVolume)+" +",cardColor,mx,my,()->adjustCallVolume(0.1));
        }
        button(g,M,257,110,21,tr("Завершить","End call"),DANGER,mx,my,()->PhoneClient.callCommand("end"));
        button(g,125,257,70,21,tr("Свернуть","Minimise"),cardColor,mx,my,()->go(Page.HOME));
    }

    private void videoCall(GuiGraphics g,PhoneClient.Call c,int mx,int my){
        g.fillGradient(0,0,W,H,0xff293747,0xff121317);
        String remote=c.remoteCamera()?PhoneClient.remoteFrame:"";
        if(!images.video(g,remote,0,0,W,H)){
            PhoneLook.pill(g,W/2-34,104,68,67,22,0x552c3446);
            avatar(g,c.peer(),c.name(),W/2-24,113,48);
            g.drawCenteredString(font,fit(c.remoteCamera()?tr("Подключаем камеру…","Connecting video…")
                    :tr("Камера собеседника выключена","Remote camera is off"),W-22),W/2,179,WHITE);
        }
        g.fillGradient(0,0,W,82,0xaf090d15,0x00090d15);
        g.fillGradient(0,207,W,H,0x00090e10,0x98090e10);
        g.drawCenteredString(font,fit(PhoneClient.name(c.peer()),c.camera()?82:137),W/2,31,WHITE);
        g.drawCenteredString(font,timer(),W/2,44,0xffe6e9f1);
        if(c.camera()){
            PhoneLook.pill(g,148,25,48,74,5,0xa9dfe8f3);
            PhoneLook.pill(g,149,26,46,72,4,0xff202738);
            PhoneImages.localVideo(g,150,28,44,69);
            PhoneLook.pill(g,168,88,24,8,4,0xb0161922);
            PhoneLook.pill(g,184,90,4,4,2,0xff64e486);
            PhoneLook.pill(g,175,91,6,2,1,0xeaffffff);
        }
        if(c.speaker()||c.remoteSpeaker()){
            PhoneLook.pill(g,17,185,W-34,16,8,0xda973544);
            g.drawCenteredString(font,fit(tr("Громкая связь: слышно рядом","Speaker: audible nearby"),W-47),W/2,189,WHITE);
        }
        g.drawManaged(()->{
            videoCircle(g,19,37,11,Icon.MINIMISE,0xb6363b46,mx,my,()->go(Page.HOME));
            videoCircle(g,28,229,13,Icon.MIC,c.mute()?0xffd64b57:0x92454b55,mx,my,()->PhoneClient.switchCall("mute",!c.mute()));
            videoCircle(g,66,229,13,Icon.SPEAKER,c.speaker()?0xff007aff:0x92454b55,mx,my,()->PhoneClient.switchCall("speaker",!c.speaker()));
            videoCircle(g,103,229,13,Icon.VIDEO,c.camera()?0x92454b55:0xffd64b57,mx,my,()->PhoneClient.switchCall("camera",!c.camera()));
            videoCircle(g,140,229,13,Icon.SWITCH,0x92454b55,mx,my,PhoneClient::flipCamera);
            videoCircle(g,178,229,13,Icon.CLOSE,0x92454b55,mx,my,()->PhoneClient.switchCall("video",false));
            videoCircle(g,W/2,274,16,Icon.HANGUP,0xffff453a,mx,my,()->PhoneClient.callCommand("end"));
        });
        g.drawCenteredString(font,tr("Микр.","Mic"),28,244,WHITE);
        g.drawCenteredString(font,tr("Звук","Audio"),66,244,WHITE);
        g.drawCenteredString(font,fit(tr("Камера","Camera"),36),103,244,WHITE);
        g.drawCenteredString(font,tr("Смена","Flip"),140,244,WHITE);
        g.drawCenteredString(font,tr("Аудио","Voice"),178,244,WHITE);
    }

    private void videoCircle(GuiGraphics g,int cx,int cy,int r,Icon glyph,int tint,int mx,int my,Runnable action){
        addHit(cx-r,cy-r,r*2,r*2,action);
        int dx=mx-cx,dy=my-cy;
        int color=dx*dx+dy*dy<r*r?brighten(tint):tint;
        PhoneLook.pill(g,cx-r,cy-r,r*2,r*2,r,PhoneLook.blend(color,0xffe4edf5,.19));
        PhoneLook.pill(g,cx-r+1,cy-r+1,r*2-2,r*2-2,r-1,color);
        icon(g,glyph,cx-8,cy-8,WHITE);
    }

    private void adjustCallVolume(double step){
        settings.callVolume=bound(settings.callVolume+step,0,1);PhoneSettings.save();
    }
    private static String timer(){
        long age=PhoneClient.callStarted<=0?0:Math.max(0,(System.currentTimeMillis()-PhoneClient.callStarted)/1000);
        return String.format(Locale.ROOT,"%02d:%02d",age/60,age%60);
    }

    private static final int PHOTO_GRID_TOP=62,PHOTO_TILE=67,PHOTO_GAP=2;
    private static final int CAMERA_PREVIEW_TOP=22,CAMERA_PREVIEW_BOTTOM=229;

    private void camera(GuiGraphics g,int mx,int my){
        photoChrome();
        PhoneClient.previewCamera(true);
        g.fill(0,0,W,H,0xff08090b);
        if(!PhoneImages.viewfinder(g,0,CAMERA_PREVIEW_TOP,W,CAMERA_PREVIEW_BOTTOM-CAMERA_PREVIEW_TOP))
            g.drawCenteredString(font,tr("Наводим камеру…","Opening camera…"),W/2,126,0xffaeb2bc);
        g.fillGradient(0,CAMERA_PREVIEW_TOP,W,62,0x99050910,0x00050910);
        g.drawString(font,"Esc",11,34,WHITE,false);
        String lens=PhoneMedia.front()?tr("ПЕРЕДНЯЯ","FRONT"):tr("ОСНОВНАЯ","REAR");
        PhoneLook.pill(g,W/2-42,28,84,16,8,0xaa101318);
        g.drawCenteredString(font,lens,W/2,32,WHITE);
        g.fillGradient(0,197,W,CAMERA_PREVIEW_BOTTOM,0x0007090e,0x9107090e);
        PhoneLook.pill(g,W/2-24,204,48,18,9,0xc4151a20);
        g.drawCenteredString(font,zoomLabel(),W/2,209,WHITE);
        PhoneLook.pill(g,W/2-24,231,48,14,7,0xff1b1b1e);
        g.drawCenteredString(font,tr("ФОТО","PHOTO"),W/2,234,0xffffd754);

        var recent=PhoneGallery.recent();
        PhoneLook.pill(g,17,251,32,30,7,0xff2e3037);
        if(recent.isEmpty()||!images.thumbnail(g,PhoneGallery.get(recent.get(0)),19,253,28,26))
            icon(g,Icon.GALLERY,25,258,0xffe6e9ed);

        PhoneLook.pill(g,W/2-20,247,40,40,20,0xfffafafb);
        PhoneLook.pill(g,W/2-18,249,36,36,18,0xff08090b);
        PhoneLook.pill(g,W/2-16,251,32,32,16,0xfffafafb);
        PhoneLook.pill(g,W-48,251,30,30,15,0xff2e3037);
        icon(g,Icon.SWITCH,W-39,260,WHITE);
        g.drawCenteredString(font,"Tab",33,284,WHITE);
        g.drawCenteredString(font,tr("ЛКМ · Зум: колесо","LMB · Wheel: zoom"),W/2,284,WHITE);
        g.drawCenteredString(font,tr("ПКМ","RMB"),W-33,284,WHITE);
    }

    private String zoomLabel(){
        double zoom=PhoneMedia.zoom();
        return zoom==Math.rint(zoom)?((int)zoom)+"×":String.format(Locale.ROOT,"%.2f×",zoom);
    }

    private void gallery(GuiGraphics g,int mx,int my){
        boolean light=settings.light;
        int bg=light?0xfff9f9fb:0xff0f1014,accent=light?0xff006fe6:0xff69b1ff;
        int ink=light?0xff15161a:0xfffafafb,muted=light?0xff686a73:0xff9a9ca8;
        nameColor=ink;dimColor=muted;baseColor=bg;
        g.fill(0,0,W,H,bg);
        g.pose().pushPose();
        g.pose().translate(12,28,0);
        g.pose().scale(1.7f,1.7f,1);
        label(g,wallpaperGallery?tr("Выбор фото","Select photo"):tr("Фото","Photos"),0,0,ink);
        g.pose().popPose();
        if(wallpaperGallery) {
            button(g,W-49,25,38,23,tr("Назад","Back"),cardColor,mx,my,()->go(Page.WALLPAPER));
        } else {
            var camera=addHit(W-46,23,35,29,()->go(Page.CAMERA));
            PhoneLook.pill(g,W-46,23,35,28,14,camera.has(mx,my)?(light?0xffdbeaff:0xff323e59):(light?0xffeaf0fb:0xff232c40));
            icon(g,Icon.CAMERA,W-37,29,accent);
        }
        List<PhoneGallery.Entry> list=album();
        label(g,(favoritesOnly?tr("Избранное","Favorites"):tr("Медиатека","Library"))+" · "+list.size(),12,49,muted);
        galleryOffset=clamp(galleryOffset/3*3,0,Math.max(0,((list.size()+2)/3-3)*3));
        if(list.isEmpty())g.drawCenteredString(font,favoritesOnly?tr("Нет избранных фото","No favorites yet"):
                tr("Здесь будут твои снимки","Your photos will appear here"),W/2,142,muted);
        for(int i=0;i<9&&galleryOffset+i<list.size();i++){
            var entry=list.get(galleryOffset+i);
            int x=1+(i%3)*(PHOTO_TILE+PHOTO_GAP),y=PHOTO_GRID_TOP+(i/3)*(PHOTO_TILE+PHOTO_GAP);
            int size=i%3==2?PHOTO_TILE-1:PHOTO_TILE;
            var hit=addHit(x,y,size,PHOTO_TILE,()->{albumEntry=entry;photoZoom=false;});
            g.fill(x,y,x+size,y+PHOTO_TILE,light?0xffe8e8ed:0xff23242a);
            images.thumbnail(g,PhoneGallery.get(entry),x,y,size,PHOTO_TILE);
            if(hit.has(mx,my))g.fill(x,y,x+size,y+PHOTO_TILE,0x21ffffff);
            if(entry.favorite()){
                PhoneLook.pill(g,x+3,y+PHOTO_TILE-15,14,12,5,0xa3111420);
                label(g,"★",x+5,y+PHOTO_TILE-13,0xfffafafa);
            }
        }
        g.fill(0,269,W,292,bg);
        g.fill(0,269,W,270,light?0xffdedee5:0xff2f3038);
        galleryTab(g,22,93,tr("Все фото","All photos"),!favoritesOnly,mx,my,accent,muted,()->{favoritesOnly=false;galleryOffset=0;});
        galleryTab(g,113,184,tr("Избранное","Favorites"),favoritesOnly,mx,my,accent,muted,()->{favoritesOnly=true;galleryOffset=0;});
    }

    private void galleryTab(GuiGraphics g,int left,int right,String text,boolean active,int mx,int my,int accent,int muted,Runnable action){
        var hit=addHit(left,271,right-left,20,action);
        if(active||hit.has(mx,my))PhoneLook.pill(g,left,273,right-left,15,7,settings.light?0xffe6effc:0xff233454);
        g.drawCenteredString(font,fit(text,right-left-5),(left+right)/2,277,active?accent:muted);
    }

    private List<PhoneGallery.Entry> album(){
        return PhoneGallery.recent().stream().filter(e->!favoritesOnly||e.favorite()).toList();
    }

    private void photo(GuiGraphics g,int mx,int my){
        boolean fresh=albumEntry==null&&preview.isEmpty()&&!PhoneClient.stagedPhoto.isEmpty();
        if(albumEntry!=null){
            UUID opened=albumEntry.id();
            albumEntry=PhoneGallery.recent().stream().filter(e->e.id().equals(opened)).findFirst().orElse(null);
            if(albumEntry==null)return;
        }
        String data=albumEntry!=null?PhoneGallery.get(albumEntry):fresh?PhoneClient.stagedPhoto:preview;
        photoChrome();
        g.fill(0,0,W,H,0xff08090b);
        if(fresh){
            PhoneClient.previewCamera(false);
            if(!shownCapture.equals(data)){shownCapture=data;shutterFlash=System.currentTimeMillis();}
        }
        boolean shown=photoZoom?images.zoom(g,data,0,22,W,218):images.draw(g,data,0,22,W,218);
        if(!shown)g.drawCenteredString(font,tr("Загрузка снимка…","Loading photo…"),W/2,127,0xffaeb2bc);
        g.fillGradient(0,20,W,68,0xbe08090c,0x0008090c);
        g.fillGradient(0,209,W,244,0x0008090c,0xbc08090c);
        addHit(0,47,W,192,()->photoZoom=!photoZoom);
        photoBack(g,10,26,0xcc23252e,mx,my,this::closePhoto);
        String caption=fresh?tr("Новый снимок","New photo"):albumEntry!=null?
                PHOTO_TIME.format(Instant.ofEpochMilli(albumEntry.time())):tr("Снимок","Photo");
        PhoneLook.pill(g,48,29,110,15,7,0xa5101318);
        g.drawCenteredString(font,fit(caption,102),W/2,33,WHITE);
        if(photoZoom){
            PhoneLook.pill(g,W-43,30,29,14,7,0xc620242c);
            g.drawCenteredString(font,"2×",W-28,33,WHITE);
        }

        if(wallpaperGallery&&albumEntry!=null){
            photoArrow(g,43,219,false,mx,my,()->adjacentPhoto(-1));
            photoArrow(g,W-43,219,true,mx,my,()->adjacentPhoto(1));
            if(!data.isBlank()&&!PhoneWallpaper.busy())
                button(g,20,255,W-40,25,tr("Поставить на обои","Use as wallpaper"),PRIMARY,mx,my,()->{
                    if(PhoneWallpaper.importGallery(data)){
                        closePhoto();
                        go(Page.WALLPAPER);
                    }
                });
            return;
        }

        boolean attachment=previous==Page.CHAT&&PhoneClient.selected!=null&&(fresh||albumEntry!=null&&page==Page.GALLERY);
        if(albumEntry!=null){
            photoArrow(g,43,219,false,mx,my,()->adjacentPhoto(-1));
            photoArrow(g,W-43,219,true,mx,my,()->adjacentPhoto(1));
            var fav=addHit(W/2-16,244,32,38,()->PhoneGallery.favorite(albumEntry));
            PhoneLook.pill(g,W/2-15,246,30,30,15,fav.has(mx,my)?0xff414756:0xf0272b35);
            g.drawCenteredString(font,albumEntry.favorite()?"★":"☆",W/2,257,WHITE);
            photoCaption(g,tr("Избранное","Favorite"),W/2);
            var delete=addHit(W-53,244,53,40,()->{
                PhoneGallery.delete(albumEntry);closePhoto();
            });
            PhoneLook.pill(g,W-49,246,30,30,15,delete.has(mx,my)?0xffa64b59:0xf045262e);
            trashGlyph(g,W-40,253,0xffffc2c8);
            photoCaption(g,tr("Удалить","Delete"),W-34);
        }else if(!fresh&&!data.isBlank()){
            photoAction(g,W-34,261,Icon.GALLERY,mx,my,()->{
                PhoneGallery.save(data);PhoneClient.notice(tr("Снимок сохранён","Photo saved"));
            });
            photoCaption(g,tr("Сохранить","Save"),W-34);
        }

        if(!data.isBlank()){
            int cx=albumEntry!=null||!fresh?34:W/2;
            var share=addHit(cx-25,244,50,43,()->{
                if(attachment){
                    if(PhoneClient.share(data)){
                        closePhoto();messageOffset=0;go(Page.CHAT);
                    }else PhoneClient.notice(tr("Дождись завершения отправки фото","Wait for the current photo transfer"));
                }else {
                    pendingShare=data;photoSelecting=true;listOffset=0;search="";PhoneClient.refresh();
                }
            });
            PhoneLook.pill(g,cx-15,246,30,30,15,share.has(mx,my)?0xff3f8df5:0xff1673e8);
            shareGlyph(g,cx-8,252,WHITE);
            photoCaption(g,attachment?tr("В чат","To chat"):tr("Поделиться","Share"),cx);
        }
    }

    private void closePhoto(){
        albumEntry=null;
        if(!preview.isEmpty())preview="";
        else if(!PhoneClient.stagedPhoto.isEmpty())PhoneClient.stagedPhoto="";
        photoZoom=false;
    }

    private void photoChrome(){
        nameColor=0xfffafafb;dimColor=0xffb0b3bd;baseColor=0xff08090b;
    }

    private void photoCaption(GuiGraphics g,String caption,int cx){
        g.drawCenteredString(font,fit(caption,64),cx,281,0xfff1f2f7);
    }

    private void photoBack(GuiGraphics g,int x,int y,int tint,int mx,int my,Runnable action){
        var hit=addHit(x,y,24,24,action);
        PhoneLook.pill(g,x,y,24,24,12,hit.has(mx,my)?0xdd4c5060:tint);
        photoChevron(g,x+8,y+7,false,WHITE);
    }

    private void photoArrow(GuiGraphics g,int cx,int y,boolean forward,int mx,int my,Runnable action){
        var hit=addHit(cx-15,y,30,20,action);
        PhoneLook.pill(g,cx-15,y,30,20,10,hit.has(mx,my)?0xdd414756:0xb423252d);
        photoChevron(g,cx-4,y+5,forward,WHITE);
    }

    private static void photoChevron(GuiGraphics g,int x,int y,boolean forward,int color){
        for(int k=0;k<5;k++){
            int step=forward?k:4-k;
            g.fill(x+step,y+k,x+step+2,y+k+1,color);
            g.fill(x+step,y+9-k,x+step+2,y+10-k,color);
        }
    }

    private void photoAction(GuiGraphics g,int cx,int cy,Icon glyph,int mx,int my,Runnable action){
        var hit=addHit(cx-16,cy-16,32,32,action);
        PhoneLook.pill(g,cx-15,cy-15,30,30,15,hit.has(mx,my)?0xff4a4b54:0xff282a32);
        icon(g,glyph,cx-8,cy-8,WHITE);
    }

    private static void shareGlyph(GuiGraphics g,int x,int y,int color){
        g.fill(x+7,y,x+9,y+10,color);
        g.fill(x+5,y+2,x+7,y+4,color);g.fill(x+9,y+2,x+11,y+4,color);
        g.fill(x+2,y+8,x+4,y+16,color);g.fill(x+12,y+8,x+14,y+16,color);
        g.fill(x+3,y+15,x+13,y+17,color);
    }

    private static void trashGlyph(GuiGraphics g,int x,int y,int color){
        g.fill(x+4,y,x+8,y+2,color);g.fill(x,y+3,x+12,y+5,color);
        g.fill(x+2,y+6,x+4,y+15,color);g.fill(x+8,y+6,x+10,y+15,color);
        g.fill(x+3,y+14,x+9,y+16,color);
    }

    private void adjacentPhoto(int delta){
        if(albumEntry==null)return;
        var list=album();if(list.isEmpty())return;
        int i=0;while(i<list.size()&&!Objects.equals(list.get(i).id(),albumEntry.id()))i++;
        albumEntry=list.get(clamp(i+delta,0,list.size()-1));photoZoom=false;
    }

    private void inbox(GuiGraphics g,int mx,int my){
        title(g,tr("Уведомления","Notifications"),tr("Недавние звонки и сообщения","Recent calls and messages"));
        int yy=59;
        for(var c:PhoneClient.contacts){
            if(c.unread()<=0||yy>133)continue;
            button(g,M,yy,W-2*M,20,fit(name(c),W-70)+" · "+c.unread(),PRIMARY,mx,my,()->openChat(c.id()));
            yy+=23;
        }
        List<PhoneClient.Recent> calls=PhoneClient.recents;
        int cap=Math.max(1,(273-yy)/24);
        listOffset=clamp(listOffset,0,Math.max(0,calls.size()-cap));
        for(int i=0;i<cap&&listOffset+i<calls.size();++i){
            var call=calls.get(listOffset+i);
            click(g,M,yy,W-2*M,21,cardColor,mx,my,()->{PhoneClient.history(call.peer());go(Page.CONTACT);});
            label(g,fit(call.name(),W-93),M+5,yy+6,nameColor);
            label(g,(call.video()?"▣ ":"♪ ")+time(call.time())+" "+callStatus(call.state()),W-83,yy+6,dimColor);
            yy+=24;
        }
        if(yy==59)g.drawCenteredString(font,tr("Пока ничего нового","You're all caught up"),W/2,108,dimColor);
    }
    private static String callStatus(String status){
        return switch(status.toLowerCase(Locale.ROOT)){
            case "busy" -> tr("занят","busy");case "unavailable","unconnected" -> tr("нет","off");
            case "rejected","declined" -> tr("откл.","decl.");
            case "missed","timeout" -> tr("проп.","missed");default -> "";
        };
    }

    private record SettingRow(String label,String value,Runnable action,Runnable decrease,Runnable increase) {}
    private List<SettingRow> settingRows(){
        return List.of(
          toggle(tr("Светлая тема","Light theme"),settings.light,()->settings.light=!settings.light),
          new SettingRow(tr("Обои","Wallpaper"),wallpaperName(),()->go(Page.WALLPAPER),null,null),
          slider(tr("Размер","Size"),settings.scale,.05,.75,1.2,v->settings.scale=v),
          slider(tr("По горизонтали","Horizontal"),settings.offsetX,.025,-.15,.15,v->settings.offsetX=v),
          slider(tr("По вертикали","Vertical"),settings.offsetY,.02,-.10,.10,v->settings.offsetY=v),
          slider(tr("Анимации","Animations"),settings.animation,.1,0,1,v->settings.animation=v),
          slider(tr("Яркость","Brightness"),settings.brightness,.05,.35,1.2,v->settings.brightness=v),
          slider(tr("Уведомления","Notifications"),settings.ringVolume,.1,0,1,v->settings.ringVolume=v),
          slider(tr("Громкость звонка","Call volume"),settings.callVolume,.1,0,1,v->settings.callVolume=v),
          setting(tr("Мелодия звонка","Ringtone"),Integer.toString(settings.ringtone+1),()->{
              settings.ringtone=(settings.ringtone+1)%3;PhoneClient.sound("ring");
          }),
          toggle(tr("Без звука","Silent mode"),settings.silent,()->settings.silent=!settings.silent),
          toggle(tr("Не беспокоить","Do not disturb"),settings.doNotDisturb,()->settings.doNotDisturb=!settings.doNotDisturb),
          setting(tr("Качество фото","Photo quality"),quality(settings.photoQuality),()->settings.photoQuality=(settings.photoQuality+1)%3),
          setting(tr("Видео до","Video limit"),videoQuality(settings.videoQuality),()->settings.videoQuality=(settings.videoQuality+1)%3),
          toggle(tr("Зеркальное селфи","Mirror selfies"),settings.mirror,()->settings.mirror=!settings.mirror),
          toggle(tr("Совместимая камера","Compatibility camera"),settings.compatibleCamera,()->settings.compatibleCamera=!settings.compatibleCamera),
          toggle(tr("Сохранять входящие фото","Save incoming photos"),settings.autoPhotos,()->settings.autoPhotos=!settings.autoPhotos),
          toggle(tr("Принимать звонки","Allow calls"),settings.allowCalls,()->{
              settings.allowCalls=!settings.allowCalls;updatePrivacy();
          }),
          toggle(tr("Принимать сообщения","Allow messages"),settings.allowMessages,()->{
              settings.allowMessages=!settings.allowMessages;updatePrivacy();
          }),
          toggle(tr("Статус прочтения","Read receipts"),settings.readReceipts,()->{
              settings.readReceipts=!settings.readReceipts;updatePrivacy();
          }),
          new SettingRow(tr("Версия","Version"),"1.0.0-beta.5",null,null,null),
          new SettingRow(tr("Сервер","Server"),Minecraft.getInstance().getConnection()==null?tr("Нет связи","Offline"):tr("На связи","Connected"),null,null,null),
          new SettingRow("Simple Voice Chat",PhoneClient.voiceAvailable?tr("Подключён","Connected"):tr("Недоступен","Unavailable"),null,null,null),
          new SettingRow(tr("Галерея","Gallery"),Integer.toString(PhoneGallery.count()),null,null,null)
        );
    }
    private void updatePrivacy(){PhoneClient.privacy(settings.allowCalls,settings.allowMessages,settings.readReceipts);}
    private SettingRow setting(String key,String value,Runnable change){return new SettingRow(key,value,()->{change.run();PhoneSettings.save();},null,null);}
    private SettingRow toggle(String key,boolean value,Runnable change){return setting(key,value?tr("Вкл.","On"):tr("Выкл.","Off"),change);}
    private SettingRow slider(String key,double value,double step,double min,double max,DoubleConsumer change){
        return new SettingRow(key,percentage(value),null,
          ()->{change.accept(bound(value-step,min,max));PhoneSettings.save();},
          ()->{change.accept(bound(value+step,min,max));PhoneSettings.save();});
    }
    private void settings(GuiGraphics g,int mx,int my){
        title(g,tr("Настройки","Settings"),tr("Телефон и конфиденциальность","Device and privacy"));
        var entries=settingRows();int n=8; settingsOffset=clamp(settingsOffset,0,Math.max(0,entries.size()-n));
        for(int i=0;i<n&&settingsOffset+i<entries.size();i++){
            var s=entries.get(settingsOffset+i);int yy=56+i*25;
            if(s.action()!=null)click(g,M,yy,W-2*M,22,cardColor,mx,my,s.action());
            else rounded(g,M,yy,W-2*M,22,cardColor);
            if(s.decrease()!=null){
                label(g,fit(s.label(),105),M+5,yy+7,nameColor);
                button(g,124,yy+3,17,16,"−",panelColor,mx,my,s.decrease());
                g.drawCenteredString(font,fit(s.value(),33),158,yy+7,nameColor);
                button(g,176,yy+3,17,16,"+",panelColor,mx,my,s.increase());
            } else {
                String v=fit(s.value(),115);
                int start=189-font.width(v);
                label(g,fit(s.label(),start-M-11),M+5,yy+7,nameColor);
                label(g,v,start,yy+7,dimColor);
            }
        }
        button(g,M,258,89,18,"↑",cardColor,mx,my,()->settingsOffset=Math.max(0,settingsOffset-1));
        button(g,106,258,89,18,"↓",cardColor,mx,my,()->settingsOffset++);
    }

    private String wallpaperName(){
        if(settings.wallpaper==PhoneWallpaper.CUSTOM)return tr("Своё фото","Custom photo");
        return tr("Встроенные","Built-in")+" "+(settings.wallpaper+1);
    }

    private void stepWallpaper(int direction){
        int count=PhoneWallpaper.count(), at=settings.wallpaper;
        if(at>=count)at=direction>0?count-1:0;
        settings.wallpaper=Math.floorMod(at+direction,count);
        PhoneSettings.save();
    }

    private void wallpaperSettings(GuiGraphics g,int mx,int my){
        title(g,tr("Обои","Wallpaper"),tr("Экран телефона","Phone background"));
        int previewWidth=92,x=(W-previewWidth)/2,y=57;
        rounded(g,x-3,y-3,previewWidth+6,143,cardColor);
        g.pose().pushPose();
        try{
            g.pose().translate(x,y,0);
            g.pose().scale(previewWidth/(float)W,previewWidth/(float)W,1);
            wallpaper(g);
        }finally{g.pose().popPose();}
        photoArrow(g,x-22,111,false,mx,my,()->stepWallpaper(-1));
        photoArrow(g,x+previewWidth+22,111,true,mx,my,()->stepWallpaper(1));
        g.drawCenteredString(font,wallpaperName(),W/2,202,nameColor);
        if(PhoneWallpaper.busy()){
            g.drawCenteredString(font,tr("Подготовка фото…","Preparing photo…"),W/2,240,dimColor);
        }else{
            button(g,M,216,W-2*M,20,tr("Выбрать файл…","Choose file…"),cardColor,mx,my,()->go(Page.WALLPAPER_FILE));
            button(g,M,240,W-2*M,20,tr("Выбрать из галереи","Choose from Photos"),cardColor,mx,my,()->{
                galleryOffset=0;favoritesOnly=false;
                go(Page.GALLERY);
                wallpaperGallery=true;
            });
        }
        button(g,M,264,W-2*M,17,tr("К настройкам","Back to Settings"),panelColor,mx,my,()->go(Page.SETTINGS));
    }

    private void wallpaperFile(GuiGraphics g,int mx,int my){
        title(g,tr("Фото с компьютера","Photo from computer"),tr("PNG или JPEG","PNG or JPEG"));
        label(g,tr("Вставь полный путь к фото","Paste the full path to the photo"),M,74,dimColor);
        if(PhoneWallpaper.busy()){
            g.drawCenteredString(font,tr("Подготовка фото…","Preparing photo…"),W/2,125,dimColor);
        }else{
            button(g,M,119,W-2*M,21,tr("Использовать фото","Use this photo"),PRIMARY,mx,my,()->PhoneWallpaper.selectPath(input.getValue()));
            if(PhoneWallpaper.hasDesktopPicker())
                button(g,M,147,W-2*M,21,tr("Обзор…","Browse…"),cardColor,mx,my,PhoneWallpaper::chooseFile);
        }
        label(g,tr("Или перетащи фото в окно","Or drop a photo into the window"),M,185,dimColor);
        button(g,M,264,W-2*M,17,tr("К обоям","Back to Wallpaper"),panelColor,mx,my,()->go(Page.WALLPAPER));
    }

    @Override public void onFilesDrop(List<Path> files){
        if(page!=Page.WALLPAPER&&page!=Page.WALLPAPER_FILE)return;
        if(files.size()!=1){
            PhoneClient.notice(tr("Перетащи только одно фото","Drop just one photo"));
            return;
        }
        PhoneWallpaper.selectPath(files.get(0));
    }

    private void fullMessage(GuiGraphics g,int mx,int my){
        title(g,tr("Сообщение","Message"),PhoneClient.name(PhoneClient.selected));
        var lines=font.split(Component.literal(fullMessage),W-2*M-9);int limit=17;
        fullOffset=clamp(fullOffset,0,Math.max(0,lines.size()-limit));
        rounded(g,M,55,W-2*M,194,panelColor);
        for(int i=0;i<limit&&fullOffset+i<lines.size();i++)
            g.drawString(font,lines.get(fullOffset+i),M+5,60+i*11,nameColor,false);
        button(g,M,256,W-2*M,19,tr("К переписке","Back to chat"),cardColor,mx,my,()->fullMessage="");
    }

    private void go(Page next){
        if(page==next)return;
        if(page==Page.GALLERY&&wallpaperGallery){
            wallpaperGallery=false;
            closePhoto();
        }
        aimDrag=swipeActive=false;
        if(next==Page.LOCK)PhoneClient.sound("lock");
        else if(page==Page.LOCK)PhoneClient.sound("unlock");
        if(page==Page.CAMERA){PhoneCameraInput.release(this);PhoneClient.previewCamera(false);}
        if(page==Page.CALL)images.clearVideos();
        if(page==Page.CHAT){stopTyping();chatAttachments=false;}
        if(next==Page.CAMERA)PhoneClient.previewCamera(true);
        if(next==Page.INBOX)PhoneClient.requestRecents();
        if(next==Page.CONTACTS||next==Page.THREADS||next==Page.PHONE)PhoneClient.refresh();
        if(next!=Page.CALL&&next!=Page.HOME&&next!=Page.LOCK)previous=page;
        page=next;listOffset=0;fullMessage="";typedNotice="";search="";
        if(field==Field.SEARCH)input.setValue("");
        transitionSince=System.currentTimeMillis();
    }

    private void homePill(GuiGraphics g,int mx,int my){
        var hit=addHit(61,284,84,20,()->{if(page==Page.LOCK)go(Page.HOME);else if(page==Page.HOME)go(Page.LOCK);else resetHome();});
        rounded(g,77,294,52,4,hit.has(mx,my)?(settings.light?PRIMARY:SKY):dimColor);
    }
    private void resetHome(){
        preview="";albumEntry=null;photoSelecting=false;pendingShare="";
        PhoneClient.stagedPhoto="";
        go(Page.HOME);
    }
    private boolean back(){
        if(page==Page.CHAT&&chatAttachments){chatAttachments=false;return true;}
        if(photoSelecting){photoSelecting=false;pendingShare="";return true;}
        if(albumEntry!=null||!preview.isEmpty()||!fullMessage.isEmpty()){albumEntry=null;preview="";fullMessage="";photoZoom=false;return true;}
        if(!PhoneClient.stagedPhoto.isEmpty()){PhoneClient.stagedPhoto="";return true;}
        switch(page){
            case LOCK, HOME -> {onClose();return true;}
            case CHAT -> go(Page.THREADS);
            case CONTACT -> go(previous==Page.PHONE?Page.PHONE:Page.CONTACTS);
            case GALLERY -> go(wallpaperGallery?Page.WALLPAPER:previous==Page.CHAT?Page.CHAT:Page.HOME);
            case CAMERA -> go(previous==Page.CHAT?Page.CHAT:Page.HOME);
            case WALLPAPER -> go(Page.SETTINGS);
            case WALLPAPER_FILE -> go(Page.WALLPAPER);
            default -> go(Page.HOME);
        }
        return true;
    }

    private PhoneClient.Contact selectedContact(){
        UUID p=PhoneClient.selected;
        for(var c:PhoneClient.contacts)if(c.id().equals(p))return c;
        if(PhoneClient.lookupResult!=null&&PhoneClient.lookupResult.id().equals(p))return PhoneClient.lookupResult;
        return null;
    }
    private static String name(PhoneClient.Contact c){return c.alias().isBlank()?c.name():c.alias();}
    private int unreadCount(){
        int n=0;for(var c:PhoneClient.contacts)n+=Math.max(0,c.unread());return Math.min(99,n);
    }
    private void title(GuiGraphics g,String title,String detail){
        label(g,fit(title,W-2*M),M,26,nameColor);
        if(!detail.isEmpty())label(g,fit(detail,W-2*M),M,40,dimColor);
    }
    private void avatar(GuiGraphics g,UUID uuid,String name,int x,int y,int size){
        var connection=Minecraft.getInstance().getConnection();
        var player=connection==null?null:connection.getPlayerInfo(uuid);
        if(player!=null){
            var skin=player.getSkinLocation();
            g.blit(skin,x,y,size,size,8f,8f,8,8,64,64);
            g.blit(skin,x,y,size,size,40f,8f,8,8,64,64);
        }else{
            rounded(g,x,y,size,size,0xff4263a0);
            String initial=name.isBlank()?"?":new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.ROOT);
            g.drawCenteredString(font,initial,x+size/2,y+(size-8)/2,WHITE);
        }
    }
    private void label(GuiGraphics g,String s,int x,int y,int color){g.drawString(font,s,x,y,color,false);}
    private void button(GuiGraphics g,int x,int y,int w,int h,String s,int c,int mx,int my,Runnable act){
        click(g,x,y,w,h,c,mx,my,act);
        int color=(c==PRIMARY||c==DANGER||c==POSITIVE)?WHITE:nameColor;
        g.drawCenteredString(font,fit(s,w-5),x+w/2,y+(h-8)/2,color);
    }
    private void roundButton(GuiGraphics g,int x,int y,int w,int h,Icon icon,String text,int c,int mx,int my,Runnable act){
        click(g,x,y,w,h,c,mx,my,act);
        icon(g,icon,x+8,y+(h-16)/2,WHITE);
        label(g,fit(text,w-37),x+32,y+(h-8)/2,WHITE);
    }
    private void click(GuiGraphics g,int x,int y,int w,int h,int c,int mx,int my,Runnable act){
        var hit=addHit(x,y,w,h,act);rounded(g,x,y,w,h,hit.has(mx,my)?brighten(c):c);
    }
    private Hit addHit(int x,int y,int w,int h,Runnable action){Hit hit=new Hit(x,y,w,h,action);hits.add(hit);return hit;}
    private static void rounded(GuiGraphics g,int x,int y,int w,int h,int c){
        int r=Math.min(4,Math.min(w,h)/2);
        g.fill(x+r,y,x+w-r,y+h,c); g.fill(x,y+r,x+r,y+h-r,c); g.fill(x+w-r,y+r,x+w,y+h-r,c);
        if(r>=3){g.fill(x+1,y+2,x+r,y+r,c);g.fill(x+w-r,y+2,x+w-1,y+r,c);
            g.fill(x+1,y+h-r,x+r,y+h-2,c);g.fill(x+w-r,y+h-r,x+w-1,y+h-2,c);
            g.fill(x+2,y+1,x+3,y+2,c);g.fill(x+w-3,y+1,x+w-2,y+2,c);
            g.fill(x+2,y+h-2,x+3,y+h-1,c);g.fill(x+w-3,y+h-2,x+w-2,y+h-1,c);
        }
    }
    private static void icon(GuiGraphics g,Icon i,int x,int y,int c){
        switch(i){
            case PHONE -> {
                g.fill(x+1,y+1,x+6,y+6,c);g.fill(x+3,y+6,x+6,y+10,c);g.fill(x+5,y+9,x+11,y+12,c);g.fill(x+9,y+10,x+15,y+15,c);
            }
            case CHAT -> {
                rounded(g,x,y+1,16,12,c);g.fill(x+3,y+11,x+6,y+15,c);g.fill(x+4,y+5,x+12,y+7,0xff2c639f);g.fill(x+4,y+8,x+10,y+9,0xff2c639f);
            }
            case CONTACT -> {
                rounded(g,x+5,y,7,8,c);rounded(g,x+1,y+9,15,7,c);
            }
            case CAMERA -> {
                rounded(g,x,y+4,16,11,c);g.fill(x+4,y+2,x+10,y+5,c);rounded(g,x+5,y+6,7,7,0xff437ba6);
            }
            case GALLERY -> {
                rounded(g,x,y,16,16,c);g.fill(x+3,y+3,x+6,y+6,0xff8e5ebe);
                g.fill(x+4,y+11,x+13,y+13,0xff8e5ebe);g.fill(x+8,y+7,x+11,y+12,0xff8e5ebe);
            }
            case VIDEO -> {
                rounded(g,x,y+3,10,10,c);g.fill(x+10,y+6,x+13,y+11,c);g.fill(x+13,y+4,x+16,y+13,c);
            }
            case SETTINGS -> {
                rounded(g,x+1,y+1,14,14,c);g.fill(x+6,y-1,x+10,y+17,c);g.fill(x-1,y+6,x+17,y+10,c);
                rounded(g,x+5,y+5,6,6,0xff41628a);
            }
            case MIC -> {
                rounded(g,x+6,y+1,4,9,c);g.fill(x+3,y+7,x+5,y+11,c);g.fill(x+11,y+7,x+13,y+11,c);
                g.fill(x+4,y+11,x+12,y+13,c);g.fill(x+7,y+12,x+9,y+15,c);g.fill(x+5,y+14,x+11,y+15,c);
            }
            case SPEAKER -> {
                g.fill(x+1,y+6,x+5,y+10,c);g.fill(x+5,y+4,x+7,y+12,c);g.fill(x+7,y+2,x+9,y+14,c);
                g.fill(x+10,y+6,x+12,y+10,c);g.fill(x+12,y+4,x+14,y+6,c);
                g.fill(x+14,y+6,x+16,y+10,c);g.fill(x+12,y+10,x+14,y+12,c);
            }
            case SWITCH -> {
                g.fill(x+2,y+5,x+13,y+7,c);g.fill(x+10,y+3,x+12,y+5,c);g.fill(x+12,y+4,x+14,y+5,c);
                g.fill(x+12,y+7,x+14,y+8,c);g.fill(x+10,y+8,x+12,y+9,c);
                g.fill(x+3,y+10,x+14,y+12,c);g.fill(x+4,y+8,x+6,y+10,c);g.fill(x+2,y+9,x+4,y+10,c);
                g.fill(x+2,y+12,x+4,y+13,c);g.fill(x+4,y+13,x+6,y+14,c);
            }
            case CLOSE -> {
                for(int k=3;k<13;k++){g.fill(x+k,y+k,x+k+2,y+k+1,c);g.fill(x+14-k,y+k,x+16-k,y+k+1,c);}
            }
            case MINIMISE -> g.fill(x+4,y+8,x+12,y+10,c);
            case HANGUP -> {
                g.fill(x+2,y+6,x+14,y+9,c);g.fill(x+4,y+5,x+12,y+6,c);
                rounded(g,x+1,y+8,5,4,c);rounded(g,x+10,y+8,5,4,c);
            }
            default -> {
                g.fill(x+1,y+7,x+15,y+10,c);
                g.fill(x+7,y+1,x+10,y+15,c);
            }
        }
    }
    private static int brighten(int c){
        return (c&0xff000000)|((Math.min(255,((c>>16)&255)+22))<<16)|((Math.min(255,((c>>8)&255)+22))<<8)|Math.min(255,(c&255)+22);
    }
    private String fit(String s,int max){return font.plainSubstrByWidth(s==null?"":s,Math.max(max,1));}
    private static int clamp(int n,int min,int max){return Math.min(max,Math.max(min,n));}
    private static double bound(double n,double min,double max){return Math.min(max,Math.max(min,n));}
    private static String percentage(double n){return Math.round(n*100)+"%";}
    private static String quality(int q){return q==0?tr("Экономное","Economy"):q==1?tr("Обычное","Normal"):tr("Высокое","High");}
    private static String videoQuality(int q){
        return switch(q){case 0->"360×640 · 30 FPS";case 2->"720×1280 · 60 FPS";default->"540×960 · 30 FPS";};
    }
    private static String time(long epoch){return epoch<=0?"—":MESSAGE_TIME.format(Instant.ofEpochMilli(epoch));}
    private static String clock(){
        var level=Minecraft.getInstance().level;long n=level==null?0:Math.floorMod(level.getDayTime(),24000);
        return String.format(Locale.ROOT,"%02d:%02d",(n/1000+6)%24,(n%1000)*60/1000);
    }

    @Override public boolean mouseClicked(double mx,double my,int key){
        if(liveCameraPage())return true; // Active viewfinder input is routed through MouseHandler.
        var p=PhoneDisplay.pointer(mx,my);
        if(key==1)return back();
        if(key!=0)return true;
        if(p.x()<0||p.y()<0){
            aimDrag=videoPage();
            swipeActive=false;
            return true;
        }
        if(input.isVisible()&&input.mouseClicked(p.x(),p.y(),key)){setFocused(input);return true;}
        if(input.isFocused()){input.setFocused(false);setFocused(null);}
        for(int i=hits.size()-1;i>=0;i--){
            var hit=hits.get(i);
            if(hit.has(p.x(),p.y())){PhoneClient.sound("tap");hit.act().run();return true;}
        }
        aimDrag=videoPage();
        swipeY=p.y();swipeActive=true;return true;
    }
    @Override public boolean mouseReleased(double mx,double my,int button){
        var p=PhoneDisplay.pointer(mx,my);swipeActive=aimDrag=false;
        return input.isVisible()&&input.mouseReleased(p.x(),p.y(),button);
    }
    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        var p=PhoneDisplay.pointer(mx,my);
        if(input.isVisible()&&input.isFocused()){
            var prior=PhoneDisplay.pointer(mx-dx,my-dy);
            return input.mouseDragged(p.x(),p.y(),button,p.x()-prior.x(),p.y()-prior.y());
        }
        if(button==0&&aimDrag){
            var player=Minecraft.getInstance().player;
            if(player!=null&&allowsWorldMovement())player.turn(dx*1.7,dy*1.7);
            return true;
        }
        if(button==0&&swipeActive&&p.y()>=0&&Math.abs(p.y()-swipeY)>19){
            double movement=p.y()-swipeY;swipeY=p.y();
            if(page==Page.LOCK&&movement<0)go(Page.HOME);
            else scroll(movement>0?1:-1);
        }
        return true;
    }
    private void scroll(int direction){
        if(photoSelecting){listOffset=Math.max(0,listOffset-direction);return;}
        if(!fullMessage.isEmpty()){fullOffset=Math.max(0,fullOffset-direction);return;}
        if(albumEntry!=null){adjacentPhoto(-direction);return;}
        if(!preview.isEmpty()||!PhoneClient.stagedPhoto.isEmpty())return;
        switch(page){
            case CONTACTS,THREADS,PHONE,INBOX -> listOffset=Math.max(0,listOffset-direction);
            case CHAT -> messageOffset=Math.max(0,messageOffset+direction);
            case SETTINGS -> settingsOffset=Math.max(0,settingsOffset-direction);
            case GALLERY -> galleryOffset=Math.max(0,galleryOffset-direction*3);
            default -> {}
        }
    }
    @Override public boolean mouseScrolled(double mx,double my,double amount){
        var p=PhoneDisplay.pointer(mx,my);if(p.x()<0||p.y()<0)return true;
        scroll(amount>0?1:-1);return true;
    }
    @Override public boolean keyPressed(int key,int scancode,int mods){
        if(key==KEY_ESC)return back();
        if(!input.isFocused()&&PhoneClient.isToggleKey(key,scancode)){PhoneClient.toggle();return true;}
        if(key==KEY_TAB&&liveCameraPage()){
            Page from=previous;
            go(Page.GALLERY);
            if(from==Page.CHAT)previous=Page.CHAT;
            return true;
        }
        if(key==KEY_ENTER||key==KEY_KP_ENTER){
            if(field==Field.MESSAGE)sendText();
            else if(field==Field.WALLPAPER_PATH)PhoneWallpaper.selectPath(input.getValue());
            else if(field==Field.SEARCH&&input.isFocused())lookup();
            else if(field==Field.ALIAS&&PhoneClient.selected!=null)PhoneClient.contact(PhoneClient.selected,"rename",input.getValue(),true);
            return true;
        }
        super.keyPressed(key,scancode,mods);
        return true;
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void removed(){
        PhoneCameraInput.release(this);
        aimDrag=swipeActive=false;
        if(PhoneClient.retaining(this))return;
        dispose();
        PhoneClient.closed();
    }

    void dispose(){
        images.clear();stopTyping();PhoneClient.previewCamera(false);
    }
}
