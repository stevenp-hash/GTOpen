package org.gtopen.coach.core;

import java.util.Locale;

/** Chips are measured in BB. Pot includes the opposing bet, excludes our next action. */
public final class Spot {
    public final int[] cards;
    public final double pot, call, behind, minRaise;
    public final int opponents;
    public final String seat, played;
    private final boolean noRaise;

    public Spot(int[] cards, double pot, double call, double behind, double minRaise,
                int opponents, String seat, String played) {
        this(cards,pot,call,behind,minRaise,opponents,seat,played,false);
    }
    Spot(int[] cards, double pot, double call, double behind, double minRaise,
         int opponents, String seat, String played,boolean noRaise) {
        if (!Cards.valid(cards) || !(pot>0 && call>=0 && behind>0 && minRaise>0)
                || opponents<1 || opponents>8 || !Double.isFinite(pot+call+behind+minRaise))
            throw new IllegalArgumentException("Incomplete decision");
        this.cards=cards.clone();
        this.pot=pot;
        this.call=Math.min(call,behind);
        this.behind=behind;
        this.minRaise=minRaise;
        this.opponents=opponents;
        this.seat=seat;
        this.played=played;
        this.noRaise=noRaise;
    }

    public double wager() {
        if (noRaise && call>0) return call;
        double extra = cards.length==2 ? Math.max(1.2,call*1.2) : (pot+call)*0.5;
        return Math.min(behind,call+Math.max(extra,minRaise));
    }
    public String passive() { return call>0 ? "Call" : "Check"; }
    public String aggressive() { return wager()==behind ? "All-in" : call>0 || cards.length==2 ? "Raise" : "Bet"; }
    public static String bb(double v) { return String.format(Locale.US,"%.2f",v).replaceAll("0+$","").replaceAll("[.]$",""); }

    public Spot readAs(int[] seen) {
        return new Spot(seen,pot,call,behind,minRaise,opponents,seat,played,noRaise);
    }
}
