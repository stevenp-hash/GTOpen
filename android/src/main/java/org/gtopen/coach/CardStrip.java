package org.gtopen.coach;

import android.graphics.*;
import android.view.*;
import android.content.Context;
import org.gtopen.coach.core.*;

/** Reads this app's rendered card pixels, including when the table is in its own task. */
@android.annotation.SuppressLint("ViewConstructor") // Created in code with the deal and its owning window.
final class CardStrip extends View {
    private static final int[] INKS={0xff116548,0xff1959bc,0xffc12b48,0xff102132};
    private final Window window;
    private final Spot spot;
    private final Session session;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable capture=this::capture;
    private boolean scheduled;
    private int cell, pad;

    CardStrip(Context context, Window window, Spot spot) {
        super(context);
        this.window=window;
        this.spot=spot;
        session=(Session)context.getApplicationContext();
        StringBuilder label=new StringBuilder("Cards");
        for (int card:spot.cards) label.append(" ").append(Cards.display(card));
        setContentDescription(label);
    }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int width=MeasureSpec.getSize(widthSpec);
        cell=Math.max(12,Math.min(width/8,Math.round(58*getResources().getDisplayMetrics().density)));
        pad=(width-(7*cell+cell/2))/2;
        setMeasuredDimension(width,cell*3/2);
    }
    int left(int i) { return pad+i*cell+(i>=2?cell/2:0); }
    private void letter(Canvas c,String text,int x,int y,int w,int h,int color) {
        paint.setColor(color);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(Math.min(w*0.8f,h*0.96f));
        c.drawText(text,x+w/2f,y+(h-paint.ascent()-paint.descent())/2f,paint);
    }
    @Override protected void onDraw(Canvas c) {
        int half=getHeight()/2;
        for (int i=0;i<7;i++) {
            int x=left(i), gap=Math.max(1,cell/16);
            boolean known=i<spot.cards.length;
            paint.setColor(known ? 0xfff5f7f6 : 0xff25464a);
            c.drawRoundRect(x+gap,0,x+cell-gap,half*2,cell/8f,cell/8f,paint);
            if (!known) continue;
            int v=spot.cards[i], suit=v%4;
            int color=INKS[suit];
            letter(c,""+Cards.RANK.charAt(v/4),x,0,cell,half,color);
            letter(c,""+Cards.SYMBOL.charAt(suit),x,half,cell,half,color);
        }
        if (!scheduled && session.seen==null && session.ending()==null) {
            scheduled=true;
            postOnAnimation(capture);
        }
    }
    @Override protected void onDetachedFromWindow() {
        removeCallbacks(capture);
        super.onDetachedFromWindow();
    }

    private void capture() {
        if (!isAttachedToWindow() || session.spot!=spot) return;
        if (getWidth()<96) { session.scan(spot,new int[0]); return; }
        int[] xy=new int[2];
        getLocationInWindow(xy);
        Rect rect=new Rect(xy[0],xy[1],xy[0]+getWidth(),xy[1]+getHeight());
        Bitmap b=Bitmap.createBitmap(getWidth(),getHeight(),Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(window,rect,b,code->{
                if (isAttachedToWindow() && getWidth()==b.getWidth() && session.spot==spot) {
                    int[] read=code==PixelCopy.SUCCESS ? recognize(b) : new int[0];
                    // A split resize or scrolling can clip the compositor frame.
                    if (!Cards.valid(read) || !java.util.Arrays.equals(read,spot.cards)) {
                        b.eraseColor(0xff25464a);
                        draw(new Canvas(b));
                        read=recognize(b);
                    }
                    session.scan(spot,read);
                }
                b.recycle();
            },session.main);
        } catch (IllegalArgumentException e) {
            draw(new Canvas(b));
            session.scan(spot,recognize(b));
            b.recycle();
        }
    }

    private int[] recognize(Bitmap b) {
        int h=b.getHeight()/2, inset=Math.max(1,cell/8), w=cell-2*inset;
        int[] buf=new int[w*h];
        Glyphs ranks=new Glyphs(), suits=new Glyphs();
        Bitmap ref=Bitmap.createBitmap(cell,h,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(ref);
        for (char ch:(Cards.RANK+Cards.SYMBOL).toCharArray()) {
            ref.eraseColor(Color.WHITE);
            letter(canvas,""+ch,0,0,cell,h,Color.BLACK);
            ref.getPixels(buf,0,w,inset,0,w,h);
            (Cards.RANK.indexOf(ch)>=0?ranks:suits).learn(ch,buf,w);
        }
        ref.recycle();
        int[] read=new int[spot.cards.length];
        for (int i=0;i<read.length;i++) {
            int x=left(i)+inset;
            b.getPixels(buf,0,w,x,0,w,h);
            int rank=Cards.RANK.indexOf(ranks.read(buf,w));
            b.getPixels(buf,0,w,x,h,w,h);
            int suit=Cards.SYMBOL.indexOf(suits.read(buf,w));
            if (rank<0 || suit<0) return new int[0];
            read[i]=rank*4+suit;
        }
        return read;
    }
}
