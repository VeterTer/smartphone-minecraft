package dev.minephone;

/** Pure projective inverse for a textured GPU quad expressed in GUI coordinates. */
public final class DisplayMapping {
    public record Vertex(double x,double y,double inverseW) {}
    public record Quad(Vertex topLeft,Vertex topRight,Vertex bottomRight,Vertex bottomLeft) {}
    public record Point(double u,double v) {}
    private DisplayMapping(){}

    // Minecraft quad indices are 0,1,2 and 2,3,0. Attribute interpolation is reciprocal-W, not affine.
    public static Point coordinates(Quad q,double x,double y){
        if(q==null||!Double.isFinite(x)||!Double.isFinite(y))return null;
        Point first=triangle(q.topLeft,q.topRight,q.bottomRight,x,y,false);
        return first!=null?first:triangle(q.topLeft,q.bottomRight,q.bottomLeft,x,y,true);
    }
    private static Point triangle(Vertex a,Vertex b,Vertex c,double x,double y,boolean lower){
        double det=(b.y-c.y)*(a.x-c.x)+(c.x-b.x)*(a.y-c.y);
        if(!Double.isFinite(det)||Math.abs(det)<1e-8)return null;
        double u=((b.y-c.y)*(x-c.x)+(c.x-b.x)*(y-c.y))/det;
        double v=((c.y-a.y)*(x-c.x)+(a.x-c.x)*(y-c.y))/det;
        double w=1-u-v;
        if(u< -1e-8||v< -1e-8||w< -1e-8)return null;
        u*=a.inverseW; v*=b.inverseW; w*=c.inverseW;
        double total=u+v+w;
        if(!Double.isFinite(total)||total<=1e-8)return null;
        return new Point(clamp((lower?v:v+w)/total),clamp((lower?v+w:w)/total));
    }
    private static double clamp(double n){return Math.max(0,Math.min(1,n));}
}
