package org.gtopen.coach.core;

import java.util.*;
import java.util.concurrent.CancellationException;

/** A small heads-up practice game. Neither a stored solution nor a full-tree solve. */
public final class AdaptiveStudy {
    private AdaptiveStudy() {}
    private static final int HANDS=96, ROUNDS=96;

    public static final class Result {
        public final String first, second, action, explanation;
        /** Probability of the second action per thousand. EVs are incremental BB at this decision. */
        public final int permille;
        public final double equity, firstEV, secondEV;
        public final long elapsedMs;

        private Result(Spot spot,double mix,double share,double a,double b,int path,long start) {
            first=spot.call>0?"Fold":"Check";
            second=spot.call>0?"Call":spot.wager()==spot.behind?"All-in":"Bet "+Spot.bb(spot.wager())+" BB";
            permille=(int)Math.round(1000*mix);
            action=permille>=500?second:first;
            equity=share;
            firstEV=a;
            secondEV=b;
            explanation="Approximate chip EV · sampled ranges"+(path<0?" · prior line unknown":" · weighted by prior actions")
                    +". One betting round, no raises, then check down. No ICM.";
            elapsedMs=(System.nanoTime()-start)/1_000_000;
        }
    }

    private static void interrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    // Heuristic range priors only. A three-bettor and an early opener start tighter than a BB caller.
    private static double prior(int a,int b,Scenario game,boolean oop,Strategy.Range range) {
        int hi=Math.max(a,b)/4, lo=Math.min(a,b)/4;
        boolean opener=oop==(game.opener==Scenario.SB || game.responder<Scenario.SB);
        double strength=hi+.55*lo+(hi==lo?8:0)+((a&3)==(b&3)?2:0)
                +(hi-lo==1?1.5:hi-lo==2?.7:0)+(hi==12?1:0);
        double cut=game.threeBet?(opener?15:16):opener?(game.opener<4?14:11)
                :game.responder==Scenario.BB?8:12;
        if (range==Strategy.Range.TIGHT) cut+=3;
        if (range==Strategy.Range.WIDE) cut-=3;
        return .015+.985/(1+Math.exp((cut-strength)*.84));
    }

    // Likelihood of past actions from the cards available AT THAT STREET, never later runouts.
    private static double history(int[] hand,int street,int path,boolean oop) {
        if (path<0) return 1;
        double weight=1;
        for (int n=3;n<street;n++) {
            int line=(path>>(2*(n-3)))&3;
            String holding=Texture.holding(Arrays.copyOf(hand,n+2));
            boolean draw=holding.contains("draw") || holding.contains("Gutshot") || holding.contains("gutshot");
            int category=Cards.score(hand,n+2)>>>20;
            boolean weak=holding.startsWith("Board") || category==0;
            boolean value=holding.startsWith("Overpair") || holding.startsWith("Top pair")
                    || (!weak && category>=2);
            double bet=value?.73:draw?.56:weak?.18:.33;
            double call=value?.92:draw?.76:weak?.07:.55;
            boolean forced=oop && TextureBook.previous(n,path)==1;
            if (line==0) weight*=forced?1:1-bet;
            else if ((line==2)==oop) weight*=bet;
            else weight*=call*(oop && !forced?1-bet:1);
        }
        return weight;
    }

    // Stratified selection from every legal holding. Only public cards condition these ranges.
    // The actual hand is evaluated separately with zero weight in its opponent's regret updates.
    private static int[] sample(int[] board,int[] deck,Scenario game,int path,boolean oop,
                                Strategy.Range range,Random rng) {
        int[] hand=board.clone();
        int[] combos=new int[deck.length*(deck.length-1)/2];
        double[] mass=new double[combos.length];
        int count=0;
        double sum=0;
        for (int i=0;i<deck.length;i++) {
            interrupted();
            for (int j=0;j<i;j++) {
                hand[0]=deck[i];
                hand[1]=deck[j];
                sum+=prior(hand[0],hand[1],game,oop,range)*history(hand,board.length-2,path,oop);
                combos[count]=hand[0]*52+hand[1];
                mass[count++]=sum;
            }
        }
        int[] result=new int[HANDS+1];
        int k=0;
        for (int i=0;i<HANDS;i++) {
            double point=sum*(i+rng.nextDouble())/HANDS;
            while (k<count-1 && mass[k]<point) k++;
            result[i]=combos[k];
        }
        result[HANDS]=board[0]*52+board[1];
        return result;
    }

    private static long mask(int pair) { return (1L<<(pair/52))|(1L<<(pair%52)); }

    // Public sampled matchups get a small common budget. Use more flops-to-river samples
    // and enumerate every possible river from the turn for the hand being studied.
    private static double[] showdowns(int[] cards,int[] deck,int[] oop,int[] ip,boolean first,Random rng) {
        int[] left=Arrays.copyOf(cards,7), right=left.clone(), legal=new int[52];
        // Blocked actual matchups must never change the public game's random draws.
        Random actualRng=new Random(rng.nextLong());
        double[] shares=new double[(HANDS+1)*(HANDS+1)];
        for (int i=0;i<(first?HANDS+1:HANDS);i++) {
            interrupted();
            left[0]=oop[i]/52;
            left[1]=oop[i]%52;
            for (int j=0;j<(first?HANDS:HANDS+1);j++) {
                int index=i*(HANDS+1)+j;
                long blocked=mask(oop[i])|mask(ip[j]);
                if (Long.bitCount(blocked)!=4) { shares[index]=-1; continue; }
                right[0]=ip[j]/52;
                right[1]=ip[j]%52;
                int len=0;
                if (cards.length<7) for (int card:deck) if ((blocked&(1L<<card))==0) legal[len++]=card;
                boolean actual=i==HANDS || j==HANDS;
                Random draws=actual?actualRng:rng;
                int runs=cards.length==7?1:actual?(cards.length==6?len:48):8;
                int units=0;
                for (int k=0;k<runs;k++) {
                    if (cards.length==5) {
                        int t=draws.nextInt(len), r=draws.nextInt(len-1);
                        left[5]=right[5]=legal[t];
                        left[6]=right[6]=legal[r<t?r:r+1];
                    } else if (cards.length==6) {
                        left[6]=right[6]=legal[actual?k:draws.nextInt(len)];
                    }
                    units+=1+Integer.compare(Cards.score(left,7),Cards.score(right,7));
                }
                shares[index]=units/(2.0*runs);
            }
        }
        return shares;
    }

    /** Two-action regret matching+ and linear averaging by own reach probability. */
    private static final class Node {
        double first, second, p=.5, gradient, total, mass;
        void update(double weight) {
            total+=p*weight;
            mass+=weight;
            first=Math.max(0,first-p*gradient);
            second=Math.max(0,second+(1-p)*gradient);
            p=first+second==0?.5:second/(first+second);
            gradient=0;
        }
        double avg() { return mass>0?total/mass:p; }
        // Keep the observed branch reachable even if every sampled opponent would avoid it.
        void observed() { p=Math.max(.002,Math.min(.998,p)); }
    }
    private static Node[] nodes() {
        Node[] nodes=new Node[HANDS+1];
        for (int i=0;i<nodes.length;i++) nodes[i]=new Node();
        return nodes;
    }

    public static Result solve(Spot input,Scenario game,int path,int role,Strategy.Range range) {
        interrupted();
        long start=System.nanoTime();
        if (input==null || game==null || range==null || input.opponents!=1 || input.cards.length<5
                || !Cards.valid(input.cards) || input.pot<=input.call || path< -1 || role<0 || role>3
                || ((role&1)==1)!=(input.call>0)) return null;
        int n=input.cards.length-2;
        if (path>=0 && !game.supports(n,path,role)) return null;
        boolean first=role<2, forced=path>=0 && TextureBook.previous(n,path)==1;
        double pot=input.pot-input.call;
        double ratio=(input.call>0?input.call:input.wager())/pot;
        if (!Double.isFinite(pot*(1+2*ratio))) return null;
        long board=0;
        for (int i=2;i<input.cards.length;i++) board|=1L<<input.cards[i];
        int[] deck=new int[52-n];
        for (int i=0,j=0;i<52;i++) if ((board&(1L<<i))==0) deck[j++]=i;
        Random rng=new Random(board^0x47544f50L);
        int[] oop=sample(input.cards,deck,game,path,true,first?Strategy.Range.STANDARD:range,rng);
        int[] ip=sample(input.cards,deck,game,path,false,first?range:Strategy.Range.STANDARD,rng);
        double[] share=showdowns(input.cards,deck,oop,ip,first,rng);
        Node[] lead=nodes(), respond=nodes(), bet=nodes(), defend=nodes();
        if (forced) for (Node node:lead) node.p=0;

        // Normalize the pot to 1. OOP gets 0 after folding, 1 when IP folds, S after checks,
        // and T after a call. IP gets the complement. No opponent sees our actual hand.
        for (int it=1;it<=ROUNDS;it++) {
            interrupted();
            for (int i=0;i<(first?HANDS+1:HANDS);i++) {
                double a=lead[i].p,c=respond[i].p;
                for (int j=0;j<(first?HANDS:HANDS+1);j++) {
                    double s=share[i*(HANDS+1)+j];
                    if (s<0) continue;
                    double t=s*(1+2*ratio)-ratio;
                    double b=bet[j].p,d=defend[j].p;
                    if (j<HANDS) {
                        lead[i].gradient+=(1-d+d*t)-((1-b)*s+b*c*t);
                        respond[i].gradient+=b*t;
                    }
                    if (i<HANDS) {
                        bet[j].gradient+=(1-a)*(s-c*t);
                        defend[j].gradient+=a*(1-t);
                    }
                }
            }
            for (int i=0;i<=HANDS;i++) {
                double weight=Math.max(0,it-12);
                respond[i].update(weight*(1-lead[i].p));
                if (!forced) lead[i].update(weight);
                bet[i].update(weight);
                defend[i].update(weight);
                if (!forced && !first) lead[i].observed();
                if (role==1) bet[i].observed();
            }
        }
        double mix=switch (role) {
            case 0 -> lead[HANDS].avg();
            case 1 -> respond[HANDS].avg();
            case 2 -> bet[HANDS].avg();
            default -> defend[HANDS].avg();
        };
        double mass=0, eq=0, ev1=0, ev2=0;
        for (int k=0;k<HANDS;k++) {
            int i=first?HANDS:k, j=first?k:HANDS;
            double s=share[i*(HANDS+1)+j];
            if (s<0) continue;
            double a=lead[i].avg(),b=bet[j].avg(),c=respond[i].avg(),d=defend[j].avg();
            double reach=switch (role) { case 0 -> 1; case 1 -> b; case 2 -> 1-a; default -> a; };
            double t=s*(1+2*ratio)-ratio;
            mass+=reach;
            eq+=reach*(first?s:1-s);
            if (role==0) { ev1+=(1-b)*s+b*c*t; ev2+=1-d+d*t; }
            if (role==1) ev2+=reach*t;
            if (role==2) { ev1+=reach*(1-s); ev2+=reach*(1-c*t); }
            if (role==3) ev2+=reach*(1-t);
        }
        interrupted();
        return mass<1e-8?null:new Result(input,mix,eq/mass,pot*ev1/mass,pot*ev2/mass,path,start);
    }
}
