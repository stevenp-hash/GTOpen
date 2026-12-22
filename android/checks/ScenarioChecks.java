package org.gtopen.coach.core;

import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipFile;

/** Check reachable heads-up decisions independently by playing out legal bet histories. */
final class ScenarioChecks {
    private static final String[] SEATS={"UTG","UTG+1","MP","LJ","HJ","CO","BTN","SB","BB"};
    private static final int[] DEPTHS={8,12,20,30,50,100};
    private static final int[] DEAL={48,45,25,38,14,8,20};
    private static final double EPS=1e-6;

    private static void check(boolean ok,String reason) {
        if (!ok) throw new AssertionError(reason);
    }
    private static void equal(double actual,double expected,String reason) {
        if (!(Math.abs(actual-expected)<EPS))
            throw new AssertionError(reason+" expected "+expected+", got "+actual);
    }
    private static void reject(Runnable call) {
        try { call.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid spot or action accepted");
    }

    private static void play(Scenario s,int n,int line,int role,Random rng,double dead) {
        int[] known=Arrays.copyOf(DEAL,n+2);
        Drill d=new Drill(rng,s,line,role,known);
        check(Arrays.equals(d.spot.cards,known) && d.decision()==role && d.bookLine()==line,"starting decision");
        String seat=role<2?s.oop:s.ip;
        for (int step=0;d.ending==null;step++) {
            check(step<6,"drill did not terminate");
            Spot spot=d.spot;
            int street=spot.cards.length-2, path=d.bookLine(), decision=d.decision();
            check(s.supports(street,path,decision) && spot.seat.equals(seat),"decision changed player or left tree");
            check(Cards.valid(spot.cards) && spot.opponents==1,"invalid deal");
            equal(spot.pot-spot.call+2*spot.behind,2*s.depth+dead,"chips");
            equal(spot.behind,s.behind(street,path),"remaining stack");
            double bet=s.bet(street,path);
            boolean facing=(decision&1)==1;
            equal(spot.call,facing?bet:0,"price");
            equal(spot.wager(),bet,"bet or maximum call");
            equal(spot.readAs(spot.cards).wager(),bet,"OCR keeps the bet limit");
            if (facing) reject(()->d.choose(Drill.Choice.AGGRESSIVE));
            else reject(()->d.choose(Drill.Choice.FOLD));
            check(d.spot==spot && d.ending==null,"rejected action changed the deal");
            boolean fold=facing && rng.nextInt(8)==0;
            boolean betNow=!facing && rng.nextBoolean();
            d.choose(fold?Drill.Choice.FOLD:betNow?Drill.Choice.AGGRESSIVE:Drill.Choice.PASSIVE);
            if (fold) {
                check(d.ending!=null,"fold must end hand");
                break;
            }
            double chips=facing || betNow ? bet : 0;
            double pot=spot.pot-spot.call+2*chips;
            if (d.ending!=null) {
                check(d.ending.contains(Spot.bb(pot)+" BB"),"showdown pot");
            } else {
                check(spot.behind-chips>EPS,"continued after all-in");
                check(Arrays.equals(spot.cards,Arrays.copyOf(d.spot.cards,spot.cards.length)),"exposed cards changed");
                if (d.spot.cards.length==spot.cards.length) {
                    check(decision==0 && !betNow && d.decision()==1,"only a check can face a same-street bet");
                } else {
                    int prior=facing?(decision==1?1:2):betNow?(decision==0?2:1):0;
                    check(d.bookLine()==(path|(prior<<(2*(street-3)))),"incorrect previous action");
                }
                equal(d.spot.pot-d.spot.call,pot,"street transition");
            }
        }
        check(d.bookLine()==-1,"ended drill still matches a saved decision");
    }

    private static void visit(Scenario s,int n,int line,double pot,double stack,boolean forced,
                              double dead,Random rng,Set<String> pages) {
        equal(s.pot(n,line),pot,"street pot");
        equal(s.behind(n,line),stack,"effective stack");
        double bet=Math.min(pot/2,stack);
        equal(s.bet(n,line),bet,"half pot capped at stack");
        for (int role=0;role<4;role++) {
            if (forced && (role==0 || role==3)) continue;
            check(s.supports(n,line,role),"reachable decision unavailable");
            String name=s.solvedDepth+"-"+n+"-"+line+"-"+role+".tsv";
            check(s.page(n,line,role).equals(name) && pages.add(name),"page key");
            check(s.second(n,line,role).equals((role&1)==1?"Call":bet==stack?"All-in":"Bet ½ pot"),"bet label");
            play(s,n,line,role,rng,dead);
        }
        if (n==5) return;
        visit(s,n+1,line,pot,stack,false,dead,rng,pages);
        if (bet>=stack-EPS) return;
        int shift=2*(n-3);
        visit(s,n+1,line|(1<<shift),pot+2*bet,stack-bet,true,dead,rng,pages);
        if (!forced) visit(s,n+1,line|(2<<shift),pot+2*bet,stack-bet,false,dead,rng,pages);
    }

    private static Map<String,Set<String>> inventory() {
        check(Arrays.equals(SEATS,Scenario.SEATS) && Arrays.equals(DEPTHS,Scenario.DEPTHS),"seats and stacks");
        Random rng=new Random(84659);
        Map<String,Set<String>> ids=new TreeMap<>();
        int count=0, decisions=0;
        for(int a=0;a<8;a++) for(int b=a+1;b<9;b++) for(int depth:DEPTHS)
            for(boolean three:new boolean[]{false,true}) {
                Scenario s=new Scenario(a,b,depth,three);
                count++;
                // Postflop order starts with SB, then BB, then UTG through BTN.
                boolean openFirst=(a+2)%9<(b+2)%9;
                check(s.oop.equals(SEATS[openFirst?a:b]) && s.ip.equals(SEATS[openFirst?b:a]),"position order");
                double dead=a==7?1:b==8?1.5:b==7?2:2.5;
                double paid=three?(depth==8?4.4:openFirst?6.6:7.5):2.2;
                equal(s.paid,paid,"preflop payment");
                equal(s.initialPot,dead+2*paid,"ante and dead blinds");
                int solved=three?depth:Math.min(30,depth);
                String profile=a==7?"blinds":(a<=3?"early-":"late-")+(b==8?"bb":b==7?"sb":"field");
                String id=(three?"three-":"single-")+profile+"-"+solved;
                check(s.id.equals(id) && s.solvedDepth==solved,"pack mapping");
                check(s.bundled==(a==6 && b==8 && !three && depth>=12 && depth<=30),"bundled coverage");
                if (solved<depth) check(solved-paid>=3.5*s.initialPot,"shared stack can be all-in");
                Set<String> pages=new TreeSet<>();
                visit(s,3,0,s.initialPot,depth-paid,false,dead,rng,pages);
                decisions+=pages.size();
                Set<String> old=ids.putIfAbsent(id,pages);
                check(old==null || old.equals(pages),"shared packs disagree on reachable pages");
                for(int n=3;n<=5;n++) for(int line=0;line<16;line++) for(int role=0;role<4;role++)
                    check(s.supports(n,line,role)==pages.contains(s.page(n,line,role)),"unreachable line accepted");
            }
        check(count==432 && ids.size()==70,"unexpected scenario or pack count");
        reject(()->new Scenario(0,0,20,false));
        reject(()->new Scenario(8,7,20,true));
        reject(()->new Scenario(1,9,20,false));
        reject(()->new Scenario(1,2,0,true));
        Scenario shortStack=new Scenario(6,8,8,true);
        reject(()->new Drill(rng,shortStack,1,2,Arrays.copyOf(DEAL,6)));
        reject(()->new Drill(rng,shortStack,0,2,new int[]{4,4,5,6,7}));
        System.out.printf("%d scenarios, %d packs, %d reachable practice decisions passed%n",count,ids.size(),decisions);
        return ids;
    }

    static void run() { inventory(); }

    /** Pass the published pack directory as the sole argument for an additional offline audit. */
    public static void main(String[] args) throws Exception {
        Map<String,Set<String>> expected=inventory();
        if (args.length==0) return;
        Path dir=Path.of(args[0]);
        for (String row:Files.readAllLines(dir.resolve("index.tsv"))) {
            String[] f=row.split("\t",-1);
            check(f.length==3 && f[2].matches("[a-f0-9]{64}"),"invalid index row");
            Set<String> pages=expected.remove(f[0]);
            check(pages!=null,"duplicate or unknown pack "+f[0]);
            Path file=dir.resolve(f[2]+".zip");
            check(Files.size(file)==Long.parseLong(f[1]),"pack size");
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
            check(HexFormat.of().formatHex(digest).equals(f[2]),"pack checksum");
            pages.add("roots.tsv");
            try (ZipFile zip=new ZipFile(file.toFile())) {
                var entries=zip.entries();
                while (entries.hasMoreElements()) {
                    var entry=entries.nextElement();
                    if (!pages.remove(entry.getName()) || entry.getSize()<=0)
                        throw new IOException(f[0]+" unexpected or empty table "+entry.getName());
                }
            }
            check(pages.isEmpty(),f[0]+" missing tables "+pages);
        }
        check(expected.isEmpty(),"missing packs "+expected.keySet());
        System.out.println("All scenario IDs, pack checksums and reachable pages matched");
    }
}
