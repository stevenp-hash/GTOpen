package org.gtopen.coach.core;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Desktop only. Use the Android classifier itself, including for hand groups. */
public final class PackTextures {
    private static final class Mix {
        double total, second, largest;
        int count;
        String example;
        void add(double reach,double weighted,String board) {
            if (reach<1) return; // Less than one weighted pair of private combos.
            total+=reach;
            second+=weighted;
            count++;
            if (reach>largest) { largest=reach; example=board; }
        }
    }
    private static final class Group {
        final Map<String,Mix> rows=new TreeMap<>();
        float maxGap;
    }
    private final Map<String,Map<String,Group>> pages=new TreeMap<>();
    private final Map<String,String> roots=new TreeMap<>();
    private final Map<String,String[]> holdings=new HashMap<>();

    private void parse(Path file) throws IOException {
        ByteBuffer b=ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt()!=0x31585447) throw new IOException("Invalid GTX1 header");
        int depth=b.get(), iterations=b.getInt();
        float gap=b.getFloat();
        if (iterations<=0 || !(gap>=0 && gap<=1)) throw new IOException("Check convergence of "+file+" ("+gap+"%)");
        String root=null;
        holdings.clear();
        for (int n=b.get();n!=0;n=b.get()) {
            if (n<3 || n>5) throw new IOException("Street");
            int line=b.get(), player=b.get(), facing=b.get();
            String page=TextureBook.page(depth,n,line,player*2+facing);
            int[] cards=new int[n+2];
            StringBuilder visible=new StringBuilder();
            for (int i=2;i<cards.length;i++) {
                int c=cards[i]=b.get();
                visible.append(Cards.RANK.charAt(c/4)).append(Cards.SUIT.charAt(c%4));
            }
            String board=visible.toString();
            if (root==null) root=board.substring(0,6);
            if (!board.startsWith(root)) throw new IOException("Mismatched flop");
            String[] labels=holdings.computeIfAbsent(board,x->new String[52*52]);
            String key=Texture.key(cards)+"\t"+Texture.change(cards);
            Map<String,double[]> sums=new HashMap<>();
            for (int first=b.get()&255;first!=255;first=b.get()&255) {
                cards[0]=first;
                cards[1]=b.get();
                int idx=first*52+cards[1];
                if (labels[idx]==null) labels[idx]=Texture.holding(cards);
                float w=b.getFloat(), prob=b.getFloat();
                if (!(w>0 && Float.isFinite(w) && prob>=0 && prob<=1.00001)) throw new IOException("Invalid mix");
                double[] pair=sums.computeIfAbsent(labels[idx],x->new double[2]);
                pair[0]+=w;
                pair[1]+=w*Math.min(1,prob);
            }
            Group group=pages.computeIfAbsent(page,x->new TreeMap<>()).computeIfAbsent(key,x->new Group());
            group.maxGap=Math.max(group.maxGap,gap);
            double total=0, weighted=0;
            for (var row:sums.entrySet()) {
                double[] pair=row.getValue();
                total+=pair[0];
                weighted+=pair[1];
                group.rows.computeIfAbsent(row.getKey(),x->new Mix()).add(pair[0],pair[1],board);
            }
            group.rows.computeIfAbsent("*",x->new Mix()).add(total,weighted,board);
        }
        if (root==null || b.hasRemaining() || roots.put(depth+"\t"+root,iterations+"\t"+Math.round(gap*1000))!=null)
            throw new IOException("Missing, duplicate or corrupt solve "+file);
    }

    private void save(Path dir) throws IOException {
        Files.createDirectories(dir);
        int groups=0, rows=0;
        try (BufferedWriter out=Files.newBufferedWriter(dir.resolve("roots.tsv"))) {
            for (var root:roots.entrySet()) out.write(root.getKey()+"\t"+root.getValue()+"\n");
        }
        for (var page:pages.entrySet()) {
            try (BufferedWriter out=Files.newBufferedWriter(dir.resolve(page.getKey()))) {
                for (var item:page.getValue().entrySet()) {
                    Group g=item.getValue();
                    if (g.rows.get("*").count==0) continue;
                    out.write(item.getKey()+"\t"+Math.round(g.maxGap*1000));
                    groups++;
                    for (var pair:g.rows.entrySet()) {
                        Mix m=pair.getValue();
                        if (m.count==0) continue;
                        out.write("\t"+pair.getKey()+"\t"+Math.round(1000*m.second/m.total)+"\t"+m.count+"\t"+m.example);
                        rows++;
                    }
                    out.write("\n");
                }
            }
        }
        System.out.printf("%d solves, %d pages, %d texture groups, %d mixes%n",roots.size(),pages.size(),groups,rows);
    }

    public static void main(String[] args) throws IOException {
        PackTextures pack=new PackTextures();
        try (var files=Files.list(Path.of(args[0]))) {
            for (Path file:files.filter(p->p.toString().endsWith(".raw")).sorted().toList()) pack.parse(file);
        }
        if (pack.roots.isEmpty()) throw new IOException("No solves found");
        pack.save(Path.of(args[1]));
    }
}
