package org.gtopen.coach.core;

/**
 * Four left, three paid. Malmuth-Harville recurrence from crates/solver/src/icm.rs,
 * specialised to the BTN versus BB drill. Payoffs are percentage points of prizes.
 */
public final class Bubble {
    private static final double[] PRIZES={50,30,20};
    private final double depth;
    private final double baseline;
    public final double price;
    private final double[] passive, aggressive;

    public Bubble(Spot s,int depth) {
        if (s.opponents!=1 || depth<1 || Math.abs(s.pot+2*s.behind-s.call-2*depth-1.5)>1e-6)
            throw new IllegalArgumentException("Use the four-seat drill only");
        this.depth=depth;
        baseline=share(s.behind);
        passive=outcomes(s,s.call);
        aggressive=outcomes(s,s.wager());
        price=s.call==0 ? 0 : -passive[0]/(passive[2]-passive[0]);
    }

    private double[] outcomes(Spot s,double chips) {
        double left=s.behind-chips;
        double finalPot=s.pot+chips*2-s.call;
        return new double[]{share(left)-baseline,share(left+finalPot/2)-baseline,
                share(left+finalPot)-baseline};
    }

    private double share(double hero) {
        // SB has posted 0.5. The covering BB posted the extra 1 BB ante.
        double[] stacks={hero,2*depth+1.5-hero,depth-0.5,depth};
        return prize(stacks,0,0,4*depth+1);
    }

    private static double prize(double[] stacks,int placed,int place,double remaining) {
        if (place==PRIZES.length || stacks[0]<=0) return 0;
        double ev=PRIZES[place]*stacks[0]/remaining;
        for (int i=1;i<stacks.length;++i) {
            if ((placed&(1<<i))==0 && stacks[i]>0)
                ev+=stacks[i]/remaining*prize(stacks,placed|(1<<i),place+1,remaining-stacks[i]);
        }
        return ev;
    }

    public double value(boolean raise,double equity,double ties) {
        double[] pay=raise?aggressive:passive;
        double wins=equity-ties/2;
        return (1-wins-ties)*pay[0]+ties*pay[1]+wins*pay[2];
    }
}
