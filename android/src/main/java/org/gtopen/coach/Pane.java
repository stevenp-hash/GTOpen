package org.gtopen.coach;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import org.gtopen.coach.core.*;

abstract class Pane extends Activity implements Session.Listener {
    static final int BG=0xff0a141c, SURFACE=0xff142630, RAISED=0xff233a46, INK=0xfff1f5f6;
    static final int MINT=0xff69e3ba, DIM=0xffadbfcc, GOLD=0xffffcd87, FELT=0xff113633;
    Session session;
    LinearLayout body;
    ScrollView scroll;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        session=(Session)getApplication();
        scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14),dp(12),dp(14),dp(24));
        scroll.addView(body);
        if (android.os.Build.VERSION.SDK_INT>=30) {
            getWindow().setDecorFitsSystemWindows(false);
            scroll.setOnApplyWindowInsetsListener((v,insets)->{
                Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(i.left,i.top,i.right,i.bottom);
                return insets;
            });
        }
        setContentView(scroll);
    }
    @Override protected void onStart() {
        super.onStart();
        session.screens.add(this);
        if (this instanceof TableActivity) session.separate=true;
        session.refresh();
    }
    @Override protected void onStop() {
        session.screens.remove(this);
        if (this instanceof TableActivity) {
            session.separate=false;
            session.refresh();
        }
        super.onStop();
    }

    int dp(int v) { return Math.round(v*getResources().getDisplayMetrics().density); }
    GradientDrawable shape(int color,int radius) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        return d;
    }
    LinearLayout group(LinearLayout parent,boolean row,int bg) {
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        if (bg!=0) {
            box.setPadding(dp(12),dp(12),dp(12),dp(12));
            box.setBackground(shape(bg,16));
        }
        parent.addView(box,new LinearLayout.LayoutParams(-1,-2));
        return box;
    }
    void space(LinearLayout parent,int size) {
        parent.addView(new Space(this),dp(size),dp(size));
    }
    TextView text(LinearLayout parent,String value,int size,int color,boolean bold) {
        TextView v=new TextView(this);
        v.setText(value); v.setTextColor(color); v.setTextSize(size);
        v.setIncludeFontPadding(false);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        parent.addView(v);
        return v;
    }
    void stretch(View v) { v.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1)); }
    void button(LinearLayout row,String label,boolean accent,Runnable action) {
        if (row.getChildCount()>0) space(row,6);
        Button v=new Button(this);
        v.setText(label); v.setTextColor(accent?BG:INK); v.setTextSize(13);
        v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setPadding(dp(4),dp(6),dp(4),dp(6));
        v.setAllCaps(false); v.setMinWidth(0); v.setMinimumWidth(0);
        v.setMinHeight(dp(48)); v.setMinimumHeight(dp(48));
        v.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x45ffffff),shape(accent?MINT:RAISED,11),null));
        v.setOnClickListener(view->action.run());
        row.addView(v);
        stretch(v);
    }
    void heading(String title,String kicker) {
        body.removeAllViews();
        LinearLayout bar=group(body,true,0);
        stretch(text(bar,title,22,INK,true));
        text(bar,kicker,11,MINT,true);
        space(body,14);
    }
    void metric(LinearLayout row,String label,String value) {
        LinearLayout col=group(row,false,0);
        stretch(col);
        text(col,label,11,DIM,false);
        space(col,2);
        text(col,value,16,INK,true);
    }
    void frequencies(LinearLayout parent,TextureBook.Mix mix,String first,String second,boolean focus) {
        LinearLayout box=group(parent,false,focus ? FELT : 0);
        String title=mix.holding.equals("*") ? "Whole range" : mix.holding;
        text(box,title,15,focus?MINT:INK,true);
        space(box,5);
        mixBar(box,mix.permille,first,second);
        space(parent,12);
    }
    void mixBar(LinearLayout box,int permille,String first,String second) {
        int pct=(permille+5)/10;
        LinearLayout bar=group(box,true,0);
        if (pct>0) {
            View active=new View(this);
            active.setBackground(shape(MINT,3));
            bar.addView(active,new LinearLayout.LayoutParams(0,dp(7),pct));
        }
        if (pct<100) {
            View rest=new View(this);
            rest.setBackground(shape(0xff667d94,3));
            bar.addView(rest,new LinearLayout.LayoutParams(0,dp(7),100-pct));
        }
        space(box,4);
        LinearLayout legend=group(box,true,0);
        stretch(text(legend,second+"  "+pct+"%",13,MINT,true));
        text(legend,first+"  "+(100-pct)+"%",13,DIM,true);
    }
    void table(LinearLayout body) {
        Spot s=session.spot;
        LinearLayout felt=group(body,false,FELT);
        text(felt,session.label(),13,MINT,true);
        space(felt,8);
        LinearLayout bar=group(felt,true,0);
        stretch(text(bar,Cards.street(s.cards.length),20,INK,true));
        text(bar,s.seat+"   ·   "+(s.opponents+1)+" players",12,DIM,false);
        space(felt,12);
        felt.addView(new CardStrip(this,getWindow(),s),-1,-2);
        space(felt,12);
        LinearLayout metrics=group(felt,true,0);
        metric(metrics,"Pot · BB",Spot.bb(s.pot));
        metric(metrics,"To call",Spot.bb(s.call));
        metric(metrics,"Effective",Spot.bb(s.behind));
        space(body,10);
        LinearLayout row=group(body,true,0);
        if (session.replaying()) {
            if (session.decision>0) button(row,"Back",false,()->session.step(-1));
            if (session.hasNext()) button(row,"Next decision",true,()->session.step(1));
            else button(row,"Restart replay",true,()->session.step(-session.decision));
            space(body,8);
            text(body,"Played  ·  "+s.played+" (chips)",13,GOLD,true);
        } else if (session.ending()!=null) {
            text(body,session.ending(),17,MINT,true);
            space(body,10);
            button(group(body,true,0),"Deal again",true,session::deal);
        } else {
            if (s.call>0) button(row,"Fold",false,()->session.play(Drill.Choice.FOLD));
            button(row,s.passive()+(s.call>0?" "+Spot.bb(s.call):""),false,
                    ()->session.play(Drill.Choice.PASSIVE));
            if (s.wager()>s.call) button(row,s.aggressive()+" +"+Spot.bb(s.wager()),true,
                    ()->session.play(Drill.Choice.AGGRESSIVE));
        }
        space(body,12);
    }

    static String percent(double x) { return String.format(Locale.US,"%.1f%%",100*x); }
}
