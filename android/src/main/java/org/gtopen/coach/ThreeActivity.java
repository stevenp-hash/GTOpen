package org.gtopen.coach;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.*;
import org.gtopen.coach.core.*;

/** Separate three-player study. Never present a range average as hole-card advice. */
public final class ThreeActivity extends Pane {
    private ThreeBook book;
    private int street=3, index, seat;
    private boolean failed;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved!=null) {
            street=saved.getInt("street"); index=saved.getInt("index"); seat=saved.getInt("seat");
        }
        session.worker.execute(()->{
            try {
                ThreeBook data=new ThreeBook(getAssets().open("three.tsv"));
                session.main.post(()->{ if(!isDestroyed()) {book=data;changed();} });
            } catch(IOException e) {
                session.main.post(()->{ if(!isDestroyed()) {failed=true;changed();} });
            }
        });
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("street",street); out.putInt("index",index); out.putInt("seat",seat);
    }
    @Override public void advice() {}
    private void pick(int i) {
        int count=book.labels(street).size();
        index=(i+count)%count;
        changed();
        scroll.scrollTo(0,0);
    }
    private void explain() {
        new AlertDialog.Builder(this).setTitle("Three-player model")
                .setMessage("GTOpen solved the small blind, big blind and button together using three fixed example ranges. Each row covers the acting player’s range after the actions shown.\n\n"+
                "The button opens to 2.2 BB, both blinds call and the big blind covers a separate 1 BB ante. One half-pot bet is available on the selected street, with no raises. Earlier and later streets check through. Every study depth from 8 to 100 BB covers this bet, so they share the same model.\n\n"+
                "Each board with this texture counts equally. Frequencies are weighted by which hands reach each decision on that board. This is chip EV without ICM. The reported gap is mean best-response gain across the three seats for the original game. It does not measure grouping error.")
                .setPositiveButton("OK",null).show();
    }
    @Override public void changed() {
        heading("Three-player pots","CHIP EV");
        if (book==null) {
            text(body,failed?"Three-player data unavailable":"Opening offline examples…",15,DIM,false);
            button(group(body,true,0),"Back to coach",false,this::finish);
            return;
        }
        LinearLayout controls=body, results=body;
        if (getResources().getConfiguration().screenWidthDp>=600) {
            LinearLayout pair=group(body,true,0);
            pair.setGravity(android.view.Gravity.TOP);
            controls=group(pair,false,0); stretch(controls);
            space(pair,12);
            results=group(pair,false,0); stretch(results);
        }
        LinearLayout info=group(controls,false,FELT);
        text(info,"BTN opens 2.2 BB  ·  SB and BB call",16,INK,true);
        space(info,5);
        text(info,"7.6 BB pot  ·  3.8 BB bet  ·  BB ante",13,MINT,true);
        space(info,5);
        text(info,"One betting round. Other streets check through. Fixed ranges for 8–100 BB.",13,DIM,false);
        space(controls,10);
        LinearLayout streets=group(controls,true,0);
        for(int i:new int[]{3,4,5}) button(streets,Cards.street(i+2),street==i,()->{street=i;pick(0);});
        space(controls,8);
        List<String> labels=book.labels(street);
        String label=labels.get(index);
        button(group(controls,true,0),label+" ▾",true,()->new AlertDialog.Builder(this)
                .setTitle("Board texture").setItems(labels.toArray(new String[0]),(d,i)->pick(i)).show());
        space(controls,8);
        LinearLayout nav=group(controls,true,0);
        button(nav,"Previous",false,()->pick(index-1));
        button(nav,"Next   "+(index+1)+" / "+labels.size(),false,()->pick(index+1));
        space(controls,14);
        text(controls,"Acting player",13,DIM,true);
        space(controls,6);
        LinearLayout seats=group(controls,true,0);
        String[] names={"SB","BB","BTN"};
        for(int i:new int[]{0,1,2}) button(seats,names[i],seat==i,()->{seat=i;changed();});
        space(controls,12);
        LinearLayout footer=group(controls,true,0);
        button(footer,"Back to coach",false,this::finish);
        button(footer,"Solve details",false,this::explain);
        space(controls,14);
        text(results,names[seat]+"  ·  Whole range",18,MINT,true);
        space(results,10);
        int count=0;
        for(ThreeBook.Row row:book.rows(street,label)) {
            if (!names[seat].equals(ThreeBook.ACTOR[row.action])) continue;
            count++;
            LinearLayout panel=group(results,false,SURFACE);
            String history=row.action==0?"First to act":ThreeBook.HISTORY[row.action];
            text(panel,history,15,INK,true);
            space(panel,6);
            text(panel,Spot.bb(ThreeBook.potTenths(row.action)/10.0)+" BB pot   ·   "+row.example,13,DIM,false);
            space(panel,10);
            mixBar(panel,row.permille,row.action<3?"Check":"Fold",row.action<3?"Bet ½ pot":"Call");
            space(panel,6);
            text(panel,row.count+(row.count==1?" board":" boards")+"   ·   Max gap "+
                    String.format(Locale.US,"%.2f",row.gap)+"% of pot",12,DIM,false);
            space(results,10);
        }
        if (count==0) text(results,"No saved decisions for this seat.",14,GOLD,false);
    }
}
