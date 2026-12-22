package org.gtopen.coach;

import android.app.Application;
import android.os.*;
import java.io.IOException;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import org.gtopen.coach.core.*;

public final class Session extends Application {
    interface Listener { void changed(); void advice(); }
    final Set<Listener> screens=new HashSet<>();
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final ExecutorService network=Executors.newSingleThreadExecutor();
    PackStore packs;
    volatile String transfer;
    String transferError, failedId;
    Scenario training;
    private TextureBook.Group initial;
    private int startLine, startRole;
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
    TextureBook.Group saved;
    boolean estimate;
    private final Map<String,TextureBook> books=new LinkedHashMap<>(8,0.75f,true);
    private int request;
    String error;

    // Only the app's background worker touches the cache. Keep a few recently visited lines.
    TextureBook book(Scenario game,int n,int line,int decision) throws IOException {
        String name=game.page(n,line,decision);
        String key=(game.bundled?"local":game.id)+"/"+name;
        TextureBook page=books.get(key);
        if (page==null) {
            page=game.bundled ? new TextureBook(getAssets().open("textures/"+name)) : packs.read(game.id,name);
            if (books.size()>=6) books.remove(books.keySet().iterator().next());
            books.put(key,page);
        }
        return page;
    }
    void invalidate(Scenario game) {
        worker.execute(()->books.keySet().removeIf(k->k.startsWith(game.id+"/")));
    }
    void transfer(Scenario game,boolean remove) {
        if (transfer!=null || game.bundled) return;
        transfer=game.id;
        transferError=failedId=null;
        refresh();
        network.execute(()->{
            boolean success=false;
            try {
                if (remove) packs.remove(game.id);
                else {
                    packs.refresh();
                    packs.download(game.id);
                }
                success=true;
            } catch (IOException | SecurityException ignored) {
                // Existing packs stay usable if an update fails.
            }
            invalidate(game);
            boolean completed=success;
            main.post(()->{
                transfer=null;
                if (!completed) {
                    failedId=game.id;
                    transferError=remove?"Couldn’t remove this pack.":"Download failed. Check your connection and free space, then retry.";
                }
                refresh();
                if (seen!=null && game().id.equals(game.id) && !game().bundled) calculate();
            });
        });
    }
    int line() { return drill==null || bubble ? -1 : drill.bookLine(); }
    int bookDecision() { return drill==null?TextureBook.BTN_CHECKED:drill.decision(); }
    Scenario game() { return training==null ? new Scenario(Scenario.BTN,Scenario.BB,depth,false) : training; }

    @Override public void onCreate() {
        super.onCreate();
        packs=new PackStore(new File(getFilesDir(),"packs-v1"));
        deal();
    }
    boolean practise(Scenario game,int path,int role,TextureBook.Group group) {
        StudyDeal sample=StudyDeal.draw(group,random);
        if (sample==null) return false;
        replay=null;
        training=game;
        depth=game.depth;
        bubble=false;
        initial=group;
        startLine=path;
        startRole=role;
        drill=new Drill(random,game,path,role,sample.cards);
        show(drill.spot);
        return true;
    }
    void standard() { training=null; initial=null; deal(); }
    void deal() {
        if (training!=null && practise(training,startLine,startRole,initial)) return;
        training=null;
        replay=null;
        drill=new Drill(random,depth);
        show(drill.spot);
    }
    void load(History.Hand hand) {
        training=null; initial=null;
        replay=hand;
        drill=null;
        decision=0;
        show(hand.decisions.get(0));
    }
    boolean replaying() { return replay!=null; }
    String label() {
        if (training!=null) return training.seats()+"  ·  "+depth+" BB  ·  "+
                (training.threeBet?"3-bet pot":"Single raise")+"  ·  Example";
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
        request++;
        saved=null;
        estimate=false;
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
        int generation=++request;
        result=null;
        saved=null;
        error=null;
        notifyResult();
        if (seen==null) return;
        Spot input=seen;
        Strategy.Range model=range;
        boolean practice=!replaying();
        int path=line(), role=bookDecision();
        Scenario game=game();
        boolean lookup=!estimate && path>=0 && game.supports(input.cards.length-2,path,role);
        Bubble icm=practice && bubble ? new Bubble(input,depth) : null;
        thinking=worker.submit(()->{
            try {
                if (lookup && (game.bundled || packs.cached(game.id))) {
                    TextureBook.Group group=book(game,input.cards.length-2,path,role).find(input.cards);
                    if (group!=null && group.mixes.containsKey(Texture.holding(input.cards))) {
                        main.post(()->{
                            if (request==generation) { saved=group; notifyResult(); }
                        });
                        return;
                    }
                }
                if (Thread.currentThread().isInterrupted()) return;
                if (engine==null) engine=new Strategy(getAssets().open("runtime/cache/preflop_eq169.bin"));
                Strategy.Result r=engine.advise(input,model,practice,icm);
                main.post(()->{
                    if (request==generation) { result=r; notifyResult(); }
                });
            } catch (IOException e) {
                main.post(()->{
                    if (request==generation) { error="Study data unavailable. Reinstall the complete APK."; notifyResult(); }
                });
            }
        });
    }
}
