package org.gtopen.coach.core;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class BookChecks {
    private static void require(boolean value,String reason) {
        if (!value) throw new AssertionError(reason);
    }
    private static int[] deal(String cards) {
        int[] c=new int[cards.length()/2];
        for(int i=0;i<c.length;i++) c[i]=Cards.parse(cards.substring(2*i,2*i+2));
        return c;
    }
    private static TextureBook read(Path dir,int depth,int n,int line,int decision) throws IOException {
        return new TextureBook(Files.newInputStream(dir.resolve(TextureBook.page(depth,n,line,decision))));
    }

    // Reproducible practice distribution. This is lookup coverage, not strategy accuracy.
    private static void coverage(Path dir,int depth) throws IOException {
        Map<String,TextureBook> pages=new HashMap<>();
        Random random=new Random(8432);
        int[] hits=new int[3];
        for(int i=0;i<10000;i++) {
            Drill drill=new Drill(random,depth);
            drill.choose(Drill.Choice.AGGRESSIVE);
            for(int street=0;street<3;street++) {
                int decision=drill.spot.call>0 ? TextureBook.BTN_FACING : TextureBook.BTN_CHECKED;
                int path=drill.bookLine();
                require(path>=0,"unexpected line");
                String key=TextureBook.page(depth,3+street,path,decision);
                if (!pages.containsKey(key)) pages.put(key,read(dir,depth,3+street,path,decision));
                int[] cards=drill.spot.cards;
                TextureBook.Group g=pages.get(key).find(cards);
                if (g!=null && g.mixes.containsKey(Texture.holding(cards))) hits[street]++;
                if (street<2) drill.choose(drill.spot.call>0 || random.nextBoolean()
                        ? Drill.Choice.PASSIVE : Drill.Choice.AGGRESSIVE);
            }
        }
        System.out.println(depth+" BB matches per 10,000 random raised drills (flop, turn, river) "+Arrays.toString(hits));
    }

    public static void main(String[] args) throws Exception {
        Path dir=Path.of(args.length==0?"src/main/assets/textures":args[0]);
        Set<String> roots=new HashSet<>();
        for(String row:Files.readAllLines(dir.resolve("roots.tsv"))) {
            String[] fields=row.split("\t");
            require(roots.add(fields[0]+fields[1]),"duplicate flop");
            require(Integer.parseInt(fields[2])>0 && Integer.parseInt(fields[3])<=1000,"root convergence");
        }
        int pages=0, groups=0, mixes=0;
        for(int depth:new int[]{12,20,30}) for(int n=3;n<=5;n++)
            for(int line:TextureBook.lines(n)) for(int role:TextureBook.decisions(n,line)) {
                TextureBook book=read(dir,depth,n,line,role);
                pages++;
                require(TextureBook.bet(depth,n,line)>0,"bet is positive");
                for(TextureBook.Group g:book.groups()) {
                    groups++;
                    for(TextureBook.Mix mix:g.mixes.values()) {
                        mixes++;
                        require(mix.boards<=g.range().boards,"group sample");
                        require(roots.contains(depth+mix.example.substring(0,6)),"source flop");
                        int[] hand=deal("2c2d"+mix.example);
                        require(hand.length==n+2,"street");
                        long mask=0;
                        for(int i=2;i<hand.length;i++) mask|=1L<<hand[i];
                        require(Long.bitCount(mask)==n,"unique board");
                        hand[0]=Long.numberOfTrailingZeros(~mask);
                        hand[1]=Long.numberOfTrailingZeros(~(mask|(1L<<hand[0])));
                        require(book.find(hand)==g,"wrong texture or runout change");
                    }
                }
            }
        System.out.printf("%d root solves, %d decision tables, %d texture groups, %d mixes checked%n",
                roots.size(),pages,groups,mixes);

        TextureBook flop=read(dir,20,3,0,TextureBook.BTN_CHECKED);
        TextureBook lead=read(dir,20,3,0,TextureBook.BTN_FACING);
        int[] a=deal("AdQhAs7h2d"), b=deal("AsTcAc9h3d");
        TextureBook.Group dry=flop.find(a);
        require(dry!=null && dry==flop.find(b) && dry.range().boards>=2,"different boards share a texture");
        require(dry.mixes.get(Texture.holding(a))==dry.mixes.get(Texture.holding(b)),"different top pairs");
        require(dry!=flop.find(deal("AdQhAs7s2d")),"suit texture");
        require(flop.find(deal("AsQd"))==null && flop.find(deal("AsQdAs7d2c"))==null,"invalid lookup");
        require(lead.find(a).range().permille!=dry.range().permille,"different decision");
        require(TextureBook.first(1).equals("Fold") && TextureBook.second(20,3,0,1).equals("Call"),"facing labels");
        require(TextureBook.second(12,5,5,2).equals("All-in"),"capped bet");
        try {
            new TextureBook(new ByteArrayInputStream("bad\t\t0\t*\t1001\t1\tAs7h2d".getBytes()));
            throw new AssertionError("accepted invalid probability");
        } catch(IOException expected) { /* expected */ }

        Random rng=new Random(872);
        int hit=0;
        List<int[]> hands=new ArrayList<>();
        for(int i=0;i<4000;i++) {
            Drill drill=new Drill(rng,20);
            drill.choose(Drill.Choice.AGGRESSIVE);
            require(drill.bookLine()==0,"BTN open");
            int[] c=drill.spot.cards;
            hands.add(c);
            TextureBook.Group group=(drill.spot.call>0?lead:flop).find(c);
            if (group!=null && group.mixes.containsKey(Texture.holding(c))) hit++;
            boolean facing=drill.spot.call>0;
            boolean raise=(i&1)!=0;
            drill.choose(raise?Drill.Choice.AGGRESSIVE:Drill.Choice.PASSIVE);
            require(drill.bookLine()==(facing?(raise?-1:2):(raise?1:0)),"preserve flop actions");
            if (!facing && raise) require(drill.spot.call==0,"check after calling BTN bet");
        }
        Drill limp=new Drill(rng,20);
        limp.choose(Drill.Choice.PASSIVE);
        require(limp.bookLine()==-1,"limped pot");
        long[] ns=new long[20000];
        int sum=0;
        for(int i=0;i<ns.length;i++) {
            int[] c=hands.get(i%hands.size());
            long start=System.nanoTime();
            TextureBook.Group g=flop.find(c);
            TextureBook.Mix mix=g==null?null:g.mixes.get(Texture.holding(c));
            ns[i]=System.nanoTime()-start;
            if (mix!=null) sum+=mix.permille;
        }
        require(sum>0,"lookup");
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT,"20 BB random raised practice flops %d/%d matched. Warm desktop JVM median %.2f us, p95 %.2f us%n",
                hit,hands.size(),ns[10000]/1000.0,ns[19000]/1000.0);
        for(int depth:new int[]{12,20,30}) coverage(dir,depth);
    }
}
