package org.gtopen.coach.core;

import java.util.*;

/** Late-position drill after everyone except BTN and BB has folded, with a dead SB and BB ante. */
public final class Drill {
    public enum Choice { FOLD, PASSIVE, AGGRESSIVE }
    private final Random random;
    private final int[] deck=new int[52];
    public Spot spot;
    public String ending;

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

    public void choose(Choice action) {
        if (ending!=null) return;
        if (action==Choice.FOLD) {
            if (spot.call<=0) throw new IllegalArgumentException("Can check for free");
            ending="You folded";
            return;
        }
        double chips=action==Choice.PASSIVE ? spot.call : spot.wager();
        double pot=spot.pot+chips*2-spot.call;
        double left=spot.behind-chips;
        int n=spot.cards.length;
        if (n==7 || left<=0.0001) {
            int[] board=Arrays.copyOf(deck,7);
            int hero=Cards.score(board,7);
            StringBuilder runout=new StringBuilder();
            for (int i=2;i<=6;i++) runout.append(Cards.display(deck[i])).append(" ");
            board[0]=deck[7]; board[1]=deck[8];
            int opp=Cards.score(board,7);
            ending=(hero==opp?"Split pot":hero>opp?"You won":"BB won")+"  ·  "+Spot.bb(pot)+" BB"
                    +"\n"+runout+"\nBB  "+Cards.display(deck[7])+" "+Cards.display(deck[8]);
            return;
        }
        // The practice opponent calls raises and either leads half pot or checks.
        double lead=random.nextBoolean() ? Math.min(left,Math.max(1,Math.round(pot*5)/10.0)) : 0;
        spot=new Spot(Arrays.copyOf(deck,n==2?5:n+1),pot+lead,lead,left,
                Math.max(1,lead),1,"BTN",null);
    }
}
