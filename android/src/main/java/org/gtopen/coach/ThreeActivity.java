package org.gtopen.coach;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Future;
import org.gtopen.coach.core.*;

/** Separate three-player study. Never present a range average as hole-card advice. */
public final class ThreeActivity extends Pane {
    private static final long INTERVAL=5*60*1000L;
    private final Runnable refresh=this::checkLibrary;
    private ThreeBook book,local;
    private RemoteThree verified;
    private int street=3, index, seat;
    private String selection;
    private boolean failed,foreground,unavailable;
    private long nextCheck;
    private volatile int generation;
    private Future<?> checking;

    // A fold or rotation is still the same visit. Retain no Activity or network request.
    private static final class Visit {
        final RemoteThree data;
        final long next;
        final boolean unavailable;
        Visit(RemoteThree data,long next,boolean unavailable) {
            this.data=data; this.next=next; this.unavailable=unavailable;
        }
    }
    @Override public Object onRetainNonConfigurationInstance() {
        return new Visit(verified,nextCheck,unavailable);
    }
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved!=null) {
            street=saved.getInt("street"); index=saved.getInt("index"); seat=saved.getInt("seat");
            selection=saved.getString("selection");
        }
        if (getLastNonConfigurationInstance() instanceof Visit visit && enabled()) {
            verified=visit.data;
            nextCheck=visit.next;
            unavailable=visit.unavailable;
            if (verified!=null) show(verified.book);
        }
        session.worker.execute(()->{
            try {
                ThreeBook data=new ThreeBook(getAssets().open("three.tsv"));
                session.main.post(()->{ if(!isDestroyed()) {local=data;if (verified==null) show(data);changed();} });
            } catch(IOException e) {
                session.main.post(()->{ if(!isDestroyed()) {failed=true;changed();} });
            }
        });
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("street",street); out.putInt("index",index); out.putInt("seat",seat);
        out.putString("selection",selection);
    }
    @Override protected void onResume() {
        super.onResume();
        foreground=true;
        changed();
    }
    @Override protected void onPause() {
        foreground=false;
        cancelCheck();
        super.onPause();
    }
    private boolean enabled() { return session.online && session.privateStudies.connected(); }
    private void cancelCheck() {
        session.main.removeCallbacks(refresh);
        generation++;
        if (checking!=null) checking.cancel(true);
        checking=null;
    }
    private void schedule() {
        if (!foreground) return;
        session.main.removeCallbacks(refresh);
        if (!enabled()) {
            if (checking!=null) cancelCheck();
            if (verified!=null) { verified=null; show(local); }
            unavailable=false;
        } else if ((local!=null || failed) && checking==null) {
            session.main.postDelayed(refresh,Math.max(0,nextCheck-SystemClock.elapsedRealtime()));
        }
    }
    private void checkLibrary() {
        if (!foreground || !enabled() || checking!=null) return;
        int token=++generation;
        RemoteThree previous=verified;
        nextCheck=SystemClock.elapsedRealtime()+INTERVAL;
        checking=session.network.submit(()->{
            RemoteThree result;
            try {
                result=RemoteThree.fetch(path->{
                    // A queued request may outlive the foreground screen.
                    if (generation!=token || !enabled()) throw new IOException("Study check cancelled");
                    return session.privateStudies.open(path);
                },previous);
            } catch (IOException | RuntimeException e) { result=null; }
            RemoteThree candidate=result;
            session.main.post(()->{
                if (token!=generation || !foreground) return;
                checking=null;
                nextCheck=SystemClock.elapsedRealtime()+INTERVAL;
                unavailable=candidate==null;
                if (enabled() && candidate!=null) {
                    verified=candidate;
                    show(candidate.book);
                }
                changed();
            });
        });
        changed();
    }
    private void show(ThreeBook data) {
        book=data;
        if (book==null) return;
        List<String> labels=book.labels(street);
        if (selection==null) selection=labels.get(Math.min(index,labels.size()-1));
        index=Math.max(0,labels.indexOf(selection));
    }
    @Override public void advice() { if (foreground) changed(); }
    private void pick(int i) {
        List<String> labels=book.labels(street);
        index=Math.floorMod(i,labels.size());
        selection=labels.get(index);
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
        schedule();
        heading("Three-player pots","CHIP EV");
        if (book==null) {
            text(body,checking!=null?"Checking private study…":failed?"Three-player data unavailable":"Opening offline examples…",15,DIM,false);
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
        String source=verified==null?"Offline examples":String.format(Locale.US,
                "Verified private study  ·  %,d flops  ·  %,d boards",verified.flops,verified.boards);
        text(controls,source,13,MINT,true);
        if (checking!=null || unavailable) {
            space(controls,4);
            text(controls,checking!=null?"Checking private library…":"Private refresh unavailable. Showing the last available study.",13,DIM,false);
        }
        space(controls,10);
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
                .setTitle("Board texture").setItems(labels.toArray(new String[0]),(d,i)->{
                    if (book!=null) pick(Math.max(0,book.labels(street).indexOf(labels.get(i))));
                }).show());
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
