package org.gtopen.coach.core;

import java.util.*;
import java.util.concurrent.CancellationException;

final class AdaptiveStudyChecks {
    private static final Scenario GAME=new Scenario(Scenario.BTN,Scenario.BB,20,false);
    private static final Strategy.Range MODEL=Strategy.Range.STANDARD;

    private static void check(boolean pass,String label) {
        if (!pass) throw new AssertionError(label);
    }
    private static void close(double a,double b,String label) {
        check(Math.abs(a-b)<1e-8,label);
    }
    private static int[] cards(String hand) {
        return Arrays.stream(hand.split(" ")).mapToInt(Cards::parse).toArray();
    }
    private static Spot spot(String hand,double bet) {
        return new Spot(cards(hand),6+bet,bet,17.8,1,1,"BTN",null);
    }
    private static AdaptiveStudy.Result study(Spot s,Scenario g,int path,int role,Strategy.Range range) {
        var result=AdaptiveStudy.solve(s,g,path,role,range);
        check(result!=null && result.permille>=0 && result.permille<=1000,"valid mix");
        check(result.equity>=0 && result.equity<=1 && Double.isFinite(result.firstEV+result.secondEV),"finite EV");
        check(result.action.equals(result.permille>=500?result.second:result.first),"recommended action");
        if (s.call>0) {
            check("Fold".equals(result.first) && "Call".equals(result.second),"no raising");
            close(result.firstEV,0,"fold now");
            close(result.secondEV,result.equity*(s.pot+s.call)-s.call,"correct call price");
        } else {
            check("Check".equals(result.first) && (s.wager()==s.behind?"All-in".equals(result.second)
                    :result.second.startsWith("Bet ")),"check or wager");
            if (role==TextureBook.BTN_CHECKED) close(result.firstEV,result.equity*s.pot,"check behind");
        }
        return result;
    }
    static void run() {
        long start=System.nanoTime();
        String nuts="As Ks Qs Js Ts", air="3s 4d Ah Kc 8s 9h 6d", marginal="Qs 7d Ah Kc 8s 9h 6d";
        for (String board:new String[]{nuts,nuts+" 2d",nuts+" 2d 3c"}) {
            var call=study(spot(board,3),GAME,0,3,MODEL);
            close(call.equity,1,"unbeatable blocked royal");
            close(call.secondEV,9,"nut call");
            check(call.permille==1000,"never fold the nuts");
            var bet=study(spot(board,0),GAME,0,2,MODEL);
            check(bet.secondEV>=bet.firstEV && bet.permille>950,"value bet");
        }
        check(study(spot(air,3),GAME,0,3,MODEL).permille<50,"fold the bottom of range");
        var cheap=study(spot(marginal,.2),GAME,0,3,MODEL);
        var dear=study(spot(marginal,12),GAME,0,3,MODEL);
        check(cheap.secondEV>0 && cheap.permille>500 && dear.secondEV<0 && dear.permille<500,"price matters");
        for (int role=0;role<4;role++) {
            var tie=study(spot("2c 3d As Ks Qs Js Ts",(role&1)*3),GAME,0,role,MODEL);
            close(tie.equity,.5,"board plays");
            close(tie.secondEV,3,"split pot");
        }
        Spot test=spot(marginal,0);
        int[] before=test.cards.clone();
        var normal=study(test,GAME,0,2,MODEL);
        var again=study(test,GAME,0,2,MODEL);
        check(Arrays.equals(before,test.cards) && normal.permille==again.permille
                && normal.equity==again.equity,"reproducible, immutable input");
        check(normal.equity!=study(test,GAME,2,2,MODEL).equity,"previous bets condition the ranges");
        check(normal.equity!=study(test,GAME,0,2,Strategy.Range.TIGHT).equity,"opponent range");
        check(study(test,GAME,-1,2,MODEL).explanation.contains("unknown"),"unknown history");
        Scenario shortStack=new Scenario(0,Scenario.BB,8,true);
        for (Scenario game:new Scenario[]{shortStack,GAME}) for (int n=3;n<=5;n++) {
            for (int role=0;role<4;role++) {
                int path=game==GAME && n>3 && (role==1 || role==2)?1<<(2*(n-4)):0;
                Drill drill=new Drill(new Random(1),game,path,role,Arrays.copyOf(test.cards,n+2));
                study(drill.spot,game,drill.bookLine(),drill.decision(),MODEL);
            }
        }
        check(AdaptiveStudy.solve(test,GAME,4,0,MODEL)==null,"unavailable lead");
        check(AdaptiveStudy.solve(test,GAME,0,1,MODEL)==null,"missing bet");
        check(AdaptiveStudy.solve(spot("As Ks",0),GAME,0,2,MODEL)==null,"preflop");
        check(AdaptiveStudy.solve(new Spot(test.cards,6,0,18,1,2,"BTN",null),GAME,0,2,MODEL)==null,"multiway");
        Thread.currentThread().interrupt();
        try {
            AdaptiveStudy.solve(test,GAME,0,2,MODEL);
            throw new AssertionError("ignored interruption");
        } catch (CancellationException expected) {
            check(Thread.currentThread().isInterrupted(),"preserved interruption");
        } finally { Thread.interrupted(); }
        System.out.println("Adaptive practice checks passed in "+(System.nanoTime()-start)/1_000_000+" ms");
    }
    public static void main(String[] args) { run(); }
}
