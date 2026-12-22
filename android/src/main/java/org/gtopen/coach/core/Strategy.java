package org.gtopen.coach.core;

import java.io.*;
import java.nio.*;
import java.util.*;

/**
 * One decision, then a forced showdown. This is a chip-EV practice model.
 * The desktop CFR solver does not run here. A response depends only on cards
 * available to that opponent at this street, never on a simulated runout.
 */
public final class Strategy {
    public enum Range { WIDE, STANDARD, TIGHT }
    public static final class Result {
        public final double equity, threshold, passiveEV, raiseEV, foldChance;
        public final String action;
        public final boolean exactRiver, bubble;

        Result(Spot s, double eq, double aggressive, double fold, double ties, Bubble icm) {
            equity=eq;
            bubble=icm!=null;
            threshold=bubble ? icm.price : s.call/(s.pot+s.call);
            passiveEV=bubble ? icm.value(false,eq,ties) : eq*(s.pot+s.call)-s.call;
            raiseEV=bubble ? icm.value(true,eq,ties) : aggressive;
            foldChance=fold;
            exactRiver=s.cards.length==7 && s.opponents==1;
            action=(s.wager()>s.call && raiseEV>Math.max(0,passiveEV)+0.001)
                    ? s.aggressive() : passiveEV<0 ? "Fold" : s.passive();
        }
    }

    private final float[] matrix = new float[169*169];
    private final double[] strength = new double[169];

    public Strategy(InputStream stream) throws IOException {
        byte[] data=new byte[4+matrix.length*4];
        try (DataInputStream in=new DataInputStream(stream)) {
            in.readFully(data);
            if (in.read()!=-1) throw new IOException("Unexpected equity file length");
        }
        ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt()<=0) throw new IOException("Missing sample count");
        for (int i=0; i<169; ++i) for (int j=0; j<169; ++j) {
            float e=b.getFloat();
            if (!(e>=0 && e<=1)) throw new IOException("Bad preflop equity");
            if (i==j) e=0.5f; // same diagonal correction as EquityTable::from_values
            matrix[i*169+j]=e;
            int combos=j/13==j%13 ? 6 : j/13>j%13 ? 4 : 12;
            strength[i]+=e*combos/1326.0;
        }
    }

    private double weight(int idx, Range range) {
        double x=strength[idx];
        return switch (range) {
            case WIDE -> 1;
            case STANDARD -> x>=0.51 ? 1 : x>=0.45 ? 0.4 : 0.1;
            case TIGHT -> x>=0.59 ? 1 : x>=0.545 ? 0.3 : 0.025;
        };
    }
    private double response(int[] villain, int visible, double price) {
        double power=strength[Cards.index(villain[0],villain[1])];
        if (visible>2) {
            int value=Cards.score(villain,visible);
            power=switch (value>>>20) {
                case 0 -> 0.20 + power*0.3;
                case 1 -> 0.42 + ((value>>>16)&15)*0.018;
                case 2 -> 0.74;
                default -> 0.93;
            };
        }
        return Math.min(0.99,Math.max(0.04,0.50+3.4*(power-0.40-price*0.55)));
    }

    public Result advise(Spot s, Range range) {
        return advise(s,range,false);
    }
    public Result advise(Spot s, Range range, boolean alwaysCalls) {
        return advise(s,range,alwaysCalls,null);
    }
    public Result advise(Spot s, Range range, boolean alwaysCalls, Bubble icm) {
        if (icm!=null && !alwaysCalls) throw new IllegalArgumentException("Bubble needs a calling opponent");
        int[] deck=new int[52];
        int size=0, n=s.cards.length, k=s.opponents;
        long used=0;
        for (int c:s.cards) used |= 1L<<c;
        for (int c=0;c<52;++c) if ((used & (1L<<c))==0) deck[size++]=c;
        int[] hero=Arrays.copyOf(s.cards,7), villain=new int[7];
        int heroClass=Cards.index(hero[0],hero[1]);
        double increment=s.wager()-s.call;
        double price=increment/(s.pot+s.call+2*increment);
        double mass=0, equity=0, raised=0, folds=0, ties=0;
        // Enumerate all legal hole-card combinations preflop and river heads up.
        // The equity matrix includes half a tie. ICM needs separate win and split probabilities.
        boolean enumerate=k==1 && ((n==2 && icm==null) || n==7);
        int trials=enumerate ? size*(size-1)/2 : 16000;
        Random rng=new Random(31L*Arrays.hashCode(s.cards)+k);
        int a=0,b=1;
        for (int sample=0;sample<trials;++sample) {
            if ((sample&255)==0 && Thread.currentThread().isInterrupted())
                throw new java.util.concurrent.CancellationException();
            if (!enumerate) {
                // Draw opponent pairs without replacement. Accept pairs by range weight,
                // then deal the missing board from the same remaining deck.
                for (int j=0;j<k;++j) {
                    int i=2*j;
                    do {
                        draw(deck,size,i,rng);
                        draw(deck,size,i+1,rng);
                    } while (rng.nextDouble()>weight(Cards.index(deck[i],deck[i+1]),range));
                }
                for (int j=n;j<7;++j) {
                    int i=2*k+j-n;
                    draw(deck,size,i,rng);
                    hero[j]=deck[i];
                }
            }
            System.arraycopy(hero,2,villain,2,5);
            int mine=enumerate && n==2 ? 0 : Cards.score(hero,7);
            int tied=1, callers=0, tiedWithCallers=1;
            boolean beaten=false, beatenWhenCalled=false;
            double w=1, share=0, ev=0, fold=0;
            for (int j=0;j<k;++j) {
                villain[0]=deck[enumerate?a:2*j];
                villain[1]=deck[enumerate?b:2*j+1];
                int idx=Cards.index(villain[0],villain[1]);
                double prob=alwaysCalls ? 1 : response(villain,n,price);
                if (enumerate) {
                    w=weight(idx,range);
                    share=n==2 ? matrix[heroClass*169+idx] :
                            (Integer.compare(mine,Cards.score(villain,7))+1)*0.5;
                    fold=1-prob;
                    ev=fold*s.pot+prob*(share*(s.pot+s.wager()+increment)-s.wager());
                    if (++b>=size) b=++a+1;
                } else {
                    int other=Cards.score(villain,7);
                    if (other>mine) beaten=true;
                    if (other==mine) ++tied;
                    if (rng.nextDouble()<prob) {
                        ++callers;
                        if (other>mine) beatenWhenCalled=true;
                        if (other==mine) ++tiedWithCallers;
                    }
                }
            }
            if (!enumerate) {
                share=beaten ? 0 : 1.0/tied;
                fold=callers==0 ? 1 : 0;
                ev=callers==0 ? s.pot : (beatenWhenCalled ? 0 :
                        (s.pot+s.wager()+callers*increment)/tiedWithCallers)-s.wager();
            }
            mass+=w;
            if (k==1 && share==0.5) ties+=w;
            equity+=w*share;
            folds+=w*fold;
            raised+=w*ev;
        }
        return new Result(s,equity/mass,raised/mass,folds/mass,ties/mass,icm);
    }

    private static void draw(int[] deck, int size, int i, Random rng) {
        int j=i+rng.nextInt(size-i), t=deck[i];
        deck[i]=deck[j];
        deck[j]=t;
    }
}
