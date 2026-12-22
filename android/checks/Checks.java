package org.gtopen.coach.core;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class Checks {
    private static void require(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static int[] cards(String s) {
        return Arrays.stream(s.split(" ")).mapToInt(Cards::parse).toArray();
    }
    private static Spot spot(String hand,double pot,double call,int count) {
        return new Spot(cards(hand),pot,call,20,1,count,"BTN",null);
    }
    private static void ranks() {
        require(Cards.index(Cards.parse("As"),Cards.parse("Ks"))==167,"AKs index");
        require(Cards.index(Cards.parse("As"),Cards.parse("Kc"))==155,"AKo index");
        require(!Cards.valid(cards("As As")) && !Cards.valid(cards("Ac Kc Qc")),"bad OCR");
        require(Cards.parse("10s")==Cards.parse("Ts"),"ten");
        int[] hist=new int[9], c=new int[7];
        for(c[0]=0;c[0]<48;c[0]++) for(c[1]=c[0]+1;c[1]<49;c[1]++)
            for(c[2]=c[1]+1;c[2]<50;c[2]++) for(c[3]=c[2]+1;c[3]<51;c[3]++)
                for(c[4]=c[3]+1;c[4]<52;c[4]++) ++hist[Cards.score(c,5)>>>20];
        require(Arrays.equals(hist,new int[]{1302540,1098240,123552,54912,10200,5108,3744,624,40}),"all five-card frequencies");
        Random rng=new Random(817);
        for(int trial=0;trial<10000;trial++) {
            do { for(int i=0;i<7;i++) c[i]=rng.nextInt(52); } while(!Cards.valid(c));
            int best=0;
            int[] subset=new int[5];
            for(int a=0;a<7;a++) for(int b=a+1;b<7;b++) {
                int p=0;
                for(int j=0;j<7;j++) if(j!=a && j!=b) subset[p++]=c[j];
                best=Math.max(best,Cards.score(subset,5));
            }
            require(best==Cards.score(c,7),"best five "+Arrays.toString(c));
        }
        require(Cards.score(cards("Ah 2s 3d 4d 5h"),5)<Cards.score(cards("6h 2s 3d 4d 5h"),5),"wheel");
        System.out.println("Hand evaluator: all five-card deals and 10,000 seven-card deals passed");
    }
    private static void equity() throws Exception {
        Strategy engine=new Strategy(Files.newInputStream(Path.of("../cache/preflop_eq169.bin")));
        Strategy.Range wide=Strategy.Range.WIDE;
        Strategy.Result aa=engine.advise(spot("As Ah",2.5,1,1),wide,true);
        require(aa.equity>0.84 && aa.equity<0.86 && aa.action.equals("Raise"),"AA "+aa.equity);
        Strategy.Result split=engine.advise(spot("2c 3d Ts Js Qs Ks As",12,4,1),wide);
        require(split.exactRiver && split.equity==0.5 && split.threshold==0.25 && split.passiveEV==4,"tie");
        Strategy.Result nuts=engine.advise(spot("As Ks Qs Js Ts 8d 7h",8,0,1),wide);
        require(nuts.equity==1 && nuts.action.equals("Bet"),"royal flush value bet");
        Strategy.Result air=engine.advise(spot("2c 3d Ah Kd Qc Js 9h",22,20,1),wide);
        require(air.action.equals("Fold"),"thin air all-in");
        for(String hand:new String[]{"As Qd","As Qd 9d Tc 4s","As Qd 9d Tc 4s 7c","As Qd 9d Tc 4s 7c Jh"}) {
            for(int opp:new int[]{1,3,8}) {
                Spot s=spot(hand,4,0,opp);
                Strategy.Result x=engine.advise(s,Strategy.Range.STANDARD);
                require(x.equity>=0 && x.equity<=1 && x.passiveEV>=0,"equity bounds");
                require(!x.action.equals("Fold") && x.equity==engine.advise(s,Strategy.Range.STANDARD).equity,"repeatability");
            }
        }
        Spot aq=spot("Ac Qs",3,2,1);
        require(engine.advise(aq,wide).equity>engine.advise(aq,Strategy.Range.TIGHT).equity,"range strength");
        Spot bubbleCall=spot("Ac Qs",21.5,20,1);
        Bubble bubble=new Bubble(bubbleCall,20);
        require(bubble.price>20.0/41.5 && bubble.price<1,"bubble risk premium");
        require(Math.abs(bubble.value(false,bubble.price,0))<1e-8,"ICM break even");
        require(bubble.value(false,0.5,1)>bubble.value(false,0.5,0),"ties counted separately");
        Spot shared=spot("2c 3d Ts Js Qs Ks As",21.5,20,1);
        Strategy.Result chop=engine.advise(shared,wide,true,new Bubble(shared,20));
        require(chop.bubble && chop.action.equals("Call") && chop.passiveEV>0,"ICM split pot");
        Spot btn=spot("Ac Ad",2.5,1,1);
        require(engine.advise(btn,wide,true,new Bubble(btn,20)).action.equals("Raise"),"preflop ICM");
        System.out.println("Bubble risk premium, split-pot payout and preflop ICM passed");
        System.out.println("Equity: AA "+aa.equity+", call price, all-in, ranges, multiway and four streets passed");
    }
    private static void drills() {
        Random random=new Random(36);
        for(int j=0;j<500;j++) {
            Drill table=new Drill(random,20);
            int rounds=0;
            while(table.ending==null) {
                Spot s=table.spot;
                require(++rounds<=4 && Cards.valid(s.cards),"drill progress");
                require(s.call<=s.behind && s.wager()<=s.behind && s.wager()>=s.call,"wager bounds");
                double before=s.pot+2*s.behind-s.call;
                require(Math.abs(before-41.5)<1e-6,"chip conservation");
                table.choose(j%2==0?Drill.Choice.PASSIVE:Drill.Choice.AGGRESSIVE);
            }
        }
        System.out.println("500 practice runouts passed");
    }
    private static void replay() throws Exception {
        byte[] fixture=Files.readAllBytes(Path.of("checks/tournament.txt"));
        History plain=new History(new ByteArrayInputStream(fixture));
        require(plain.hands.size()==1 && plain.skipped==0,"plain text");
        ByteArrayOutputStream raw=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(raw)) {
            zip.putNextEntry(new ZipEntry("example.txt"));
            zip.write(fixture);
            zip.write('\n');
            zip.write(new String(fixture,StandardCharsets.UTF_8).replace("*** SUMMARY ***","").getBytes(StandardCharsets.UTF_8));
            zip.write('\n');
            zip.write(new String(fixture,StandardCharsets.UTF_8).replace("4c","As").getBytes(StandardCharsets.UTF_8));
        }
        History zip=new History(new ByteArrayInputStream(raw.toByteArray()));
        require(zip.hands.size()==1 && zip.skipped==2,"skip incomplete and duplicate card");
        var spots=zip.hands.get(0).decisions;
        require(spots.size()==4,"four decisions");
        require(Arrays.equals(spots.get(0).cards,cards("As Qh")) && spots.get(0).pot==1.8 && spots.get(0).call==1,"ante");
        require(spots.get(1).pot==5.8 && spots.get(1).call==1 && spots.get(1).opponents==1,"flop chips");
        require(spots.get(2).pot==6.8 && spots.get(2).call==0 && spots.get(2).cards.length==6,"turn");
        require(spots.get(3).pot==10.8 && spots.get(3).call==4 && spots.get(3).cards.length==7,"river");
        System.out.println("PokerCraft-style text and ZIP: prices, partial hands and unseen cards passed");
    }
    private static int[] glyph(char ch,int width,Color color) {
        BufferedImage b=new BufferedImage(width,width,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=b.createGraphics();
        g.setColor(Color.WHITE); g.fillRect(0,0,width,width);
        g.setColor(color);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("SansSerif",Font.BOLD,width*4/5));
        g.drawString(""+ch,(width-g.getFontMetrics().charWidth(ch))/2,width*4/5);
        g.dispose();
        return b.getRGB(0,0,width,width,null,0,width);
    }
    private static void ocr() {
        for(int size:new int[]{32,48,64,96}) {
            Glyphs ranks=new Glyphs(),suits=new Glyphs();
            for(char ch:Cards.RANK.toCharArray()) ranks.learn(ch,glyph(ch,size,Color.BLACK),size);
            for(char ch:Cards.SYMBOL.toCharArray()) suits.learn(ch,glyph(ch,size,Color.BLACK),size);
            for(int i=0;i<52;i++) {
                Color ink=new Color[]{new Color(0x116548),new Color(0x1959bc),new Color(0xc12b48),new Color(0x102132)}[i%4];
                char r=Cards.RANK.charAt(i/4),s=Cards.SYMBOL.charAt(i%4);
                require(ranks.read(glyph(r,size,ink),size)==r,"rank "+r+" "+size);
                require(suits.read(glyph(s,size,ink),size)==s,"suit "+s+" "+size);
            }
            require(suits.read(new int[size*size],size)=='?',"blank");
        }
        System.out.println("OCR: 52 synthetic card faces at each of four sizes and blank rejection passed");
    }
    public static void main(String[] args) throws Exception {
        ranks(); equity(); drills(); replay(); ocr();
        TextureChecks.run();
        BookChecks.main(new String[0]);
        StudyDealChecks.run();
        ScenarioChecks.run();
        PackStoreChecks.run();
        TextureCodecChecks.run();
        ThreeChecks.run();
        RemoteThreeChecks.run();
        AdaptiveStudyChecks.run();
        ExpandedBookChecks.run();
        OnlineExpandedChecks.run();
        StudyEndpointChecks.run();
        RemoteStudiesChecks.run();
    }
}
