package org.gtopen.coach;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.*;
import org.gtopen.coach.core.*;

/** Offline browser of reach-weighted strategies. A board is an illustration, never the lookup key. */
public final class TextureActivity extends Pane {
    private int n=3, line, role=TextureBook.BTN_CHECKED, generation;
    private String wanted, focus;
    private Scenario game;
    private boolean missing;
    private long size;
    private List<TextureBook.Group> page=Collections.emptyList();
    private int selected;
    private boolean failed, reference;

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
        failed=missing=false;
        page=Collections.emptyList();
        render();
        if (!game.bundled && game.id.equals(session.transfer)) return;
        session.worker.execute(()->{
            try {
                if (!spot.bundled && !session.packs.cached(spot.id)) {
                    long bytes=session.packs.bytes(spot.id);
                    session.main.post(()->{
                        if (generation!=current || isDestroyed()) return;
                        size=bytes;
                        missing=true;
                        render();
                    });
                    return;
                }
                List<TextureBook.Group> results=session.book(spot,street,path,decision).groups();
                session.main.post(()->{
                    if (generation!=current || isDestroyed()) return;
                    page=results;
                    selected=wanted==null ? 0 : -1;
                    for (int i=0;i<page.size();i++) if (page.get(i).label().equals(wanted)) selected=i;
                    if (selected>=0) wanted=page.get(selected).label();
                    render();
                });
            } catch (IOException e) {
                session.main.post(()->{
                    if (generation==current && !isDestroyed()) { failed=true; render(); }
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
        new AlertDialog.Builder(this).setTitle("Offline study pack")
                .setMessage(chosen.model()+" · "+chosen.solvedDepth+" BB\n\nThis file is shared across matching positions. Removing it will require a new download for those spots.")
                .setPositiveButton("Update",(d,i)->session.transfer(chosen,false))
                .setNeutralButton("Remove",(d,i)->session.transfer(chosen,true))
                .setNegativeButton("Cancel",null).show();
    }
    private void downloadPanel(LinearLayout results) {
        LinearLayout state=group(results,false,SURFACE);
        if (!game.bundled && game.id.equals(session.transfer)) {
            text(state,"Updating study pack…",16,MINT,true);
        } else if (!game.bundled && (failed || missing)) {
            text(state,failed?"This table needs a new download.":"Save this matchup for offline study",16,INK,true);
            space(state,8);
            text(state,"One pack includes both players and all three streets. Downloads come from GitHub. Your cards and hand histories stay on the phone.",13,DIM,false);
            space(state,10);
            if (session.transfer==null) {
                String amount=size>0 && missing ? "  ·  "+((size+1023)/1024)+" KB":"";
                button(group(state,true,0),"Download pack"+amount,true,()->session.transfer(game,false));
            } else text(state,"Another pack is downloading…",13,DIM,false);
        } else text(state,failed?"Couldn’t open the bundled table. Reinstall the APK.":"Loading textures…",15,DIM,false);
        space(state,10);
        button(group(state,true,0),"Back to coach",false,this::finish);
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
        if (game.solvedDepth!=game.depth) text(controls,"Uses the 30 BB tree. Three half-pot bets fit at both depths.",12,GOLD,false);
        if (reference) text(controls,"Texture comparison only. Choose a training line below. The original hand may use different positions, stacks or bets.",13,GOLD,false);
        if (n>3) {
            space(controls,8);
            button(group(controls,true,0),game.history(n,line)+"  ▾",false,this::chooseLine);
        }
        space(controls,8);
        button(group(controls,true,0),game.role(role)+"  ▾",false,this::chooseRole);
        space(controls,12);
        if (!game.bundled && game.id.equals(session.failedId)) text(controls,session.transferError,14,GOLD,false);
        if (page.isEmpty()) { downloadPanel(results); return; }
        if (!game.bundled && session.transfer==null) {
            button(group(controls,true,0),"Saved offline  ·  Manage pack",false,this::manage);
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
