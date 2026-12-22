package org.gtopen.coach.core;

import java.util.Arrays;

final class TextureChecks {
    private static int[] cards(String deal) {
        return Arrays.stream(deal.split(" ")).mapToInt(Cards::parse).toArray();
    }
    private static void expect(String expected,String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected "+expected+", got "+actual);
    }
    private static void hand(String deal,String expected) {
        int[] c=cards(deal);
        expect(expected,Texture.holding(c));
        int t=c[0]; c[0]=c[1]; c[1]=t;
        expect(expected,Texture.holding(c));
    }

    static void run() {
        String dry=Texture.key(cards("Jh Th As 7d 2c"));
        expect("Ace-high · Rainbow · Dry",dry);
        expect(dry,Texture.key(cards("3h 3d 2h Ad 7s")));
        expect(dry,Texture.key(cards("Kh 9d Ah 8s 3c")));
        expect("Middle · Two-tone · Connected",Texture.key(cards("Ks 2d 9s 8s 7h")));
        expect("Middle · Double-suited · Connected",Texture.key(cards("Ks 2d 9s 8s 7h 2h")));
        expect("Middle · Two suited · Connected",Texture.key(cards("Ks 2d 9s 8s 7h 2c")));
        expect("Low · Monotone · Connected",Texture.key(cards("Ah 2d 6h 4h 3h")));
        expect("High · Paired · Rainbow · Dry",Texture.key(cards("Kh 2d Qh Qc 4s")));
        expect("Ace-high · Rainbow · Connected",Texture.key(cards("Kh 2d Ad 4c 3s")));
        expect("Ace-high · Three-flush · Four-straight",Texture.key(cards("Kh 2d Ad 4d 3s 5d")));
        expect("Ace-high · Four-flush · Straight",Texture.key(cards("Kh 2c Ad 4d 3s 5d 2d")));
        expect("High · Flush · Straight",Texture.key(cards("Ts 2s Kh Qh Jh Th 9h")));

        expect("",Texture.change(cards("Ad 2d 9s 8c 7s")));
        expect("Blank",Texture.change(cards("Ad 2d 9s 8c 7s 2h")));
        expect("Pairs board",Texture.change(cards("Ad 2d 9s 8c 7s 9h")));
        expect("Overcard · Third suited card · Four-straight",Texture.change(cards("Ad 2d 9s 8c 7s Ts")));
        expect("Four-flush",Texture.change(cards("Ad 2d 9s 8c 7s Ts 3s")));
        expect("New flush draw",Texture.change(cards("Ad 2d 9s 8c 7d 3s")));
        expect("Straight on board",Texture.change(cards("Kh Qh As 2h 3c 4d 5s")));

        hand("As Ad Kh 9c 5d","Overpair");
        hand("Kc 2d Kh 9c 5d","Top pair");
        hand("9s Qc Kh 9c 5d","Second pair");
        hand("3s 3c Kh 9c 5d","Low pair");
        hand("Ad 2d Kh Kc 5d","Board pair");
        hand("Ad 2d Kh Kc 5d 5s","Board two pair");
        hand("Kh 9s Kc 9h 2d","Two pair");
        hand("5s 5c Kh 9c 5d","Set");
        hand("5s Qc Kh 5c 5d","Trips");
        hand("Ac 2d 4s 3h Qc","Gutshot");
        hand("8s 7c 9d 6h Qc","Straight draw");
        hand("8h 7h 9h 6h Qc","Flush draw + straight draw");
        hand("As Ks Ac 7s 2s","Top pair + flush draw");
        hand("Kh 9d 2s 4s 7s Js","High card");
        hand("Kh 2d 6s 7c 8s 9d","High card");
        hand("Kh 4d 6s 7c 8s 9d","High card");
        hand("Kh Jd 6s 7c 8s 9d","Gutshot");
        hand("Kh 2d 6s 7c 8s 9d Qs","High card");
        hand("2s 3d Th Jh Qh Kh Ah","Board plays");
        hand("Ts 3d 6s 7c 8s 9d Qs","Straight");
        hand("Ah 3h 6c 7h 8h 9h Qs","Flush");
        hand("Ad As Ah 8d 8s","Full house");
        System.out.println("Board textures, runouts and hand groups passed");
    }

    public static void main(String[] args) { run(); }
}
