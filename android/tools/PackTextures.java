package org.gtopen.coach.core;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Desktop only. Use the Android classifier itself, including for hand groups. */
public final class PackTextures {
    private static final int CHECKPOINT_MAGIC=0x47544331; // GTC1, distinct from raw GTX1 files.
    private record Root(int iterations,float gap) {}
    private static final class Mix {
        double total, second, largest;
        int count;
        String example;
        void add(double reach,double weighted,String board) {
            if (reach<1) return; // Less than one weighted pair of private combos.
            total+=reach;
            second+=weighted;
            count++;
            // Preserve the first flop in sorted order even when batches arrive out of order.
            if (reach>largest || (reach==largest && board.substring(0,6).compareTo(example.substring(0,6))<0)) {
                largest=reach;
                example=board;
            }
        }
    }
    private static final class Group {
        final Map<String,Mix> rows=new TreeMap<>();
        float maxGap;
    }
    private final Map<String,Map<String,Group>> pages=new TreeMap<>();
    private final Map<String,Root> roots=new TreeMap<>();
    private int checkpointDepth;

    private static float rawFloat(DataInputStream in) throws IOException {
        return Float.intBitsToFloat(Integer.reverseBytes(in.readInt()));
    }

    private void parse(DataInputStream in,Path file,boolean merging) throws IOException {
        if (in.readInt()!=0x47545831) throw new IOException("Invalid GTX1 header");
        int depth=in.readUnsignedByte(), iterations=Integer.reverseBytes(in.readInt());
        float gap=rawFloat(in);
        if (depth==0 || (merging && checkpointDepth!=0 && checkpointDepth!=depth))
            throw new IOException("Wrong depth for checkpoint: "+file);
        if (merging) checkpointDepth=depth;
        if (iterations<=0 || !(gap>=0 && gap<=1)) throw new IOException("Check convergence of "+file+" ("+gap+"%)");
        String root=null;
        // Keep only this flop's temporary card classifications, never previous flops or combo weights.
        Map<String,String[]> holdings=new HashMap<>();
        Map<String,String> names=new HashMap<>();
        for (int n=in.readUnsignedByte();n!=0;n=in.readUnsignedByte()) {
            if (n<3 || n>5) throw new IOException("Street");
            int line=in.readUnsignedByte(), player=in.readUnsignedByte(), facing=in.readUnsignedByte();
            if (player>1 || facing>1 || line>10) throw new IOException("Invalid decision in "+file);
            String page=TextureBook.page(depth,n,line,player*2+facing);
            int[] cards=new int[n+2];
            StringBuilder visible=new StringBuilder();
            long blocked=0;
            for (int i=2;i<cards.length;i++) {
                int c=cards[i]=in.readUnsignedByte();
                if (c>=52 || (blocked&(1L<<c))!=0) throw new IOException("Invalid board in "+file);
                blocked|=1L<<c;
                visible.append(Cards.RANK.charAt(c/4)).append(Cards.SUIT.charAt(c%4));
            }
            String board=visible.toString();
            if (root==null) {
                root=board.substring(0,6);
                if (merging && roots.containsKey(depth+"\t"+root)) return;
            }
            if (!board.startsWith(root)) throw new IOException("Mismatched flop");
            String[] labels=holdings.computeIfAbsent(board,x->new String[52*52]);
            String key=Texture.key(cards)+"\t"+Texture.change(cards);
            Map<String,double[]> sums=new HashMap<>();
            for (int first=in.readUnsignedByte();first!=255;first=in.readUnsignedByte()) {
                cards[0]=first;
                cards[1]=in.readUnsignedByte();
                if (first>=52 || cards[1]>=52 || first==cards[1] ||
                        (blocked&((1L<<first)|(1L<<cards[1])))!=0) throw new IOException("Invalid holding in "+file);
                int idx=first*52+cards[1];
                if (labels[idx]==null) labels[idx]=names.computeIfAbsent(Texture.holding(cards),x->x);
                float w=rawFloat(in), prob=rawFloat(in);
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
        if (root==null || in.read()!=-1 || roots.put(depth+"\t"+root,new Root(iterations,gap))!=null)
            throw new IOException("Missing, duplicate or corrupt solve "+file);
    }

    private void collect(Path dir,boolean merging) throws IOException {
        try (var files=Files.list(dir)) {
            for (Path file:files.filter(p->p.toString().endsWith(".raw")).sorted().toList()) {
                try (var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file),65536))) {
                    parse(in,file,merging);
                } catch (EOFException e) { throw new IOException("Truncated solve "+file,e); }
            }
        }
        if (roots.isEmpty()) throw new IOException("No solves found");
    }

    @FunctionalInterface private interface Tables { void put(String name,byte[] data) throws IOException; }

    private void emit(Tables target,boolean report) throws IOException {
        int groups=0, rows=0;
        StringBuilder out=new StringBuilder();
        for (var entry:roots.entrySet()) {
            Root root=entry.getValue();
            out.append(entry.getKey()).append('\t').append(root.iterations()).append('\t')
                    .append(Math.round(root.gap()*1000)).append('\n');
        }
        target.put("roots.tsv",out.toString().getBytes(StandardCharsets.UTF_8));
        for (var page:pages.entrySet()) {
            out.setLength(0);
            for (var item:page.getValue().entrySet()) {
                Group g=item.getValue();
                if (g.rows.get("*").count==0) continue;
                out.append(item.getKey()).append('\t').append(Math.round(g.maxGap*1000));
                groups++;
                for (var pair:g.rows.entrySet()) {
                    Mix m=pair.getValue();
                    if (m.count==0) continue;
                    out.append('\t').append(pair.getKey()).append('\t').append(Math.round(1000*m.second/m.total))
                            .append('\t').append(m.count).append('\t').append(m.example);
                    rows++;
                }
                out.append('\n');
            }
            target.put(page.getKey(),out.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (report) System.out.printf("%d solves, %d pages, %d texture groups, %d mixes%n",roots.size(),pages.size(),groups,rows);
    }

    private void save(Path dir) throws IOException {
        Files.createDirectories(dir);
        emit((name,data)->Files.write(dir.resolve(name),data),true);
    }

    /** Export one immutable checkpoint copy. The controller supplies its matching sidecar. */
    static Map<String,byte[]> snapshot(Path file,Path sidecar,int depth) throws IOException {
        PackTextures pack=new PackTextures();
        pack.load(file);
        List<String> flops=Files.readAllLines(sidecar);
        Set<String> distinct=new HashSet<>(flops);
        if (pack.checkpointDepth!=depth || flops.isEmpty() || flops.size()!=pack.roots.size()
                || distinct.size()!=flops.size()) throw new IOException("Mismatched roots for "+file);
        for (String board:flops) {
            Root root=pack.roots.get(depth+"\t"+board);
            if (root==null || root.iterations()<=0 || !(root.gap()>=0 && root.gap()<=1))
                throw new IOException("Invalid root "+board+" in "+file);
            long seen=0;
            for (int i=0;i<6;i+=2) seen|=1L<<Cards.parse(board.substring(i,i+2));
            if (Long.bitCount(seen)!=3) throw new IOException("Repeated card in "+board);
        }
        // Check the accumulators before conversion to rounded TSV probabilities.
        for (var page:pack.pages.values()) for (var group:page.values()) {
            if (!(group.maxGap>=0 && group.maxGap<=1)) throw new IOException("Invalid gap in "+file);
            for (Mix m:group.rows.values()) {
                if (m.count==0 && m.total==0 && m.second==0 && m.largest==0 && m.example.isEmpty()) continue;
                if (!(m.count>0 && m.largest>=1 && m.largest<=m.total && Double.isFinite(m.total)
                        && m.second>=0 && m.second<=m.total && m.example.length()>=6
                        && distinct.contains(m.example.substring(0,6))))
                    throw new IOException("Invalid sample in "+file);
            }
        }
        Map<String,byte[]> result=new TreeMap<>();
        pack.emit(result::put,false);
        return result;
    }

    // Unlike the exported TSV, this stores exact floating point sums and the weight
    // responsible for each example. Future batches can therefore change the example.
    private void writeCheckpoint(Path file) throws IOException {
        try (var out=new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(Files.newOutputStream(file),65536),65536))) {
            out.writeInt(CHECKPOINT_MAGIC);
            out.writeInt(checkpointDepth);
            out.writeInt(roots.size());
            for (var entry:roots.entrySet()) {
                out.writeUTF(entry.getKey());
                out.writeInt(entry.getValue().iterations());
                out.writeFloat(entry.getValue().gap());
            }
            out.writeInt(pages.size());
            for (var page:pages.entrySet()) {
                out.writeUTF(page.getKey());
                out.writeInt(page.getValue().size());
                for (var item:page.getValue().entrySet()) {
                    out.writeUTF(item.getKey());
                    Group g=item.getValue();
                    out.writeFloat(g.maxGap);
                    out.writeInt(g.rows.size());
                    for (var row:g.rows.entrySet()) {
                        Mix m=row.getValue();
                        out.writeUTF(row.getKey());
                        out.writeDouble(m.total);
                        out.writeDouble(m.second);
                        out.writeDouble(m.largest);
                        out.writeInt(m.count);
                        out.writeUTF(m.example==null?"":m.example);
                    }
                }
            }
        }
    }

    private static int count(DataInputStream in,int limit) throws IOException {
        int n=in.readInt();
        if (n<1 || n>limit) throw new IOException("Invalid checkpoint count");
        return n;
    }
    private void load(Path file) throws IOException {
        try (var in=new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(file),65536),65536))) {
            if (in.readInt()!=CHECKPOINT_MAGIC) throw new IOException("Unknown checkpoint format");
            checkpointDepth=count(in,255);
            for (int i=count(in,22100);i>0;i--) {
                String key=in.readUTF();
                Root root=new Root(in.readInt(),in.readFloat());
                if (!key.matches(checkpointDepth+"\t([2-9TJQKA][cdhs]){3}") || roots.put(key,root)!=null)
                    throw new IOException("Invalid checkpoint root");
            }
            Map<String,String> labels=new HashMap<>();
            for (int i=count(in,64);i>0;i--) {
                String page=in.readUTF();
                Map<String,Group> groups=new TreeMap<>();
                if (!page.matches(checkpointDepth+"-[345]-([0-9]|10)-[0-3]\\.tsv"))
                    throw new IOException("Invalid checkpoint page");
                if (pages.put(page,groups)!=null) throw new IOException("Duplicate checkpoint page");
                for (int j=count(in,65536);j>0;j--) {
                    String key=in.readUTF();
                    Group g=new Group();
                    if (groups.put(key,g)!=null) throw new IOException("Duplicate checkpoint group");
                    g.maxGap=in.readFloat();
                    for (int k=count(in,512);k>0;k--) {
                        String label=labels.computeIfAbsent(in.readUTF(),x->x);
                        Mix m=new Mix();
                        m.total=in.readDouble();
                        m.second=in.readDouble();
                        m.largest=in.readDouble();
                        m.count=in.readInt();
                        m.example=in.readUTF();
                        if (g.rows.put(label,m)!=null) throw new IOException("Duplicate checkpoint hand group");
                    }
                    if (!g.rows.containsKey("*")) throw new IOException("Missing checkpoint range");
                }
            }
            // Reading through EOF also checks the compressed stream's CRC before we publish anything.
            if (in.read()!=-1) throw new IOException("Trailing checkpoint data");
        }
    }

    @FunctionalInterface private interface Writer { void write(Path file) throws IOException; }
    private static void replace(Path target,Writer writer) throws IOException {
        Path parent=target.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp=Files.createTempFile(parent,".pack-",".part");
        try {
            writer.write(temp);
            try (var channel=FileChannel.open(temp,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }

    private void merge(Path checkpoint,Path dir) throws IOException {
        if (!Files.notExists(checkpoint)) load(checkpoint);
        int before=roots.size();
        collect(dir,true);
        if (roots.size()!=before) replace(checkpoint,this::writeCheckpoint);
        // The checkpoint is authoritative. Repair a missing or stale sidecar on every retry.
        replace(Path.of(checkpoint+".roots"),temp->{
            try (var out=Files.newBufferedWriter(temp)) {
                for (String key:roots.keySet()) out.write(key.substring(key.indexOf('\t')+1)+"\n");
            }
        });
        System.out.printf("%d new solves, %d total in %s%n",roots.size()-before,roots.size(),checkpoint);
    }

    public static void main(String[] args) throws IOException {
        PackTextures pack=new PackTextures();
        if (args.length==3 && args[0].equals("--merge")) {
            pack.merge(Path.of(args[1]),Path.of(args[2]));
        } else if (args.length==3 && args[0].equals("--export")) {
            pack.load(Path.of(args[1]));
            pack.save(Path.of(args[2]));
        } else if (args.length==2) {
            pack.collect(Path.of(args[0]),false);
            pack.save(Path.of(args[1]));
        } else {
            throw new IllegalArgumentException("PackTextures <raw-dir> <tables-dir> | --merge <checkpoint> <raw-dir> | --export <checkpoint> <tables-dir>");
        }
    }
}
