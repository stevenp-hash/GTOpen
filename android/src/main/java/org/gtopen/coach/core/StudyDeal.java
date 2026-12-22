package org.gtopen.coach.core;

import java.util.*;

/** A legal illustration of a saved hand group. Frequencies belong to the group. */
public final class StudyDeal {
    public final int[] cards;
    public final TextureBook.Mix mix;

    private StudyDeal(int[] cards,TextureBook.Mix mix) {
        this.cards=cards;
        this.mix=mix;
    }

    public static StudyDeal draw(TextureBook.Group group,Random rng) {
        if (group==null) return null;
        List<TextureBook.Mix> choices=new ArrayList<>(group.mixes.values());
        choices.remove(group.range());
        Collections.shuffle(choices,rng);
        for (TextureBook.Mix mix:choices) {
            String board=mix.example;
            if (board.length()<6 || board.length()>10 || board.length()%2!=0) continue;
            int[] cards=new int[board.length()/2+2];
            long used=0;
            try {
                for (int i=0;i<board.length();i+=2) {
                    int c=Cards.parse(board.substring(i,i+2));
                    cards[i/2+2]=c;
                    used|=1L<<c;
                }
            } catch (IllegalArgumentException invalid) { continue; }
            if (Long.bitCount(used)!=cards.length-2 || !group.texture.equals(Texture.key(cards))
                    || !group.change.equals(Texture.change(cards))) continue;

            // Randomize the remaining cards once. Even a rare bucket takes at most
            // C(49,2) attempts on a flop, with no repeated or blocked pairs.
            int[] deck=new int[52];
            int count=0;
            for (int c=0;c<52;c++) if ((used&(1L<<c))==0) {
                int slot=rng.nextInt(count+1);
                deck[count++]=deck[slot];
                deck[slot]=c;
            }
            for (int i=0;i<count;i++) {
                cards[0]=deck[i];
                for (int j=i+1;j<count;j++) {
                    cards[1]=deck[j];
                    if (mix.holding.equals(Texture.holding(cards))) return new StudyDeal(cards,mix);
                }
            }
        }
        return null;
    }
}
