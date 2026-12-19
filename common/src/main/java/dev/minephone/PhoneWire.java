package dev.minephone;

import com.google.gson.*;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

public final class PhoneWire {
    public static final int MAX_PACKET = 196_608, MAX_TEXT = 480, MAX_PHOTO = 42_000, MAX_FRAME = VideoProfile.MAX_JPEG;
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private PhoneWire() {}

    public static byte[] encode(JsonObject value) {
        byte[] payload=JSON.toJson(value).getBytes(StandardCharsets.UTF_8);
        if(payload.length>MAX_PACKET)throw new IllegalArgumentException("Phone data exceeds its limit");
        return payload;
    }

    public static JsonObject decode(byte[] bytes) {
        if(bytes==null || bytes.length<2 || bytes.length>MAX_PACKET) return null;
        try {
            String raw=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            int nesting=0;boolean quoted=false,escaped=false;
            for(int i=0;i<raw.length();i++){
                char c=raw.charAt(i);
                if(quoted){
                    if(escaped)escaped=false;
                    else if(c=='\\')escaped=true;
                    else if(c=='"')quoted=false;
                }else if(c=='"')quoted=true;
                else if((c=='{'||c=='[')&&++nesting>8)return null;
                else if((c=='}'||c==']')&&--nesting<0)return null;
            }
            if(quoted||nesting!=0)return null;
            JsonElement v=JsonParser.parseString(raw);
            return v.isJsonObject()?v.getAsJsonObject():null;
        } catch(Exception invalid){return null;}
    }

    public static JsonObject packet(String op) {
        var q=new JsonObject();q.addProperty("op",op);return q;
    }
    public static String text(JsonObject q,String key) {
        var v=q.get(key);
        return v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isString()?v.getAsString():"";
    }
    public static boolean flag(JsonObject q,String key){
        var v=q.get(key);
        return v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isBoolean()&&v.getAsBoolean();
    }
    public static UUID uuid(JsonObject q,String key){
        String v=text(q,key);
        if(v.length()!=36)return null;
        try {UUID id=UUID.fromString(v);return id.toString().equals(v)?id:null;}
        catch(IllegalArgumentException invalid){return null;}
    }

    /** Query only a player's real game nick, never a personal alias or an arbitrary ID. */
    public static String nickname(String raw){
        if(raw==null||raw.length()>96)return "";
        String name=raw.strip();
        if(name.startsWith("@"))name=name.substring(1);
        if(name.isEmpty()||name.length()>48)return "";
        return name.codePoints().allMatch(c->Character.isLetterOrDigit(c)||c=='_'||c=='-')?name:"";
    }

    public static String message(String input) {
        if(input.length()>MAX_TEXT*2) return "";
        String cleaned=input.replaceAll("[\\p{Cc}\\p{Cf}§]", " ").strip();
        return cleaned.codePointCount(0,cleaned.length())<=MAX_TEXT?cleaned:"";
    }

    /** Validate the baseline JPEG envelope and declared size before any native/image decoder sees it. */
    public static boolean jpeg(String b64,boolean video){return decodeJpeg(b64,video)!=null;}

    /** Return the already validated bytes so clients do not decode the same base64 again. */
    public static byte[] decodeJpeg(String b64,boolean video){
        int cap=video?MAX_FRAME:MAX_PHOTO, width=video?VideoProfile.MAX_WIDTH:1280, height=video?VideoProfile.MAX_HEIGHT:720;
        if(b64==null||b64.length()<32||b64.length()>4*((cap+2)/3))return null;
        final byte[] b;
        try {b=Base64.getDecoder().decode(b64);}
        catch(IllegalArgumentException invalid){return null;}
        if(b.length<24||b.length>cap||u(b,0)!=255||u(b,1)!=216||u(b,b.length-2)!=255||u(b,b.length-1)!=217)return null;
        boolean dimensions=false;
        for(int i=2;i+4<=b.length;){
            if(u(b,i++)!=255)return null;
            while(i<b.length&&u(b,i)==255)i++;
            if(i+3>b.length)return null;
            int marker=u(b,i++), n=(u(b,i)<<8)|u(b,i+1);
            if(n<2||i+n>b.length-2)return null;
            if(marker==0xda)return dimensions&&n>=6&&i+n<b.length-2?b:null;
            if(marker==0xc0){
                if(dimensions||n<11||u(b,i+2)!=8)return null;
                int h=(u(b,i+3)<<8)|u(b,i+4), w=(u(b,i+5)<<8)|u(b,i+6);
                int components=u(b,i+7);
                if(w<=0||w>width||h<=0||h>height||(components!=1&&components!=3)||n!=8+components*3)return null;
                dimensions=true;
            } else if(marker>=0xc0&&marker<=0xcf&&marker!=0xc4)return null;
            if(!(marker==0xc0||marker==0xc4||marker==0xdb||marker==0xdd||marker==0xfe||marker>=0xe0&&marker<=0xef))return null;
            i+=n;
        }
        return null;
    }
    private static int u(byte[] b,int i){return b[i]&255;}
}
