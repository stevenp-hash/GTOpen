package org.gtopen.coach;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import org.gtopen.coach.core.*;
import org.gtopen.coach.core.ExpandedBook.*;

/** Browse locally by default. A private study requests one decision page at a time. */
public final class ExpandedActivity extends Pane {
    private static final int IMPORT=17;
    // A slow connection must never delay a return to the local study.
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final ExecutorService WEB=Executors.newSingleThreadExecutor();
    private ExpandedBook book;
    private Decisions decisions;
    private volatile int request;
    private int model,street=3,texture;
    private String actor="", history="Start", hand="", progress, error;
    private boolean browsing;
    private String studyTitle,textureName;
    private OnlineExpanded online;
    private List<OnlineExpanded.Study> studies=Collections.emptyList();
    private Runnable retry;
    private AlertDialog dialog;
    private boolean foreground;
    private final Runnable refresh=new Runnable() {
        @Override public void run() {
            if (!foreground) return;
            session.main.postDelayed(this,300_000);
            if (!browsing || progress!=null || decisions==null || (dialog!=null && dialog.isShowing())
                    || !session.privateStudies.connected()) return;
            final int token=request;
            final String title=studyTitle,name=textureName;
            final int currentStreet=street;
            List<OnlineExpanded.Study> old=studies;
            WEB.execute(()->{
                if (request!=token) return;
                try {
                    OnlineExpanded fresh=new OnlineExpanded(getCacheDir(),session.privateStudies);
                    List<OnlineExpanded.Study> list=fresh.catalogue();
                    OnlineExpanded.Study target=null,previous=null;
                    for (OnlineExpanded.Study s:old) if (s.title.equals(title)) previous=s;
                    for (OnlineExpanded.Study s:list) if (s.title.equals(title)) target=s;
                    if (target==null) return;
                    if (target.sameVersion(previous)) {
                        session.main.post(()->{
                            if (token==request && foreground && (dialog==null || !dialog.isShowing())) {
                                online=fresh; studies=list;
                            }
                        });
                        return;
                    }
                    ExpandedBook newer=fresh.open(target);
                    try {
                        List<Page> pages=newer.models.get(0).pages(currentStreet);
                        for (int i=0;i<pages.size();i++) if (pages.get(i).texture.equals(name)) {
                            Decisions data=newer.read(pages.get(i));
                            int updated=i;
                            session.main.post(()->{
                                if (token!=request || !foreground || !session.privateStudies.connected()
                                        || (dialog!=null && dialog.isShowing())) { release(newer,true); return; }
                                release(book,true);
                                online=fresh; studies=list; book=newer; texture=updated; decisions=data;
                                changed();
                            });
                            return;
                        }
                    } catch (IOException | RuntimeException invalid) { /* keep last verified page */ }
                    newer.close();
                } catch (IOException | RuntimeException unavailable) { /* keep the current view offline */ }
            });
        }
    };
    @Override protected void onResume() {
        super.onResume();
        foreground=true;
        session.main.postDelayed(refresh,300_000);
    }
    @Override protected void onPause() {
        foreground=false;
        session.main.removeCallbacks(refresh);
        super.onPause();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state!=null) {
            model=state.getInt("model"); street=state.getInt("street"); texture=state.getInt("texture");
            actor=state.getString("actor",""); history=state.getString("history","Start"); hand=state.getString("hand","");
            browsing=state.getBoolean("online");
            studyTitle=state.getString("study");
            textureName=state.getString("textureName");
        }
        if (browsing) catalogue(); else open(null);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("model",model); state.putInt("street",street); state.putInt("texture",texture);
        state.putString("actor",actor); state.putString("history",history); state.putString("hand",hand);
        state.putBoolean("online",browsing);
        state.putString("study",studyTitle);
        state.putString("textureName",textureName);
    }
    @Override protected void onDestroy() {
        request++;
        if (dialog!=null) dialog.dismiss();
        release(book,browsing);
        super.onDestroy();
    }
    private static void release(ExpandedBook old,boolean web) {
        if (old!=null) (web?WEB:IO).execute(()->{ try { old.close(); } catch (IOException ignored) {} });
    }
    @Override public void advice() {}

    private void resetChoice() {
        model=texture=0; street=3; actor=hand=""; history="Start"; textureName=null;
    }
    private void clearBook() {
        request++;
        release(book,browsing);
        book=null; decisions=null; retry=null; progress=error=null;
        scroll.scrollTo(0,0);
    }
    private void local() {
        clearBook();
        browsing=false;
        online=null; studies=Collections.emptyList(); studyTitle=null;
        resetChoice();
        open(null);
    }
    private void connect() {
        if (!session.privateStudies.connected()) {
            dialog=new AlertDialog.Builder(this).setTitle("Online strategies")
                    .setMessage("Connect to the private study library on the coach screen. You can keep using local studies without a connection.")
                    .setPositiveButton("Back to coach",(d,i)->finish()).setNegativeButton("Cancel",null).show();
            return;
        }
        dialog=new AlertDialog.Builder(this).setTitle("Online strategies")
                .setMessage("Browse the private study library. The service receives requests for its catalogue and the study and page files you choose. Your cards, hand histories and imported ZIP stay on this device.")
                .setPositiveButton("Browse online",(d,i)->{resetChoice(); catalogue();})
                .setNegativeButton("Cancel",null).show();
    }
    private void failed(int token,String message,Runnable again) {
        if (token!=request) return;
        progress=null;
        error=message;
        retry=again;
        changed();
    }
    private void catalogue() {
        clearBook();
        browsing=true;
        online=null;
        studies=Collections.emptyList();
        if (!session.privateStudies.connected()) { changed(); return; }
        int token=request;
        progress="Opening private study library…";
        changed();
        WEB.execute(()->{
            if (request!=token) return;
            try {
                OnlineExpanded client=new OnlineExpanded(getCacheDir(),session.privateStudies);
                List<OnlineExpanded.Study> list=client.catalogue();
                if (list.isEmpty()) throw new IOException("Empty study catalogue");
                session.main.post(()->{
                    if (request!=token) return;
                    progress=null;
                    online=client;
                    studies=list;
                    if (studyTitle!=null) {
                        for (OnlineExpanded.Study s:list) if (s.title.equals(studyTitle)) {
                            load(s,true);
                            return;
                        }
                        studyTitle=null;
                        error="That scenario is no longer listed. Choose another study.";
                    }
                    changed();
                    if (hasWindowFocus() && !isFinishing() && session.privateStudies.connected()) chooseStudy();
                });
            } catch (IOException | RuntimeException e) {
                session.main.post(()->failed(token,"Couldn’t load the private catalogue. Check your connection or return to local studies.",this::catalogue));
            }
        });
    }
    private void chooseStudy() {
        String[] labels=new String[studies.size()];
        for (int i=0;i<labels.length;i++) {
            OnlineExpanded.Study s=studies.get(i);
            labels[i]=s.title+"  ·  "+s.pages+" pages";
        }
        choices("Online scenario",labels,i->load(studies.get(i),false));
    }
    private void load(OnlineExpanded.Study study,boolean restore) {
        clearBook();
        if (!restore) resetChoice();
        studyTitle=study.title;
        if (!session.privateStudies.connected()) { changed(); return; }
        int token=request;
        OnlineExpanded client=online;
        progress="Opening "+study.title+"…";
        changed();
        WEB.execute(()->{
            if (request!=token) return;
            try {
                ExpandedBook loaded=client.open(study);
                session.main.post(()->{
                    if (request!=token) { release(loaded,true); return; }
                    book=loaded;
                    model=0;
                    progress=null;
                    int page=0;
                    List<Page> choices=pages();
                    if (textureName!=null) for (int i=0;i<choices.size();i++)
                        if (textureName.equals(choices.get(i).texture)) { page=i; break; }
                    select(street,page);
                });
            } catch (IOException | RuntimeException e) {
                session.main.post(()->failed(token,"Couldn’t open that study. Try another scenario or use your local library.",()->load(study,true)));
            }
        });
    }

    private void picker() {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent,IMPORT);
    }
    @Override protected void onActivityResult(int code,int result,Intent intent) {
        super.onActivityResult(code,result,intent);
        if (code==IMPORT && result==RESULT_OK && intent!=null && intent.getData()!=null) open(intent.getData());
    }
    private void open(Uri uri) {
        int token=++request;
        progress=uri==null ? "Opening offline study…" : "Copying your ZIP…";
        error=null; retry=null;
        changed();
        IO.execute(()->{
            try {
                ExpandedBook loaded;
                if (uri==null) {
                    loaded=ExpandedBook.open(getFilesDir(),()->getAssets().open("expanded.zip"));
                } else {
                    try (InputStream in=getContentResolver().openInputStream(uri)) {
                        loaded=ExpandedBook.install(getFilesDir(),in,(count,total)->session.main.post(()->{
                            if (token==request) {
                                progress="Checking strategy pages  ·  "+count+" / "+total;
                                changed();
                            }
                        }));
                    }
                }
                session.main.post(()->{
                    if (token!=request) { release(loaded,false); return; }
                    release(book,false);
                    book=loaded;
                    if (uri!=null || model>=book.models.size()) resetChoice();
                    progress=null;
                    select(street,texture);
                });
            } catch (IOException | RuntimeException e) {
                session.main.post(()->{
                    if (token!=request) return;
                    progress=null;
                    error=uri==null ? "The included examples couldn't be opened." :
                            "Couldn’t import this file. Choose an expanded strategy ZIP up to 512 MiB. Your previous library is unchanged.";
                    changed();
                });
            }
        });
    }
    private Model scenario() { return book.models.get(model); }
    private List<Page> pages() { return scenario().pages(street); }
    private void select(int n,int index) {
        street=n;
        if (pages().isEmpty()) {
            for (int i=3;i<=5;i++) if (!scenario().pages(i).isEmpty()) { street=i; break; }
        }
        texture=Math.floorMod(index,pages().size());
        int token=++request;
        ExpandedBook library=book;
        Page page=pages().get(texture);
        boolean web=browsing;
        textureName=page.texture;
        error=null; retry=null;
        decisions=null;
        changed();
        scroll.scrollTo(0,0);
        if (web && !session.privateStudies.connected()) return;
        (web?WEB:IO).execute(()->{
            if (token!=request) return;
            try {
                Decisions data=library.read(page);
                session.main.post(()->{
                    if (request==token) { decisions=data; changed(); }
                });
            } catch (IOException | RuntimeException e) {
                session.main.post(()->failed(token,web?"Couldn’t load this online page. Check your connection or switch to local studies.":
                        "Unable to read this decision page.",()->select(street,texture)));
            }
        });
    }
    private void explain() {
        dialog=new AlertDialog.Builder(this).setTitle("Solve details")
                .setMessage("The selected betting round is solved with fixed example ranges and at most one raise. Other streets check through. This study uses chip EV without ICM.\n\n"+
                        "Each mix describes a board texture after the actions shown. Compare the whole range with a hand group. Kickers and blockers can change play on a specific board. Max gap describes the source solves, before grouping.\n\n"+
                        "Online strategies requests catalogue, study and page files from your private study library. Your cards and hand histories stay on this phone.\n\n"+
                        "Import strategy ZIP opens a local file up to 512 MiB. The app verifies every page before replacing the previous import. Switching to online studies preserves this copy.")
                .setPositiveButton("OK",null).show();
    }
    private void choices(String title,String[] options,IntConsumer pick) {
        int token=request;
        dialog=new AlertDialog.Builder(this).setTitle(title).setItems(options,(d,i)->{
            if (request==token) pick.accept(i);
        }).show();
    }
    private void chooser(LinearLayout parent,String title,String selected,Runnable open) {
        text(parent,title,12,DIM,true);
        space(parent,5);
        button(group(parent,true,0),selected+"  ▾",false,open);
        space(parent,12);
    }
    private void navigation(LinearLayout controls) {
        text(controls,(browsing?"Online study":book.imported?"Imported library":"Included examples")+"  ·  "+book.pages+" pages",13,MINT,true);
        space(controls,12);
        chooser(controls,"Scenario",scenario().title,()->{
            if (browsing) { chooseStudy(); return; }
            String[] options=new String[book.models.size()];
            for (int i=0;i<options.length;i++) options[i]=book.models.get(i).title;
            choices("Scenario",options,i->{resetChoice();model=i;select(street,0);});
        });
        LinearLayout streets=group(controls,true,0);
        for (int n:new int[]{3,4,5}) if (!scenario().pages(n).isEmpty())
            button(streets,Cards.street(n+2),n==street,()->select(n,0));
        space(controls,12);
        Page page=pages().get(texture);
        chooser(controls,"Board texture",page.texture,()->{
            List<Page> list=pages();
            String[] options=new String[list.size()];
            for (int i=0;i<options.length;i++) options[i]=list.get(i).texture;
            choices("Board texture",options,i->select(street,i));
        });
        if (pages().size()>1) {
            LinearLayout nav=group(controls,true,0);
            button(nav,"Previous",false,()->select(street,texture-1));
            button(nav,"Next   "+(texture+1)+" / "+pages().size(),false,()->select(street,texture+1));
            space(controls,12);
        }
        LinearLayout info=group(controls,false,FELT);
        text(info,"Example  ·  "+page.board,17,INK,true);
        space(info,6);
        text(info,page.count+(page.count==1?" board":" boards")+"   ·   Max gap "+
                String.format(Locale.US,"%.3f",page.gap)+"% of pot",13,MINT,false);
        space(controls,12);
    }
    private void mix(LinearLayout parent,Decision d,String holding) {
        boolean range=holding.equals("*");
        LinearLayout box=group(parent,false,range?SURFACE:FELT);
        text(box,range?"Whole range":holding,16,range?INK:MINT,true);
        int[] values=d.mixes.get(holding);
        for (int i=0;i<values.length;i++) {
            int value=values[i];
            space(box,10);
            LinearLayout line=group(box,true,0);
            stretch(text(line,d.actions[i],14,INK,false));
            text(line,(value/10)+"."+(value%10)+"%",14,MINT,true);
            space(box,4);
            LinearLayout bar=group(box,true,0);
            bar.setBackground(shape(RAISED,4));
            bar.setWeightSum(1000);
            bar.setMinimumHeight(dp(6));
            if (value>0) {
                View fill=new View(this);
                fill.setBackground(shape(MINT,4));
                bar.addView(fill,new LinearLayout.LayoutParams(0,dp(6),value));
            }
        }
        space(parent,14);
    }
    private void results(LinearLayout panel) {
        Map<String,Map<String,Decision>> seats=decisions.seats;
        if (!seats.containsKey(actor)) actor=seats.keySet().iterator().next();
        String[] actors=seats.keySet().toArray(new String[0]);
        if (actors.length<=4) {
            text(panel,"Acting player",12,DIM,true);
            space(panel,5);
            LinearLayout row=group(panel,true,0);
            for (String name:actors) button(row,name,name.equals(actor),()->{actor=name;changed();});
            space(panel,12);
        } else chooser(panel,"Acting player",actor,()->choices("Acting player",actors,i->{actor=actors[i];changed();}));
        Map<String,Decision> lines=seats.get(actor);
        if (!lines.containsKey(history)) history=lines.containsKey("Start")?"Start":lines.keySet().iterator().next();
        String[] actions=lines.keySet().toArray(new String[0]);
        chooser(panel,"Previous actions",history,()->choices("Previous actions",actions,i->{history=actions[i];changed();}));
        Decision d=lines.get(history);
        text(panel,actor+" to act  ·  "+Spot.bb(d.pot)+" BB pot",17,INK,true);
        space(panel,10);
        mix(panel,d,"*");
        List<String> hands=new ArrayList<>(d.mixes.keySet());
        hands.remove("*");
        if (hands.isEmpty()) {
            text(panel,"Only the whole range is saved for this decision.",13,DIM,false);
            return;
        }
        if (!hands.contains(hand)) hand=hands.get(0);
        chooser(panel,"Compare a hand group",hand,()->choices("Hand group",hands.toArray(new String[0]),
                i->{hand=hands.get(i);changed();}));
        mix(panel,d,hand);
    }
    @Override public void changed() {
        heading("Expanded strategies","CHIP EV");
        if (browsing) {
            LinearLayout sources=group(body,true,0);
            button(sources,"Back to local",false,this::local);
            if (!session.privateStudies.connected()) {
                button(sources,"Back to coach",true,this::finish);
                space(body,12);
                text(body,"Connect to the private study library on the coach screen to continue online.",14,GOLD,false);
                return;
            }
            if (progress==null) button(sources,"Reload studies",false,this::catalogue);
            space(body,12);
        }
        if (progress!=null) {
            text(body,progress,15,MINT,true);
            return;
        }
        if (error!=null) { text(body,error,14,GOLD,false); space(body,12); }
        if (retry!=null) {
            button(group(body,true,0),"Try again",true,retry);
            space(body,12);
        }
        if (browsing && book==null) {
            if (!studies.isEmpty()) {
                text(body,"Private study library  ·  "+studies.size()+" scenarios",14,MINT,true);
                space(body,10);
                button(group(body,true,0),"Choose online scenario",true,this::chooseStudy);
                space(body,10);
            }
            button(group(body,true,0),"Back to coach",false,this::finish);
            return;
        }
        LinearLayout controls=body, results=body;
        if (book!=null && getResources().getConfiguration().screenWidthDp>=600) {
            LinearLayout pair=group(body,true,0);
            pair.setGravity(Gravity.TOP);
            controls=group(pair,false,0); stretch(controls);
            space(pair,12);
            results=group(pair,false,0); stretch(results);
        }
        if (!browsing) {
            button(group(controls,true,0),"Online strategies",false,this::connect);
            space(controls,12);
        }
        if (book!=null) navigation(controls);
        text(controls,"One betting round  ·  Other streets check through\nFixed ranges  ·  At most one raise  ·  No ICM",13,DIM,false);
        space(controls,10);
        if (!browsing) {
            button(group(controls,true,0),"Import strategy ZIP",false,this::picker);
            space(controls,6);
        }
        LinearLayout footer=group(controls,true,0);
        button(footer,"Back to coach",false,this::finish);
        button(footer,"Solve details",false,this::explain);
        space(controls,14);
        if (decisions!=null) results(results);
        else if (book!=null && error==null)
            text(results,browsing?"Loading selected page…":"Reading decisions…",14,DIM,false);
    }
}
