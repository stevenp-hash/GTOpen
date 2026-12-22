package org.gtopen.coach;

import android.app.Application;
import android.os.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import org.gtopen.coach.core.*;

public final class Session extends Application {
    interface Listener { void changed(); void advice(); }
    final Set<Listener> screens=new HashSet<>();
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final Random random=new Random();
    Strategy.Range range=Strategy.Range.WIDE;
    private Strategy engine;
    private Future<?> thinking;
    private Drill drill;
    private History.Hand replay;
    History file;
    boolean loading;
    int decision, depth=20;
    boolean separate, bubble;
    Spot spot, seen;
    Strategy.Result result;
    String error;

    @Override public void onCreate() {
        super.onCreate();
        deal();
    }
    void deal() {
        replay=null;
        drill=new Drill(random,depth);
        show(drill.spot);
    }
    void load(History.Hand hand) {
        replay=hand;
        drill=null;
        decision=0;
        show(hand.decisions.get(0));
    }
    boolean replaying() { return replay!=null; }
    String label() {
        return replaying() ? "#"+replay.id+"   ·   "+(decision+1)+" / "+replay.decisions.size() :
                "BTN vs BB   ·   "+depth+" BB   ·   BB ante";
    }
    boolean hasNext() { return replaying() && decision+1<replay.decisions.size(); }
    String ending() { return drill==null ? null : drill.ending; }
    void step(int delta) {
        if (replay!=null && decision+delta>=0 && decision+delta<replay.decisions.size()) {
            decision+=delta;
            show(replay.decisions.get(decision));
        }
    }
    void play(Drill.Choice action) {
        if (drill==null || ending()!=null) return;
        drill.choose(action);
        show(drill.spot);
    }
    void show(Spot s) {
        if (thinking!=null) thinking.cancel(true);
        spot=s;
        result=null;
        seen=null;
        error=null;
        refresh();
    }
    void refresh() { for (Listener l:new ArrayList<>(screens)) l.changed(); }
    void notifyResult() { for (Listener l:new ArrayList<>(screens)) l.advice(); }

    void scan(Spot current, int[] read) {
        if (current!=spot || ending()!=null || seen!=null) return;
        // The training table knows the deal. Require a match before displaying any advice.
        if (!Cards.valid(read) || !Arrays.equals(read,current.cards)) {
            error="Couldn’t read the cards. Bring the whole row into view and retry.";
            notifyResult();
            return;
        }
        seen=current.readAs(read);
        calculate();
    }
    void calculate() {
        if (thinking!=null) thinking.cancel(true);
        result=null;
        error=null;
        notifyResult();
        if (seen==null) return;
        Spot input=seen;
        Strategy.Range model=range;
        boolean practice=!replaying();
        Bubble icm=practice && bubble ? new Bubble(input,depth) : null;
        thinking=worker.submit(()->{
            try {
                if (engine==null) engine=new Strategy(getAssets().open("runtime/cache/preflop_eq169.bin"));
                Strategy.Result r=engine.advise(input,model,practice,icm);
                main.post(()->{
                    if (seen==input && range==model) { result=r; notifyResult(); }
                });
            } catch (IOException e) {
                main.post(()->{
                    if (seen==input) { error="Equity data unavailable. Reinstall the complete APK."; notifyResult(); }
                });
            }
        });
    }
}
