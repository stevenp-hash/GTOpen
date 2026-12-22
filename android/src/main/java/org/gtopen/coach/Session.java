package org.gtopen.coach;

import android.app.Application;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.gtopen.coach.core.*;

public final class Session extends Application {
    interface Listener { void changed(); void advice(); }
    final Set<Listener> screens=new HashSet<>();
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final ExecutorService network=Executors.newSingleThreadExecutor();
    private final ExecutorService studies=Executors.newSingleThreadExecutor();
    private Future<?> fetching;
    private RemoteStudies remote;
    PrivateStudies privateStudies;
    boolean online, onlineMatch;
    String onlineStatus;
    private TextureBook onlinePage;
    private String onlineKey;
    PackStore packs;
    String transfer, updateMessage;
    private List<String> pending=Collections.emptyList();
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
    AdaptiveStudy.Result adaptive;
    TextureBook.Group saved;
    boolean estimate, refine;
    private final Map<String,TextureBook> books=new LinkedHashMap<>(8,0.75f,true);
    private int request;
    String error;

    // Only the app's background worker touches the cache. Keep a few recently visited lines.
    TextureBook book(Scenario game,int n,int line,int decision) throws IOException {
        String name=game.page(n,line,decision);
        String key=(game.bundled?"local":game.id)+"/"+name;
        TextureBook page=books.get(key);
        if (page==null) {
            page=game.bundled ? new TextureBook(new ByteArrayInputStream(
                    TextureCodec.read(getAssets().open("textures/"+name)))) : packs.read(game.id,name);
            if (books.size()>=6) books.remove(books.keySet().iterator().next());
            books.put(key,page);
        }
        return page;
    }
    String updateButton() {
        if (transfer!=null) return transfer;
        return pending.isEmpty()?"Check private packs for updates":"Update "+pending.size()+" pack"+(pending.size()==1?"":"s");
    }
    void updates() {
        if (transfer!=null || !privateStudies.connected()) return;
        List<String> installing=pending;
        transfer=installing.isEmpty()?"Checking private packs…":"Updating study packs…";
        updateMessage=null;
        refresh();
        network.execute(()->{
            List<String> changes=new ArrayList<>();
            String message;
            int replaced=0;
            try {
                if (installing.isEmpty()) {
                    packs.refresh();
                    long total=0;
                    try (BufferedReader in=new BufferedReader(new InputStreamReader(
                            getAssets().open("packs/index.tsv"),StandardCharsets.UTF_8))) {
                        for (String row;(row=in.readLine())!=null;) {
                            String id=row.split("\t")[0];
                            if (packs.hasUpdate(id)) {
                                changes.add(id);
                                total+=packs.bytes(id);
                            }
                        }
                    }
                    message=changes.isEmpty()?"All 70 packs are up to date.":
                            "Updates available · "+((total+1023)/1024)+" KB";
                } else {
                    for (String id:installing) {
                        packs.download(id);
                        replaced++;
                    }
                    message="Study packs updated. Ready offline.";
                }
            } catch (IOException | SecurityException ignored) {
                changes.clear();
                message="Couldn’t finish updating. Your offline library is available. Try again later.";
            }
            boolean changed=replaced>0;
            if (changed) worker.execute(books::clear);
            String status=message;
            main.post(()->{
                transfer=null;
                pending=changes;
                updateMessage=status;
                refresh();
                if (changed && seen!=null && !game().bundled) calculate();
            });
        });
    }
    void restore(Scenario selected) {
        if (transfer!=null || selected.bundled) return;
        transfer="Restoring included pack…";
        pending=Collections.emptyList();
        refresh();
        network.execute(()->{
            boolean restored=false;
            try { packs.remove(selected.id); restored=true; }
            catch (IOException ignored) { }
            boolean success=restored;
            worker.execute(books::clear);
            main.post(()->{
                transfer=null;
                updateMessage=success?"Included pack restored.":"Couldn’t restore this pack.";
                refresh();
                if (success && seen!=null && game().id.equals(selected.id)) calculate();
            });
        });
    }
    int line() { return drill==null || bubble ? -1 : drill.bookLine(); }
    int bookDecision() { return drill==null?TextureBook.BTN_CHECKED:drill.decision(); }
    Scenario game() { return training==null ? new Scenario(Scenario.BTN,Scenario.BB,depth,false) : training; }

    void libraryAccess(String token) {
        if (transfer!=null) return;
        boolean remove=token==null;
        transfer=remove?"Disconnecting…":"Verifying private library…";
        pending=Collections.emptyList();
        updateMessage=null;
        if (remove) setOnline(false);
        refresh();
        network.execute(()->{
            boolean success=false;
            try {
                if (remove) privateStudies.disconnect();
                else privateStudies.connect(token);
                success=true;
            } catch (IOException | java.security.GeneralSecurityException | RuntimeException failure) {
                // Credentials and server responses must never appear in logs or the UI.
            }
            boolean done=success;
            main.post(()->{
                transfer=null;
                if (remove) updateMessage=done?"Disconnected. Downloaded packs remain available offline.":
                        "Couldn’t finish disconnecting. Revoke the token in GitHub settings.";
                else if (done) {
                    updateMessage="Private library connected. Practice lookup is on.";
                    setOnline(true);
                } else updateMessage="Connection failed. Check your network, token expiry and read access to the private library.";
                refresh();
            });
        });
    }
    void setOnline(boolean enabled) {
        if (enabled && !privateStudies.connected()) return;
        if (online==enabled) return;
        online=enabled;
        getSharedPreferences("study",MODE_PRIVATE).edit().putBoolean("online",enabled).apply();
        calculate();
        refresh();
    }
    TextureBook onlineBook(Scenario game,int n,int path,int role) {
        return onlineMatch && game.supports(n,path,role) && RemoteStudies.key(game,n,path,role).equals(onlineKey)
                ? onlinePage : null;
    }
    Future<?> browse(Scenario game,int n,int path,int role,java.util.function.Consumer<TextureBook> ready) {
        return studies.submit(()->{
            try {
                if (!privateStudies.connected()) return;
                TextureBook page=remote.browse(game,n,path,role);
                if (page!=null && !Thread.currentThread().isInterrupted())
                    main.post(()->{ if (online && !replaying() && privateStudies.connected()) ready.accept(page); });
            } catch (IOException | SecurityException unavailable) { /* Keep the offline study visible. */ }
        });
    }
    private void clearOnline() {
        if (fetching!=null) fetching.cancel(true);
        onlineMatch=false;
        onlinePage=null;
        onlineKey=null;
        onlineStatus=null;
    }
    private void fetch(int generation,Scenario game,int path,int role,Spot input) {
        onlineStatus="Checking for a matching study…";
        fetching=studies.submit(()->{
            try {
                RemoteStudies.Result hit=remote.find(game,path,role,input.cards);
                main.post(()->{
                    if (request!=generation || !online || seen!=input) return;
                    if (hit!=null && hit.group!=null) {
                        onlineStatus=hit.cached?"Cached study · "+game.model():"Online study · "+game.model();
                        onlinePage=hit.page;
                        onlineKey=RemoteStudies.key(game,input.cards.length-2,path,role);
                        onlineMatch=true;
                        saved=hit.group;
                        adaptive=null;
                        result=null;
                        error=null;
                    } else onlineStatus="No matching online study · using local analysis";
                    notifyResult();
                });
            } catch (IOException | SecurityException e) {
                main.post(()->{
                    if (request!=generation || !online || seen!=input) return;
                    onlineStatus="Online study unavailable · using local analysis";
                    notifyResult();
                });
            }
        });
    }

    void refreshDecision() {
        if (!online || estimate || refine || replaying() || bubble || ending()!=null || seen==null
                || (fetching!=null && !fetching.isDone())) return;
        int path=line(),role=bookDecision();
        Scenario game=game();
        if (path>=0 && game.supports(seen.cards.length-2,path,role))
            fetch(request,game,path,role,seen);
    }

    @Override public void onCreate() {
        super.onCreate();
        privateStudies=new PrivateStudies(this);
        online=privateStudies.connected() && getSharedPreferences("study",MODE_PRIVATE).getBoolean("online",false);
        remote=new RemoteStudies(new File(getCacheDir(),"private-decisions-v1"),privateStudies);
        packs=new PackStore(new File(getFilesDir(),"private-packs-v1"),
                name->getAssets().open("packs/"+name),privateStudies);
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
        clearOnline();
        request++;
        saved=null;
        estimate=false;
        refine=false;
        spot=s;
        adaptive=null;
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
        clearOnline();
        int generation=++request;
        adaptive=null;
        result=null;
        saved=null;
        error=null;
        if (seen==null) {notifyResult(); return;}
        Spot input=seen;
        Strategy.Range model=range;
        boolean practice=!replaying();
        int path=line(), role=bookDecision();
        Scenario game=game();
        boolean lookup=!estimate && !refine && path>=0 && game.supports(input.cards.length-2,path,role);
        if (online && practice && lookup && !bubble) fetch(generation,game,path,role,input);
        notifyResult();
        Bubble icm=practice && bubble ? new Bubble(input,depth) : null;
        boolean adapt=practice && !bubble && !estimate && input.opponents==1 && input.cards.length>=5;
        thinking=worker.submit(()->{
            try {
                if (lookup) {
                    try {
                        TextureBook.Group group=book(game,input.cards.length-2,path,role).find(input.cards);
                        if (group!=null && group.mixes.containsKey(Texture.holding(input.cards))) {
                            main.post(()->{
                                if (request==generation && !onlineMatch) { saved=group; notifyResult(); }
                            });
                            return;
                        }
                    } catch (IOException missing) {
                        // A missing or invalid table still permits analysis of the known practice deal.
                    }
                }
                if (Thread.currentThread().isInterrupted()) return;
                if (adapt) {
                    AdaptiveStudy.Result live=AdaptiveStudy.solve(input,game,path,role,model);
                    if (live!=null) {
                        main.post(()->{
                            if (request==generation && !onlineMatch) { adaptive=live; notifyResult(); }
                        });
                        return;
                    }
                }
                if (engine==null) engine=new Strategy(getAssets().open("runtime/cache/preflop_eq169.bin"));
                Strategy.Result r=engine.advise(input,model,practice,icm);
                main.post(()->{
                    if (request==generation && !onlineMatch) { result=r; notifyResult(); }
                });
            } catch (IOException e) {
                main.post(()->{
                    if (request==generation && !onlineMatch) { error="Study data unavailable. Reinstall the complete APK."; notifyResult(); }
                });
            }
        });
    }
}
