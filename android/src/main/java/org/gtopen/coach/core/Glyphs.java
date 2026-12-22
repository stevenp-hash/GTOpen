package org.gtopen.coach.core;

import java.util.*;

/** Closed alphabet OCR for upright rank and suit glyphs on light card faces. */
public final class Glyphs {
    private static final int W=24, H=32;
    private final Map<Character,float[]> shapes=new LinkedHashMap<>();

    public void learn(char ch, int[] argb, int width) {
        float[] mask=normalize(argb,width);
        if (mask!=null) shapes.put(ch,mask);
    }

    public char read(int[] argb, int width) {
        float[] mask=normalize(argb,width);
        if (mask==null) return '?';
        char match='?';
        double best=Double.MAX_VALUE, second=Double.MAX_VALUE;
        for (Map.Entry<Character,float[]> ref:shapes.entrySet()) {
            double diff=0;
            for (int i=0;i<mask.length;i++) {
                double d=mask[i]-ref.getValue()[i];
                diff+=d*d;
            }
            diff/=mask.length;
            if (diff<best) { second=best; best=diff; match=ref.getKey(); }
            else second=Math.min(second,diff);
        }
        return best<0.14 && second-best>0.018 ? match : '?';
    }

    private static boolean ink(int c) {
        return (c>>>24)>160 && (((c>>16)&255)+2*((c>>8)&255)+(c&255))<710;
    }
    private static float[] normalize(int[] p,int w) {
        int h=p.length/w, l=w,t=h,r=-1,b=-1,count=0;
        for (int y=0;y<h;++y) for (int x=0;x<w;++x) if (ink(p[y*w+x])) {
            l=Math.min(l,x); r=Math.max(r,x);
            t=Math.min(t,y); b=Math.max(b,y);
            count++;
        }
        if (r-l<3 || b-t<5 || count<12 || count>p.length*0.8) return null;
        float[] out=new float[W*H];
        for (int y=0;y<H;++y) for (int x=0;x<W;++x) {
            int hits=0;
            for (int i=0;i<2;i++) for (int j=0;j<2;j++) {
                int sx=l+(4*x+2*i+1)*(r-l+1)/(W*4);
                int sy=t+(4*y+2*j+1)*(b-t+1)/(H*4);
                if (ink(p[sy*w+sx])) ++hits;
            }
            out[y*W+x]=hits*0.25f;
        }
        return out;
    }
}
