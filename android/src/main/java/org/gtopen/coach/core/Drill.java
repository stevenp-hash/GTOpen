package org.gtopen.coach.core;

import java.util.*;

/** Random BTN drill, or an illustrative decision from a selected tournament solve. */
public final class Drill {
    public enum Choice { FOLD, PASSIVE, AGGRESSIVE }
    private final Random random;
    private final int[] deck=new int[52];
    public Spot spot;
    public String ending;
    private int line=-1;
    private Scenario scenario;
    private int role;

    public int decision() {
        if (scenario!=null) return role;
        return spot.call>0 ? TextureBook.BTN_FACING : TextureBook.BTN_CHECKED;
    }

    /** Reject action lines outside the saved tree. */
    public int bookLine() {
        if (line<0 || ending!=null || spot.cards.length<5) return -1;
        int n=spot.cards.length-2;
        double expected=scenario==null ? TextureBook.pot(n,line) : scenario.pot(n,line);
        return Math.abs(spot.pot-spot.call-expected)<1e-6 ? line : -1;
    }

    public Drill(Random random, int stack) {
        this.random=random;
        for (int i=0;i<52;i++) {
            int j=random.nextInt(i+1);
            deck[i]=deck[j];
            deck[j]=i;
        }
        // Hero may put in at most the blind's remaining chips plus the live blind.
        spot=new Spot(Arrays.copyOf(deck,2),2.5,1,stack,1,1,"BTN",null);
    }

    public Drill(Random random,Scenario scenario,int line,int role,int[] known) {
        this(random,scenario.depth);
        if (!Cards.valid(known) || !scenario.supports(known.length-2,line,role))
            throw new IllegalArgumentException("Invalid practice line");
        this.scenario=scenario;
        this.line=line;
        for (int i=0;i<known.length;i++) {
            int j=i;
            while (deck[j]!=known[i]) j++;
            deck[j]=deck[i];
            deck[i]=known[i];
        }
        decision(known.length-2,role);
    }

    private void decision(int n,int nextRole) {
        role=nextRole;
        double call=(role&1)==0 ? 0 : scenario.bet(n,line);
        spot=new Spot(Arrays.copyOf(deck,n+2),scenario.pot(n,line)+call,call,scenario.behind(n,line),
                Math.max(1,call),1,role<2 ? scenario.oop : scenario.ip,null,true);
    }

    private void showdown(double pot,String opponent) {
        int[] board=Arrays.copyOf(deck,7);
        int hero=Cards.score(board,7);
        StringBuilder runout=new StringBuilder();
        for (int i=2;i<=6;i++) runout.append(Cards.display(deck[i])).append(" ");
        board[0]=deck[7]; board[1]=deck[8];
        int opp=Cards.score(board,7);
        ending=(hero==opp?"Split pot":hero>opp?"You won":opponent+" won")+"  ·  "+Spot.bb(pot)+" BB"
                +"\n"+runout+"\n"+opponent+"  "+Cards.display(deck[7])+" "+Cards.display(deck[8]);
    }

    private void advance(Choice action) {
        if (spot.call>0 && action==Choice.AGGRESSIVE) throw new IllegalArgumentException("No raises in this tree");
        int n=spot.cards.length-2;
        boolean first=role<2;
        // A check by the first player can lead to another decision on the same street.
        if (role==0 && action==Choice.PASSIVE && random.nextBoolean()) {
            decision(n,1);
            return;
        }
        // In this training simulation, the opponent calls our bets. On later
        // streets it randomly checks or bets where the tree allows both.
        int actionLine=spot.call>0 ? (first?1:2) : action==Choice.AGGRESSIVE ? (first?2:1) : 0;
        while (true) {
            double amount=actionLine==0?0:scenario.bet(n,line);
            if (n==5 || scenario.behind(n,line)-amount<1e-6) {
                showdown(scenario.pot(n,line)+2*amount,first?scenario.ip:scenario.oop);
                return;
            }
            line|=actionLine<<(2*(n-3));
            n++;
            if (!first) { decision(n,actionLine==1 || random.nextBoolean() ? 2 : 3); return; }
            if (actionLine!=1) { decision(n,0); return; }
            if (random.nextBoolean()) { decision(n,1); return; }
            actionLine=0; // Forced check after calling IP's bet, then IP checks back.
        }
    }

    public void choose(Choice action) {
        if (ending!=null) return;
        if (action==Choice.FOLD) {
            if (spot.call<=0) throw new IllegalArgumentException("Can check for free");
            ending="You folded";
            return;
        }
        if (scenario!=null) { advance(action); return; }
        double chips=action==Choice.PASSIVE ? spot.call : spot.wager();
        double pot=spot.pot+chips*2-spot.call;
        double left=spot.behind-chips;
        int n=spot.cards.length;
        if (n==7 || left<=0.0001) {
            showdown(pot,"BB");
            return;
        }
        boolean aggressive=action==Choice.AGGRESSIVE;
        if (n==2) line=aggressive ? 0 : -1;
        else if (line>=0) {
            if (aggressive && spot.call>0) line=-1; // Raise outside the saved tree.
            else line|=(aggressive ? 1 : spot.call>0 ? 2 : 0)<<(2*(n-5));
        }
        // Match the solver tree. BB checks after calling a postflop bet.
        boolean canLead=n==2 || !aggressive || line<0;
        double lead=canLead && random.nextBoolean() ? Math.min(left,Math.max(1,pot/2)) : 0;
        spot=new Spot(Arrays.copyOf(deck,n==2?5:n+1),pot+lead,lead,left,
                Math.max(1,lead),1,"BTN",null);
    }
}
