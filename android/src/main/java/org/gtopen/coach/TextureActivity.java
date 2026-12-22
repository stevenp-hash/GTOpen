package org.gtopen.coach;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.*;
import org.gtopen.coach.core.*;

/** Open the local study first, then check the selected decision when online lookup is enabled. */
public final class TextureActivity extends Pane {
    private int n=3, line, role=TextureBook.BTN_CHECKED, generation;
    private String wanted, focus;
    private Scenario game;
    private boolean installed, fromStudy;
    private List<TextureBook.Group> page=Collections.emptyList();
    private int selected;
    private boolean failed, reference;
    private boolean resumed;
    private java.util.concurrent.Future<?> download;
    private final Runnable refresh=this::checkPage;

    @Override protected void onResume() {
        super.onResume();
        resumed=true;
        checkPage();
    }
    @Override protected void onPause() {
        resumed=false;
        if (download!=null) download.cancel(true);
        session.main.removeCallbacks(refresh);
        super.onPause();
    }
    private void checkPage() {
        session.main.removeCallbacks(refresh);
        if (download!=null) download.cancel(true);
        if (!resumed || !session.online || session.replaying()) return;
        session.main.postDelayed(refresh,300_000);
        int current=generation;
        download=session.browse(game,n,line,role,verified->{
            if (generation!=current || !resumed || !hasWindowFocus()) return;
            List<TextureBook.Group> groups=verified.groups();
            int match=wanted==null ? 0 : -1;
            for (int i=0;i<groups.size();i++) if (groups.get(i).label().equals(wanted)) match=i;
            if (match<0 && selected>=0 && !page.isEmpty()) return;
            failed=false;
            page=groups;
            selected=match;
            if (selected>=0) wanted=page.get(selected).label();
            fromStudy=true;
            render();
        });
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state!=null) {
            game=new Scenario(state.getInt("open"),state.getInt("reply"),state.getInt("depth"),state.getBoolean("three"));
            n=state.getInt("street");
            line=state.getInt("path"); role=state.getInt("role");
            wanted=state.getString("texture"); focus=state.getString("hand");
            reference=state.getBoolean("reference");
        } else if (getIntent().getBooleanExtra("match",false) && session.saved!=null) {
            game=session.game(); n=session.seen.cards.length-2;
            line=session.line(); role=session.bookDecision();
            wanted=session.saved.label(); focus=Texture.holding(session.seen.cards);
        } else {
            game=session.replaying()?new Scenario(Scenario.BTN,Scenario.BB,20,false):session.game();
            if (getIntent().getBooleanExtra("board",false) && session.seen!=null && session.seen.cards.length>=5) {
                int[] cards=session.seen.cards;
                n=cards.length-2;
                wanted=Texture.key(cards)+(n==3?"":"\n"+Texture.change(cards));
                focus=Texture.holding(cards);
                reference=session.line()<0;
                if (!reference) {
                    line=session.line();
                    role=session.bookDecision();
                }
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("open",game.opener); state.putInt("reply",game.responder);
        state.putBoolean("three",game.threeBet); state.putInt("depth",game.depth); state.putInt("street",n);
        state.putInt("path",line); state.putInt("role",role);
        state.putString("texture",wanted); state.putString("hand",focus);
        state.putBoolean("reference",reference);
    }

    @Override public void advice() {}
    @Override public void changed() {
        int current=++generation, street=n, path=line, decision=role;
        Scenario spot=game;
        TextureBook study=getIntent().getBooleanExtra("match",false) ? session.onlineBook(spot,street,path,decision) : null;
        fromStudy=study!=null;
        failed=installed=false;
        page=Collections.emptyList();
        render();
        checkPage();
        session.worker.execute(()->{
            try {
                boolean downloaded=study==null && !spot.bundled && session.packs.cached(spot.id);
                List<TextureBook.Group> results=(study!=null ? study : session.book(spot,street,path,decision)).groups();
                session.main.post(()->{
                    if (generation!=current || isDestroyed()) return;
                    installed=downloaded;
                    if (fromStudy && !page.isEmpty()) return;
                    page=results;
                    selected=wanted==null ? 0 : -1;
                    for (int i=0;i<page.size();i++) if (page.get(i).label().equals(wanted)) selected=i;
                    if (selected>=0) wanted=page.get(selected).label();
                    render();
                });
            } catch (IOException e) {
                session.main.post(()->{
                    if (generation==current && !isDestroyed() && page.isEmpty()) { failed=true; render(); }
                });
            }
        });
    }
    private void switchGame(int open,int response,int depth,boolean three) {
        game=new Scenario(open,response,depth,three);
        if (!game.supports(n,line,role)) line=0;
        if (focus==null) wanted=null;
        else reference=true;
        changed();
        scroll.scrollTo(0,0);
    }
    private void chooseSeat(boolean opening) {
        int start=opening ? 0 : game.opener+1;
        String[] seats=Arrays.copyOfRange(Scenario.SEATS,start,opening ? Scenario.BB : Scenario.SEATS.length);
        new AlertDialog.Builder(this).setTitle(opening?"Opening position":"Responding position")
                .setItems(seats,(d,i)->{
                    int open=opening?i:game.opener;
                    int reply=opening?Math.max(i+1,game.responder):start+i;
                    switchGame(open,reply,game.depth,game.threeBet);
                }).show();
    }
    private void chooseDepth() {
        String[] depths=new String[Scenario.DEPTHS.length];
        for(int i=0;i<depths.length;i++) depths[i]=Scenario.DEPTHS[i]+" BB";
        new AlertDialog.Builder(this).setTitle("Effective starting stack")
                .setItems(depths,(d,i)->switchGame(game.opener,game.responder,Scenario.DEPTHS[i],game.threeBet)).show();
    }
    private void manage() {
        Scenario chosen=game;
        new AlertDialog.Builder(this).setTitle("Restore this pack?")
                .setMessage(chosen.model()+" · "+chosen.solvedDepth+" BB\n\nThis removes the downloaded copy for all matching positions. The included version stays available offline.")
                .setPositiveButton("Restore included version",(d,i)->session.restore(chosen))
                .setNegativeButton("Cancel",null).show();
    }
    private void select(int pos) {
        selected=(pos+page.size())%page.size();
        wanted=page.get(selected).label();
        focus=null; reference=false;
        render();
        scroll.scrollTo(0,0);
    }
    private void chooseTexture() {
        Map<String,List<Integer>> sets=new LinkedHashMap<>();
        for (int i=0;i<page.size();i++) {
            String title=page.get(i).texture;
            String family=title.substring(0,title.indexOf(" · "));
            sets.computeIfAbsent(family,x->new ArrayList<>()).add(i);
        }
        String[] names=sets.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Highest board card")
                .setItems(names,(d,i)->{
                    List<Integer> positions=sets.get(names[i]);
                    String[] labels=new String[positions.size()];
                    for (int j=0;j<labels.length;j++) {
                        TextureBook.Group g=page.get(positions.get(j));
                        labels[j]=g.texture.substring(names[i].length()+3)+(g.change.isEmpty()?"":"  /  "+g.change);
                    }
                    new AlertDialog.Builder(this).setTitle(names[i]+" textures")
                            .setItems(labels,(dialog,k)->select(positions.get(k))).show();
                }).show();
    }
    private void chooseLine() {
        int[] values=game.lines(n);
        String[] names=new String[values.length];
        for (int i=0;i<values.length;i++) names[i]=game.history(n,values[i]).replace("\n","  /  ");
        new AlertDialog.Builder(this).setTitle("Previous streets")
                .setItems(names,(d,i)->{
                    line=values[i];
                    if (TextureBook.previous(n,line)==1 && (role==0 || role==3)) role=TextureBook.BTN_CHECKED;
                    changed();
                }).show();
    }
    private void chooseRole() {
        int[] values=TextureBook.decisions(n,line);
        String[] names=new String[values.length];
        for (int i=0;i<values.length;i++) names[i]=game.role(values[i]);
        new AlertDialog.Builder(this).setTitle("Decision")
                .setItems(names,(d,i)->{role=values[i]; focus=null; changed();}).show();
    }

    private void render() {
        heading("Board textures","MTT   ·   CHIP EV");
        LinearLayout controls=body, results=body;
        if (getResources().getConfiguration().screenWidthDp>=600) {
            LinearLayout pair=group(body,true,0);
            pair.setGravity(android.view.Gravity.TOP);
            controls=group(pair,false,0); stretch(controls);
            space(pair,12);
            results=group(pair,false,0); stretch(results);
        }
        LinearLayout seats=group(controls,true,0);
        button(seats,"Open\n"+Scenario.SEATS[game.opener]+" ▾",false,()->chooseSeat(true));
        button(seats,(game.threeBet?"3-bet":"Call")+"\n"+Scenario.SEATS[game.responder]+" ▾",false,()->chooseSeat(false));
        button(seats,"Stack\n"+game.depth+" BB ▾",false,this::chooseDepth);
        space(controls,8);
        LinearLayout kinds=group(controls,true,0);
        button(kinds,"Single raise",!game.threeBet,()->switchGame(game.opener,game.responder,game.depth,false));
        button(kinds,"3-bet pot",game.threeBet,()->switchGame(game.opener,game.responder,game.depth,true));
        space(controls,8);
        LinearLayout streets=group(controls,true,0);
        for(int v:new int[]{3,4,5}) button(streets,Cards.street(v+2),n==v,()->{
            if (n==v) return;
            n=v; line=0; wanted=null; focus=null; reference=false; changed();
        });
        space(controls,10);
        text(controls,game.preflop(),13,INK,true);
        text(controls,game.model()+"  ·  "+Spot.bb(game.initialPot)+" BB flop pot",13,DIM,false);
        if (fromStudy) text(controls,"Downloaded decision table",12,MINT,true);
        if (game.solvedDepth!=game.depth) text(controls,"Uses the 30 BB tree. Three half-pot bets fit at both depths.",12,GOLD,false);
        if (reference) text(controls,"Texture comparison only. Choose a training line below. The original hand may use different positions, stacks or bets.",13,GOLD,false);
        if (n>3) {
            space(controls,8);
            button(group(controls,true,0),game.history(n,line)+"  ▾",false,this::chooseLine);
        }
        space(controls,8);
        button(group(controls,true,0),game.role(role)+"  ▾",false,this::chooseRole);
        space(controls,12);
        if (page.isEmpty()) {
            text(results,failed?"Couldn’t open this table. Check the installation.":"Loading textures…",15,DIM,false);
            if (failed) button(group(results,true,0),"Back to coach",false,this::finish);
            return;
        }
        if (installed && session.transfer==null) {
            button(group(controls,true,0),"Downloaded copy  ·  Restore original",false,this::manage);
            space(controls,8);
        }
        if (selected<0) {
            text(controls,wanted,16,INK,true);
            text(controls,"No saved example for this texture and line.",14,GOLD,false);
            space(controls,8);
            button(group(controls,true,0),"Choose a saved texture",true,this::chooseTexture);
            button(group(controls,true,0),"Back to coach",false,this::finish);
            return;
        }
        TextureBook.Group g=page.get(selected);
        button(group(controls,true,0),g.label()+"  ▾",true,this::chooseTexture);
        space(controls,8);
        LinearLayout navigate=group(controls,true,0);
        button(navigate,"Previous",false,()->select(selected-1));
        button(navigate,"Next   "+(selected+1)+" / "+page.size(),false,()->select(selected+1));
        space(controls,12);
        LinearLayout info=group(controls,false,SURFACE);
        text(info,"Example   "+g.range().sample(),17,INK,true);
        space(info,6);
        double pot=game.pot(n,line);
        text(info,"Opening pot "+Spot.bb(pot)+" BB   ·   Bet "+Spot.bb(game.bet(n,line))+" BB",13,DIM,false);
        space(info,8);
        int count=g.range().boards;
        text(info,count+(count==1?" board":" boards")+" in this group. Frequencies average hands that reach this decision. Kickers and blockers can change the play.",13,DIM,false);
        space(controls,8);
        button(group(controls,true,0),"Practise this spot",true,()->{
            if (session.practise(game,line,role,g)) finish();
            else android.widget.Toast.makeText(this,"Choose a texture with a hand example",android.widget.Toast.LENGTH_SHORT).show();
        });
        space(controls,8);
        LinearLayout bottom=group(controls,true,0);
        button(bottom,"Back to coach",false,this::finish);
        button(bottom,"Solve details",false,()->details(g));
        space(controls,14);
        String first=TextureBook.first(role), second=game.second(n,line,role);
        frequencies(results,g.range(),first,second,focus==null);
        TextureBook.Mix highlight=focus==null?null:g.mixes.get(focus);
        if (focus!=null && highlight==null) {
            text(results,"No saved mix for "+focus.toLowerCase(Locale.ROOT)+" in this group.",13,GOLD,false);
            space(results,12);
        }
        if (highlight!=null) frequencies(results,highlight,first,second,true);
        for(TextureBook.Mix mix:g.mixes.values()) {
            if (mix==g.range() || mix==highlight) continue;
            frequencies(results,mix,first,second,false);
        }
    }

    private void details(TextureBook.Group g) {
        new AlertDialog.Builder(this).setTitle("How to read these mixes")
                .setMessage(game.preflop()+". The pot includes a 1 BB ante. "+game.oop+" acts first after the flop.\n\n"+
                "Range model · "+game.model()+". Nearby positions share fixed ranges. Practice deals illustrate a hand group and can fall outside those ranges.\n\n"+
                "The model uses chip EV and half-pot bets capped at all-in. No postflop raises. "+game.oop+" checks after calling a bet. No rake, bounties or payout pressure.\n\n"+
                "The highest measured exploitability of the original flop solves in this group was "+
                String.format(Locale.US,"%.3f",g.gap/1000.0)+"% of the initial pot. This measures convergence within that tree. Grouping boards and hands adds uncertainty.\n\n"+
                "High covers ten through king, Middle covers seven through nine, and Low covers six or below. Connected means three ranks fit in a possible straight. The last line describes how the latest card changed the board.")
                .setPositiveButton("OK",null).show();
    }
}
