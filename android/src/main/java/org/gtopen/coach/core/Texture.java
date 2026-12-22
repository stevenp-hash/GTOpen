package org.gtopen.coach.core;

import java.util.Arrays;
import java.util.StringJoiner;

/** Coarse study groups. The two hole cards precede the visible board in deal order. */
public final class Texture {
    private Texture() {}

    private static final class Board {
        int ranks, pairs, trips, quads, suited;
        final int[] suits=new int[4];

        Board(int[] cards,int end) {
            if (end<5 || end>7) throw new IllegalArgumentException("Expected a flop, turn or river");
            for (int i=2;i<end;i++) {
                int bit=1<<(cards[i]/4);
                quads|=trips&bit;
                trips|=pairs&bit;
                pairs|=ranks&bit;
                ranks|=bit;
                suited=Math.max(suited,++suits[cards[i]&3]);
            }
        }
        int high() { return 31-Integer.numberOfLeadingZeros(ranks); }

        String pairing() {
            if (quads!=0) return "Quads";
            if (trips!=0) return pairs==trips ? "Trips" : "Full house";
            return Integer.bitCount(pairs)==2 ? "Two pair" : "Paired";
        }
        boolean doubleSuited() {
            int n=0;
            for (int count:suits) if (count==2) n++;
            return n==2;
        }
    }

    // Nine ordinary five-rank windows and the ace-low wheel. Count distinct ranks only.
    private static int window(int i) { return i==0 ? (1<<12)|15 : 31<<(i-1); }

    private static int connected(int ranks) {
        int best=0;
        for (int i=0;i<10;i++) best=Math.max(best,Integer.bitCount(ranks&window(i)));
        return best;
    }

    /** Board-only grouping, invariant to suit names and flop order. */
    public static String key(int[] cards) {
        Board b=new Board(cards,cards.length);
        StringJoiner key=new StringJoiner(" · ");
        int high=b.high();
        key.add(high==12 ? "Ace-high" : high>=8 ? "High" : high>=5 ? "Middle" : "Low");
        if (b.pairs!=0) key.add(b.pairing());
        key.add(switch (b.suited) {
            case 1 -> "Rainbow";
            case 2 -> cards.length==5 ? "Two-tone" : b.doubleSuited() ? "Double-suited" : "Two suited";
            case 3 -> cards.length==5 ? "Monotone" : "Three-flush";
            case 4 -> "Four-flush";
            default -> "Flush";
        });
        key.add(switch (connected(b.ranks)) {
            case 5 -> "Straight";
            case 4 -> "Four-straight";
            case 3 -> "Connected";
            default -> b.suited==1 ? "Dry" : "Disconnected";
        });
        return key.toString();
    }

    /** What the latest community card changed, without looking at any later street. */
    public static String change(int[] cards) {
        if (cards.length==5) return "";
        if (cards.length!=6 && cards.length!=7) throw new IllegalArgumentException("Expected a flop, turn or river");
        Board before=new Board(cards,cards.length-1);
        int last=cards[cards.length-1], rank=last/4, bit=1<<rank;
        StringJoiner change=new StringJoiner(" · ").setEmptyValue("Blank");
        if ((before.trips&bit)!=0) change.add("Makes quads");
        else if ((before.pairs&bit)!=0) change.add("Makes trips");
        else if ((before.ranks&bit)!=0) change.add("Pairs board");
        else if (rank>before.high()) change.add("Overcard");
        switch (before.suits[last&3]) {
            case 1 -> { if (cards.length==6) change.add("New flush draw"); }
            case 2 -> change.add("Third suited card");
            case 3 -> change.add("Four-flush");
            case 4 -> change.add("Flush on board");
        }
        int now=connected(before.ranks|bit);
        if (now>=3 && now>connected(before.ranks))
            change.add(now==5 ? "Straight on board" : now==4 ? "Four-straight" : "Connects ranks");
        return change.toString();
    }

    private static String made(int[] cards,Board b,int score) {
        int kind=score>>>20, rank=(score>>>16)&15;
        boolean pocket=cards[0]/4==cards[1]/4;
        if (kind==1) {
            if (b.pairs!=0) return "Board pair";
            int above=Integer.bitCount(b.ranks>>>(rank+1));
            if (above==0) return pocket ? "Overpair" : "Top pair";
            return above==1 ? "Second pair" : "Low pair";
        }
        if (kind==2 && Integer.bitCount(b.pairs)==2
                && b.pairs==((1<<rank)|(1<<((score>>>12)&15)))) return "Board two pair";
        if (kind==3) {
            if (b.trips!=0) return "Board trips";
            return pocket ? "Set" : "Trips";
        }
        if (kind==7 && b.quads!=0) return "Board quads";
        return Cards.CATEGORY[kind];
    }

    /** One-card draws using a hole card. A shared four-flush or four-straight alone is no draw. */
    public static String holding(int[] cards) {
        if (!Cards.valid(cards)) throw new IllegalArgumentException("Invalid cards");
        Board b=new Board(cards,cards.length);
        int score=Cards.score(cards,cards.length), kind=score>>>20;
        if (cards.length==7 && score==Cards.score(Arrays.copyOfRange(cards,2,7),5))
            return "Board plays";
        String base=made(cards,b,score);
        if (cards.length==7 || kind>=5) return base;

        boolean flush=false;
        for (int i=0;i<2;i++) if (++b.suits[cards[i]&3]==4) flush=true;
        int ranks=b.ranks|(1<<(cards[0]/4))|(1<<(cards[1]/4));
        // Scan high to low. On 6789, a 5 gives a player holding 4 only the board
        // straight. A ten does give a player holding J a higher straight.
        int outs=0, shared=0;
        if (kind<4) for (int i=9;i>=0;i--) {
            int run=window(i), missing=run&~ranks;
            if (Integer.bitCount(missing)!=1) continue;
            if ((run&ranks&~b.ranks)==0) shared|=missing;
            else outs|=missing&~shared;
        }
        if (!flush && outs==0) return base;
        String draw=flush ? "flush draw" : "";
        if (outs!=0) draw+=(flush ? " + " : "")+(Integer.bitCount(outs)>1 ? "straight draw" : "gutshot");
        return kind==0 ? Character.toUpperCase(draw.charAt(0))+draw.substring(1) : base+" + "+draw;
    }
}
