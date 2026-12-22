package org.gtopen.coach;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.*;
import org.gtopen.coach.core.*;

/** Offline browser of reach-weighted strategies. A board is an illustration, never the lookup key. */
public final class TextureActivity extends Pane {
    private int depth=20, n=3, line, role=TextureBook.BTN_CHECKED, generation;
    private String wanted, focus, loaded;
    private List<TextureBook.Group> page=Collections.emptyList();
    private int selected;
    private boolean failed, reference;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state!=null) {
            depth=state.getInt("depth"); n=state.getInt("street");
            line=state.getInt("path"); role=state.getInt("role");
            wanted=state.getString("texture"); focus=state.getString("hand");
            reference=state.getBoolean("reference");
        } else if (getIntent().getBooleanExtra("match",false) && session.saved!=null) {
            depth=session.depth; n=session.seen.cards.length-2;
            line=session.line(); role=session.bookDecision();
            wanted=session.saved.label(); focus=Texture.holding(session.seen.cards);
        } else {
            if (!session.replaying() && session.coveredDepth()) depth=session.depth;
            if (getIntent().getBooleanExtra("board",false) && session.seen!=null && session.seen.cards.length>=5) {
                int[] cards=session.seen.cards;
                n=cards.length-2;
                wanted=Texture.key(cards)+(n==3?"":"\n"+Texture.change(cards));
                focus=Texture.holding(cards);
                reference=session.line()<0 || !session.coveredDepth();
                if (!reference) {
                    line=session.line();
                    role=session.bookDecision();
                }
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("depth",depth); state.putInt("street",n);
        state.putInt("path",line); state.putInt("role",role);
        state.putString("texture",wanted); state.putString("hand",focus);
        state.putBoolean("reference",reference);
    }

    @Override public void advice() {}
    @Override public void changed() {
        String key=TextureBook.page(depth,n,line,role);
        if (key.equals(loaded)) { render(); return; }
        int current=++generation, d=depth, street=n, path=line, decision=role;
        loaded=key;
        failed=false;
        page=Collections.emptyList();
        render();
        session.worker.execute(()->{
            try {
                List<TextureBook.Group> results=session.book(d,street,path,decision).groups();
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
        int[] values=TextureBook.lines(n);
        String[] names=new String[values.length];
        for (int i=0;i<values.length;i++) names[i]=TextureBook.history(n,values[i]).replace("\n","  /  ");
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
        for (int i=0;i<values.length;i++) names[i]=TextureBook.DECISIONS[values[i]];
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
        LinearLayout depths=group(controls,true,0);
        for(int v:new int[]{12,20,30}) button(depths,v+" BB",depth==v,()->{depth=v;changed();});
        space(controls,8);
        LinearLayout streets=group(controls,true,0);
        for(int v:new int[]{3,4,5}) button(streets,Cards.street(v+2),n==v,()->{
            if (n==v) return;
            n=v; line=0; wanted=null; focus=null; reference=false; changed();
        });
        space(controls,10);
        text(controls,"BTN opens 2.2 BB  ·  BB calls  ·  BB ante",13,DIM,true);
        if (reference) text(controls,"Texture comparison only. Choose a training line below. The original hand may use different positions, stacks or bets.",13,GOLD,false);
        if (n>3) {
            space(controls,8);
            button(group(controls,true,0),TextureBook.history(n,line)+"  ▾",false,this::chooseLine);
        }
        space(controls,8);
        button(group(controls,true,0),TextureBook.DECISIONS[role]+"  ▾",false,this::chooseRole);
        space(controls,12);
        if (page.isEmpty()) {
            text(controls,failed?"Couldn’t open this table. Reinstall the complete APK.":"Loading textures…",14,GOLD,true);
            return;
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
        double pot=TextureBook.pot(n,line);
        text(info,"Opening pot "+Spot.bb(pot)+" BB   ·   Bet "+Spot.bb(TextureBook.bet(depth,n,line))+" BB",13,DIM,false);
        space(info,8);
        int count=g.range().boards;
        text(info,count+(count==1?" board":" boards")+" in this group. Frequencies average hands that reach this decision. Kickers and blockers can change the play.",13,DIM,false);
        space(controls,8);
        LinearLayout bottom=group(controls,true,0);
        button(bottom,"Back to coach",false,this::finish);
        button(bottom,"Solve details",false,()->details(g));
        space(controls,14);
        String first=TextureBook.first(role), second=TextureBook.second(depth,n,line,role);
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
                .setMessage("These are offline GTOpen solves for a heads-up pot after a 2.2 BB button open and big blind call. The small blind folded. The pot includes a 1 BB ante.\n\n"+
                "The model uses fixed opening and defending ranges, chip EV, half-pot bets capped at all-in, and no raises. BB checks after calling a postflop bet. No rake, bounties or payout pressure.\n\n"+
                "The highest measured exploitability of the original flop solves in this group was "+
                String.format(Locale.US,"%.3f",g.gap/1000.0)+"% of the initial pot. This measures convergence within that tree. Grouping boards and hands adds uncertainty.\n\n"+
                "High covers ten through king, Middle covers seven through nine, and Low covers six or below. Connected means three ranks fit in a possible straight. The last line describes how the latest card changed the board.")
                .setPositiveButton("OK",null).show();
    }
}
