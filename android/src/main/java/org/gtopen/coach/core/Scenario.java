package org.gtopen.coach.core;

import java.util.*;

/** Heads-up postflop geometry after the open and response in preflop action order. */
public final class Scenario {
    public static final String[] SEATS={"UTG","UTG+1","MP","LJ","HJ","CO","BTN","SB","BB"};
    public static final int[] DEPTHS={8,12,20,30,50,100};
    public static final int BTN=6, SB=7, BB=8;
    public final int opener, responder, depth, solvedDepth;
    public final boolean threeBet, bundled;
    public final String id, oop, ip, profile;
    public final double paid, initialPot;

    public Scenario(int opener,int responder,int depth,boolean threeBet) {
        if (opener<0 || opener>=responder || responder>BB || Arrays.binarySearch(DEPTHS,depth)<0)
            throw new IllegalArgumentException("Invalid tournament spot");
        this.opener=opener;
        this.responder=responder;
        this.depth=depth;
        this.threeBet=threeBet;
        boolean blinds=opener==SB;
        boolean openerFirst=blinds || responder<SB;
        oop=SEATS[openerFirst?opener:responder];
        ip=SEATS[openerFirst?responder:opener];
        paid=threeBet ? (depth==8 ? 4.4 : openerFirst?6.6:7.5) : 2.2;
        // The two live bets already include any blinds posted by these players.
        double dead=1+(opener!=SB && responder!=SB ? 0.5 : 0)+(responder==BB ? 0 : 1);
        initialPot=paid*2+dead;
        profile=blinds?"blinds":(opener<4?"early-":"late-")+
                (responder<SB?"field":responder==SB?"sb":"bb");
        // Half-pot bets on all three streets cost 0.5 + 1 + 2 initial pots.
        // All deeper stacks have identical action amounts and chip payoffs in this model.
        solvedDepth=!threeBet && depth>30 ? 30 : depth;
        bundled=opener==BTN && responder==BB && !threeBet && (depth==12 || depth==20 || depth==30);
        id=(threeBet?"three-":"single-")+profile+"-"+solvedDepth;
    }

    public String seats() { return SEATS[opener]+" vs "+SEATS[responder]; }
    public String model() {
        if (bundled) return "Button open against BB";
        if (opener==SB) return "Blind versus blind";
        String group=opener<4?"UTG–LJ":"HJ–BTN";
        return group+" vs "+(responder<SB?"non-blind":SEATS[responder]);
    }
    public String preflop() {
        String a=SEATS[opener], b=SEATS[responder];
        return a+" opens 2.2 BB  ·  "+b+(threeBet?" 3-bets to "+Spot.bb(paid)+" BB  ·  "+a+" calls":" calls");
    }
    public String page(int n,int line,int role) {
        return TextureBook.page(solvedDepth,n,line,role);
    }
    public String role(int decision) {
        return switch(decision) {
            case 0 -> oop+" first to act";
            case 1 -> oop+" facing "+ip+" bet";
            case 2 -> ip+" after "+oop+" checks";
            case 3 -> ip+" facing "+oop+" bet";
            default -> throw new IllegalArgumentException("Unknown decision");
        };
    }
    private String past(int action) {
        return switch(action) {
            case 0 -> "Both checked";
            case 1 -> ip+" bet, "+oop+" called";
            case 2 -> oop+" bet, "+ip+" called";
            default -> throw new IllegalArgumentException("Invalid action");
        };
    }
    public String history(int n,int line) {
        return n==3 ? preflop() : "Flop · "+past(line&3)+(n==5?"\nTurn · "+past(line>>2):"");
    }
    public double pot(int n,int line) {
        double result=initialPot;
        for (int i=0;i<n-3;i++) if (((line>>(2*i))&3)!=0) result*=2;
        return result;
    }
    public double behind(int n,int line) { return depth-paid-(pot(n,line)-initialPot)/2; }
    public double bet(int n,int line) { return Math.min(pot(n,line)/2,behind(n,line)); }
    public String second(int n,int line,int role) {
        if ((role&1)==1) return "Call";
        return bet(n,line)==behind(n,line) ? "All-in" : "Bet ½ pot";
    }
    public int[] lines(int n) {
        // A bet that commits either player's stack ends decisions for both players.
        return Arrays.stream(TextureBook.lines(n)).filter(l->behind(n,l)>1e-6).toArray();
    }
    public boolean supports(int n,int line,int role) {
        return n>=3 && n<=5 && Arrays.binarySearch(lines(n),line)>=0 &&
                (TextureBook.previous(n,line)!=1 || role==1 || role==2) && role>=0 && role<=3;
    }
}
