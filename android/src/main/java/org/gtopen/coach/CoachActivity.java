package org.gtopen.coach;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.gtopen.coach.core.*;

public final class CoachActivity extends Pane {
    private static final int OPEN_HISTORY=72;
    private LinearLayout output;
    private final Runnable refreshDecision=new Runnable(){
        @Override public void run() {
            session.refreshDecision();
            session.main.postDelayed(this,300_000);
        }
    };
    @Override protected void onResume() {
        super.onResume();
        session.main.postDelayed(refreshDecision,300_000);
    }
    @Override protected void onPause() {
        session.main.removeCallbacks(refreshDecision);
        super.onPause();
    }

    @Override public void changed() {
        heading("GTOpen",session.replaying()?"TOURNAMENT REPLAY":"MTT COACH");
        LinearLayout controls=body, analysis=body;
        if (!session.separate && getResources().getConfiguration().screenWidthDp>=600) {
            LinearLayout pair=group(body,true,0);
            pair.setGravity(Gravity.TOP);
            controls=group(pair,false,0);
            stretch(controls);
            space(pair,12);
            analysis=group(pair,false,0);
            stretch(analysis);
        }
        if (!session.separate) table(controls);
        else {
            Spot s=session.spot;
            text(body,Cards.street(s.cards.length)+"    "+s.seat+"    "+Spot.bb(s.pot)+" BB pot",16,INK,true);
            space(body,10);
        }
        output=group(analysis,false,SURFACE);
        output.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        advice();
        space(controls,10);
        boolean board=session.spot.cards.length>=5 && session.ending()==null;
        button(group(controls,true,0),board?"Explore this texture":"Positions & board textures",true,
                ()->startActivity(new Intent(this,TextureActivity.class).putExtra("board",board)));
        space(controls,8);
        button(group(controls,true,0),"Three-player pots  ·  BTN vs SB vs BB",false,
                ()->startActivity(new Intent(this,ThreeActivity.class)));
        space(controls,8);
        button(group(controls,true,0),"Expanded strategies  ·  Bets & raises",false,
                ()->startActivity(new Intent(this,ExpandedActivity.class)));
        space(controls,8);
        LinearLayout solver=group(controls,true,0);
        button(solver,"Open GTOpen solver",true,()->startActivity(new Intent(this,SolverActivity.class)));
        if (!session.replaying() && session.spot.cards.length>=5 && session.ending()==null) {
            button(solver,"Study board",false,()->startActivity(
                    new Intent(this,SolverActivity.class).putExtra("board",true)));
        }
        space(controls,14);
        LinearLayout actions=group(controls,true,0);
        if (!session.separate) button(actions,"Split table",false,this::split);
        button(actions,session.replaying()?"Practice":"New hand",false,session::deal);
        if (session.training!=null) {
            button(actions,"Exit spot",false,session::standard);
            space(controls,8);
            text(controls,session.training.preflop()+"\nIllustrative cards for this hand group. Opponents call bets and may check or bet randomly.",12,DIM,false);
        } else if (!session.replaying()) {
            button(actions,session.depth+" BB ▾",false,this::depth);
            space(controls,8);
            LinearLayout mode=group(controls,true,0);
            button(mode,"Chip EV",!session.bubble,()->mode(false));
            button(mode,"Bubble ICM",session.bubble,()->mode(true));
        }
        space(controls,8);
        LinearLayout review=group(controls,true,0);
        button(review,session.loading?"Reading…":"Import history",false,this::openHistory);
        if (session.file!=null) button(review,"Hands ("+session.file.hands.size()+")",false,this::pickHand);
        button(review,"How it works",false,this::explain);
        space(controls,12);
        text(controls,"70 tournament packs included  ·  Offline",13,MINT,true);
        space(controls,6);
        boolean connected=session.privateStudies.connected();
        if (session.transfer!=null) text(controls,session.transfer,13,MINT,true);
        else if (session.privateStudies.configured()) {
            button(group(controls,true,0),connected?"Private library  ·  Connected":"Connect private library",false,this::library);
            if (connected) {
                space(controls,8);
                button(group(controls,true,0),session.updateButton(),false,session::updates);
            }
        }
        if (session.updateMessage!=null) text(controls,session.updateMessage,13,DIM,false);
        if (connected && !session.replaying()) {
            space(controls,8);
            button(group(controls,true,0),"Online practice lookup  ·  "+(session.online?"On":"Off"),
                    session.online,this::onlineLookup);
        }
        space(controls,10);
        text(controls,"Import completed PokerCraft hands after closing GGPoker. Hand histories stay on this device.",12,DIM,false);
        scroll.scrollTo(0,0);
    }

    private void mode(boolean bubble) {
        session.bubble=bubble;
        session.show(session.spot);
    }

    private void ev(String label,double value,boolean best) {
        LinearLayout row=group(output,true,0);
        stretch(text(row,label,14,best?MINT:DIM,best));
        text(row,String.format(Locale.US,"%+.2f",value)+(session.result.bubble?" pp":" BB"),14,best?MINT:INK,true);
        space(output,6);
    }
    private void library() {
        if (!session.privateStudies.connected()) { connect(); return; }
        new AlertDialog.Builder(this).setTitle("Private library")
                .setMessage("Connected to "+BuildConfig.STUDY_REPO+". Your PC can be off. Disconnect removes this phone’s saved key. Previously downloaded packs stay available on this device.")
                .setNegativeButton("Close",null)
                .setNeutralButton("Disconnect",(d,i)->session.libraryAccess(null))
                .setPositiveButton("Replace token",(d,i)->connect()).show();
    }
    private void connect() {
        EditText token=new EditText(this);
        token.setHint("Fine-grained token");
        token.setSingleLine(true);
        token.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        token.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        token.setSaveEnabled(false);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Connect private library")
                .setMessage("Create a fine-grained GitHub token. Select Only select repositories → "+BuildConfig.STUDY_REPO+" and Contents → Read-only. Paste it here on your phone.\n\nConnecting turns on practice lookup. GitHub receives file requests. Cards and hand histories stay on your phone.")
                .setView(token).setNegativeButton("Cancel",null)
                .setNeutralButton("Open GitHub",null).setPositiveButton("Connect",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d->token.getText().clear());
        dialog.show();
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v->{
            String owner=BuildConfig.STUDY_REPO.split("/")[0];
            Uri url=Uri.parse("https://github.com/settings/personal-access-tokens/new").buildUpon()
                    .appendQueryParameter("name","GTOpen Coach")
                    .appendQueryParameter("target_name",owner).appendQueryParameter("contents","read").build();
            try { startActivity(new Intent(Intent.ACTION_VIEW,url)); }
            catch (ActivityNotFoundException e) { token.setError("Open GitHub token settings in your browser."); }
        });
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=token.getText().toString().trim();
            if (!StudyEndpoint.fineGrained(value)) {
                token.setError("Use a fine-grained GitHub token for the study repository.");
                return;
            }
            dialog.dismiss();
            session.libraryAccess(value);
        });
    }
    private void onlineLookup() {
        if (session.online) {
            session.setOnline(false);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Use online practice tables?")
                .setMessage("The coach checks GitHub for the matching decision table as you practise. GitHub receives requests for the catalogue and table files. Board cards, hole cards and hand histories stay on this phone. Recent tables are cached. Offline examples remain available.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Turn on",(d,i)->session.setOnline(true)).show();
    }
    @Override public void advice() {
        if (output==null) return;
        output.removeAllViews();
        if (session.ending()!=null) {
            text(output,"Hand complete",19,MINT,true);
            text(output,"Deal again to start another spot.",14,DIM,false);
            return;
        }
        if (session.error!=null) {
            text(output,session.error,15,GOLD,true);
            space(output,8);
            button(group(output,true,0),"Retry",false,()->session.show(session.spot));
            return;
        }
        Spot s=session.seen;
        Strategy.Result r=session.result;
        if (s==null || (r==null && session.saved==null && session.adaptive==null)) {
            text(output,s==null?"Reading the table…":"Looking up the spot…",16,DIM,false);
            return;
        }
        if (s.cards.length>=5) {
            if (session.online && !session.replaying() && session.onlineStatus!=null) {
                text(output,session.onlineStatus,12,DIM,false);
                space(output,5);
            }
            String change=Texture.change(s.cards);
            text(output,Texture.key(s.cards),17,INK,true);
            if (!change.isEmpty()) text(output,change,13,GOLD,true);
            space(output,8);
            String hand=Texture.holding(s.cards);
            if (session.saved!=null) {
                int n=s.cards.length-2, role=session.bookDecision(), path=session.line();
                TextureBook.Mix mix=session.saved.mixes.get(hand);
                text(output,(session.onlineMatch?"ONLINE TABLE":"PC SOLVE")+"   ·   TEXTURE AVERAGE   ·   CHIP EV",11,MINT,true);
                space(output,8);
                frequencies(output,mix,TextureBook.first(role),session.game().second(n,path,role),true);
                text(output,"Based on "+mix.boards+(mix.boards==1?" board":" boards")+" including "+mix.sample()+
                        ". Fixed ranges, half-pot bets, no raises. Individual hands vary.",13,DIM,false);
                space(output,10);
                LinearLayout details=group(output,true,0);
                button(details,"All hands",true,()->startActivity(new Intent(this,TextureActivity.class)
                        .putExtra("match",true)));
                button(details,"Estimate EV",false,()->{session.estimate=true;session.calculate();});
                if (!session.replaying() && s.opponents==1 && !session.bubble) {
                    space(output,8);
                    button(group(output,true,0),"Analyse my cards",false,()->{
                        session.refine=true;session.calculate();
                    });
                }
                return;
            }
            text(output,hand,15,MINT,true);
            if (session.refine) {
                space(output,6);
                button(group(output,true,0),"Back to texture mix",false,
                        ()->{session.refine=false;session.calculate();});
            }
            if (session.adaptive!=null) {
                AdaptiveStudy.Result a=session.adaptive;
                space(output,6);
                text(output,"ON-DEVICE ESTIMATE   ·   "+a.elapsedMs+" ms",12,GOLD,true);
                text(output,a.action,26,MINT,true);
                space(output,8);
                mixBar(output,a.permille,a.first,a.second);
                space(output,8);
                LinearLayout stats=group(output,true,0);
                metric(stats,"Equity",percent(a.equity));
                metric(stats,"Pot",Spot.bb(s.pot)+" BB");
                if (s.call>0) metric(stats,"To call",Spot.bb(s.call)+" BB");
                space(output,8);
                ev(a.first,a.firstEV,a.first.equals(a.action));
                ev(a.second,a.secondEV,a.second.equals(a.action));
                text(output,a.explanation,13,DIM,false);
                rangeOptions();
                return;
            }
            if (session.estimate) {
                space(output,6);
                button(group(output,true,0),"Back to texture mix",false,
                        ()->{session.estimate=false;session.calculate();});
            } else {
                text(output,session.replaying()?"Replay estimate · betting line unverified":
                        session.bubble?"Bubble estimate · library uses chip EV":
                        "Estimate · no saved mix for this spot",12,GOLD,false);
            }
            space(output,10);
        }
        StringBuilder cards=new StringBuilder();
        for (int i=0;i<s.cards.length;i++) {
            if (i==2) cards.append("   /   ");
            cards.append(Cards.display(s.cards[i])).append(" ");
        }
        text(output,"OCR   ·   "+cards,13,DIM,true);
        space(output,8);
        LinearLayout title=group(output,true,0);
        stretch(text(title,r.action,27,MINT,true));
        text(title,Cards.hand(s.cards),15,INK,true);
        space(output,10);
        LinearLayout stats=group(output,true,0);
        metric(stats,"Equity",percent(r.equity));
        metric(stats,r.bubble?"ICM price":"Need to call",s.call>0?percent(r.threshold):"Free");
        metric(stats,"Opponents",""+s.opponents);
        space(output,10);
        String why;
        if (r.action.equals("Fold")) why="Your estimated share doesn’t cover the call.";
        else if (r.action.equals(s.aggressive())) why="Adding "+Spot.bb(s.wager())+" BB gives the highest estimated return.";
        else if (s.call>0) why="Calling clears the price. Raising adds no estimated value.";
        else why="See the next card for free. Betting doesn’t improve your estimate.";
        if (s.call==s.behind && r.action.equals("Call")) why="The estimated return covers the all-in call.";
        if (s.cards.length==7 && r.action.equals("Check")) why="Take the showdown. Betting doesn’t improve your estimate.";
        text(output,why,14,INK,false);
        space(output,12);
        if (s.call>0) ev("Fold",0,r.action.equals("Fold"));
        ev(s.passive(),r.passiveEV,r.action.equals(s.passive()));
        if (s.wager()>s.call) ev(s.aggressive()+"  +"+Spot.bb(s.wager()),r.raiseEV,r.action.equals(s.aggressive()));
        String model=r.exactRiver?"All river combos":s.cards.length==2 && s.opponents==1 && !r.bubble?
                "GTOpen equity table":"16,000 samples";
        text(output,model+(r.bubble?"   ·   Bubble ICM\n4 left · payouts 50/30/20 · pp of prize pool":
                "   ·   Estimated chip EV\nNo future bets or ICM. Not a GTO solve."),12,DIM,false);
        rangeOptions();
    }
    private void rangeOptions() {
        space(output,10);
        text(output,"Opponent range",12,DIM,true);
        LinearLayout ranges=group(output,true,0);
        for (Strategy.Range range:Strategy.Range.values()) {
            String name=switch (range) {case WIDE -> "Wide"; case STANDARD -> "Standard"; case TIGHT -> "Tight";};
            button(ranges,name,session.range==range,()->{
                session.range=range;
                session.calculate();
            });
        }
    }

    private void split() {
        try {
            startActivity(new Intent(this,TableActivity.class).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT));
        } catch (ActivityNotFoundException | SecurityException e) {
            message("Split view","Open the unfolded phone’s Multi-Window menu and choose split screen. The inline table also works in one pane.");
        }
    }
    private void depth() {
        int[] values=Scenario.DEPTHS;
        String[] labels=new String[values.length];
        for (int i=0;i<values.length;i++) labels[i]=values[i]+" BB";
        new AlertDialog.Builder(this).setTitle("Deal at effective depth")
                .setItems(labels,(d,i)->{session.depth=values[i];session.deal();}).show();
    }
    private void message(String title,String body) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("OK",null).show();
    }
    private void explain() {
        message("Tournament practice",
                "Unfold your phone for side-by-side coaching. Split table opens a separate window. If it opens full screen, use Multi-Window or Recents to put GTOpen Coach alongside GTOpen Table.\n\n"+
                "Open Positions & board textures to choose an opener, responder, stack and pot type. All 70 packs are included. Connect your private library to check for updates or look up a practice decision. Practise this spot deals an example for the selected decision. Exit spot returns to random hands.\n\n"+
                "The app reads only its own card row. Raise to 2.2 BB in Chip EV practice for automatic lookup of installed textures. Percentages average solved hands of the same type. Blockers and kickers can change the exact play.\n\n"+
                "The separate EV estimate compares checking or calling with one bet or raise size and folding when facing a bet. + means chips added now.\n\n"+
                "When a heads-up chip EV practice mix is missing, the phone estimates a strategy for your actual cards. Analyse my cards also runs this estimate alongside a saved spot. It samples ranges and solves one betting round with no raises. Remaining cards are checked through.\n\n"+
                "Choose Wide, Standard or Tight to change the opponent range. The practice opponent calls raises. Replay responses are estimates based on the board, hand strength and price.\n\n"+
                "Bubble ICM models four left, three paid 50/30/20. It shows the estimated change in your prize share in percentage points (pp). ICM price assumes no ties. Chip EV ignores payouts. Neither models future betting, side pots, bounties or re-raises.\n\n"+
                "After closing GGPoker, open a completed PokerCraft tournament hand history (.txt or .zip). Step through Hero’s decisions. Names and files stay on your phone.");
    }
    private void openHistory() {
        if (session.loading) return;
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent,OPEN_HISTORY);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=OPEN_HISTORY || result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        session.loading=true;
        changed();
        session.worker.execute(()->{
            try (InputStream in=getContentResolver().openInputStream(uri)) {
                if (in==null) throw new IOException();
                History loaded=new History(in);
                session.main.post(()->{
                    session.loading=false;
                    if (!loaded.hands.isEmpty()) session.file=loaded;
                    session.refresh();
                    if (isDestroyed() || isFinishing()) return;
                    if (loaded.hands.isEmpty()) {
                        message("No playable decisions","Choose an English PokerCraft no-limit Hold’em tournament history with Hero cards, betting actions and a completed summary.");
                    } else {
                        pickHand();
                    }
                });
            } catch (IOException | RuntimeException e) {
                session.main.post(()->{
                    session.loading=false;
                    session.refresh();
                    if (isDestroyed() || isFinishing()) return;
                    message("Couldn’t read that file","Choose a text history or ZIP of text files under 12 MB.");
                });
            }
        });
    }
    private void pickHand() {
        History file=session.file;
        String[] items=new String[file.hands.size()];
        for (int i=0;i<items.length;i++) {
            History.Hand hand=file.hands.get(i);
            items[i]="#"+hand.id+"   ·   "+Cards.hand(hand.decisions.get(0).cards)+"   ·   "+hand.decisions.size()+" decisions";
        }
        new AlertDialog.Builder(this).setTitle(items.length+" hands  ·  "+file.skipped+" skipped")
                .setItems(items,(d,i)->session.load(file.hands.get(i))).show();
    }
}
