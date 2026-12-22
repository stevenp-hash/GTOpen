package org.gtopen.coach.core;

import java.util.*;

// Same encoding and hand ordering as crates/solver/src/{cards,evaluator}.rs.
public final class Cards {
    public static final String RANK = "23456789TJQKA", SUIT = "cdhs", SYMBOL = "♣♦♥♠";
    public static final String[] CATEGORY = {"High card", "One pair", "Two pair", "Trips",
            "Straight", "Flush", "Full house", "Quads", "Straight flush"};

    public static int parse(String s) {
        s = s.trim().toLowerCase(Locale.ROOT).replace("10","t");
        if (s.length() != 2) throw new IllegalArgumentException("Card length");
        int r = RANK.indexOf(Character.toUpperCase(s.charAt(0))), u = SUIT.indexOf(s.charAt(1));
        if (r < 0 || u < 0) throw new IllegalArgumentException("Unknown card");
        return r*4 + u;
    }

    public static boolean valid(int[] cards) {
        if (cards.length != 2 && (cards.length < 5 || cards.length > 7)) return false;
        long seen = 0;
        for (int c : cards) {
            if (c < 0 || c >= 52 || (seen & (1L << c)) != 0) return false;
            seen |= 1L << c;
        }
        return true;
    }

    public static String street(int n) {
        return switch (n) {
            case 2 -> "Preflop"; case 5 -> "Flop"; case 6 -> "Turn"; case 7 -> "River";
            default -> throw new IllegalArgumentException("Incomplete street");
        };
    }

    public static int index(int a, int b) {
        int hi = Math.max(a,b) / 4, lo = Math.min(a,b) / 4;
        return (a & 3) == (b & 3) ? hi*13+lo : lo*13+hi;
    }

    public static String hand(int[] cards) {
        if (cards.length > 2) return CATEGORY[score(cards, cards.length) >>> 20];
        int a = Math.max(cards[0],cards[1])/4, b = Math.min(cards[0],cards[1])/4;
        return ""+RANK.charAt(a)+RANK.charAt(b)+(a==b?"":(cards[0]%4==cards[1]%4?"s":"o"));
    }

    public static String display(int c) {
        return "" + RANK.charAt(c/4) + SYMBOL.charAt(c%4);
    }

    private static int high(int mask) { return 31 - Integer.numberOfLeadingZeros(mask); }
    private static int straight(int mask) {
        int x = (mask << 1) | (mask >>> 12);
        int runs = x & (x << 1) & (x << 2) & (x << 3) & (x << 4);
        return high(runs)-1;
    }

    private static int kickers(int mask, int count) {
        int v = 0;
        for (int i=0; i<count; ++i) {
            int r = high(mask);
            v |= r << (4*(count-1-i));
            mask ^= 1<<r;
        }
        return v;
    }

    /** Best five of the first n cards. Rank masks avoid allocating in the sampling loop. */
    public static int score(int[] c, int n) {
        int all=0, pairs=0, trips=0, quads=0, flush=0;
        long suits=0;
        for (int i=0; i<n; ++i) {
            int r = c[i] >> 2, bit=1<<r;
            quads |= trips & bit;
            trips |= pairs & bit;
            pairs |= all & bit;
            all |= bit;
            suits |= 1L << (r + (c[i]&3)*13);
        }
        for (int i=0; i<4; ++i, suits >>>= 13) {
            int mask=(int)suits & 8191;
            if (Integer.bitCount(mask)>=5) flush=mask;
        }
        if (flush!=0 && straight(flush)>=0) return (8<<20) | (straight(flush)<<16);
        if (quads!=0) return (7<<20) | (high(quads)<<16) | (high(all^quads)<<12);
        int t=high(trips), p=high(pairs);
        if (t>=0 && (pairs ^ (1<<t))!=0) return (6<<20) | (t<<16) | (high(pairs^(1<<t))<<12);
        if (flush!=0) return (5<<20) | kickers(flush,5);
        if (straight(all)>=0) return (4<<20) | (straight(all)<<16);
        if (t>=0) return (3<<20) | (t<<16) | (kickers(all^trips,2)<<8);
        if (Integer.bitCount(pairs)>=2) {
            int q=high(pairs^(1<<p));
            return (2<<20) | (p<<16) | (q<<12) | (high(all^(1<<p)^(1<<q))<<8);
        }
        if (p>=0) return (1<<20) | (p<<16) | (kickers(all^pairs,3)<<4);
        return kickers(all,5);
    }
}
