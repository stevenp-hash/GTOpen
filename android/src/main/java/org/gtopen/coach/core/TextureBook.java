package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** One compact lookup table per depth, street, betting line and decision. */
public final class TextureBook {
    public static final int BB_FIRST=0, BB_FACING=1, BTN_CHECKED=2, BTN_FACING=3;
    public static final String[] DECISIONS={"BB first to act","BB facing BTN bet","BTN after BB checks","BTN facing BB bet"};
    public static final String[] LINES={"Both checked","BTN bet, BB called","BB bet, BTN called"};
    private static final String RANGE="*";

    public static String page(int depth,int n,int line,int decision) {
        return depth+"-"+n+"-"+line+"-"+decision+".tsv";
    }
    public static int previous(int n,int line) {
        return n==3 ? 0 : (line>>(2*(n-4)))&3;
    }
    public static int[] decisions(int n,int line) {
        return previous(n,line)==1 ? new int[]{BTN_CHECKED,BB_FACING} :
                new int[]{BTN_CHECKED,BB_FACING,BB_FIRST,BTN_FACING};
    }
    public static int[] lines(int n) {
        return n==3 ? new int[]{0} : n==4 ? new int[]{0,1,2} : new int[]{0,1,2,4,5,6,8,10};
    }
    public static String history(int n,int line) {
        if (n==3) return "BTN opens 2.2 BB, BB calls";
        return "Flop · "+LINES[line&3]+(n==5 ? "\nTurn · "+LINES[line>>2] : "");
    }
    public static double pot(int n,int line) {
        double pot=5.9;
        for(int i=0;i<n-3;i++) if (((line>>(i*2))&3)!=0) pot*=2;
        return pot;
    }
    public static double left(int depth,int n,int line) {
        return depth-2.2-(pot(n,line)-5.9)/2;
    }
    public static double bet(int depth,int n,int line) {
        return Math.min(pot(n,line)/2,left(depth,n,line));
    }
    public static String second(int depth,int n,int line,int decision) {
        if ((decision&1)!=0) return "Call";
        return bet(depth,n,line)==left(depth,n,line) ? "All-in" : "Bet ½ pot";
    }
    public static String first(int decision) { return (decision&1)==0 ? "Check" : "Fold"; }

    public static final class Mix {
        public final String holding, example;
        public final int permille, boards;
        private Mix(String[] fields,int offset) throws IOException {
            holding=fields[offset];
            permille=Integer.parseInt(fields[offset+1]);
            boards=Integer.parseInt(fields[offset+2]);
            example=fields[offset+3];
            if (permille<0 || permille>1000 || boards<1) throw new IOException("Invalid frequency");
        }
        public int percent() { return (permille+5)/10; }
        public String sample() {
            StringBuilder row=new StringBuilder();
            for(int i=0;i<example.length();i+=2)
                row.append(Cards.display(Cards.parse(example.substring(i,i+2)))).append(' ');
            return row.toString().trim();
        }
    }
    public static final class Group {
        public final String texture, change;
        public final int gap;
        public final Map<String,Mix> mixes;
        public Mix range() { return mixes.get(RANGE); }
        public String label() { return texture+(change.isEmpty()?"":"\n"+change); }
        private Group(String[] fields) throws IOException {
            if (fields.length<7 || (fields.length-3)%4!=0) throw new IOException("Missing strategy");
            texture=fields[0];
            change=fields[1];
            gap=Integer.parseInt(fields[2]);
            Map<String,Mix> data=new LinkedHashMap<>();
            for(int i=3;i<fields.length;i+=4) {
                Mix mix=new Mix(fields,i);
                if (data.put(mix.holding,mix)!=null) throw new IOException("Duplicate hand group");
            }
            mixes=Collections.unmodifiableMap(data);
            if (range()==null || gap<0 || gap>1000) throw new IOException("Missing range or invalid gap");
        }
    }
    private final Map<String,Group> index=new LinkedHashMap<>();
    public TextureBook(InputStream stream) throws IOException {
        try(BufferedReader in=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
            for(String row;(row=in.readLine())!=null;) {
                Group g=new Group(row.split("\t"));
                if (index.put(g.texture+"\t"+g.change,g)!=null) throw new IOException("Duplicate board group");
            }
            if (index.isEmpty()) throw new IOException("Empty texture table");
        } catch (NumberFormatException e) { throw new IOException("Bad texture table",e); }
    }
    public List<Group> groups() {
        List<Group> list=new ArrayList<>(index.values());
        list.sort(Comparator.comparingInt((Group g)->g.range().boards).reversed());
        return list;
    }
    public Group find(int[] cards) {
        if (!Cards.valid(cards) || cards.length<5) return null;
        return index.get(Texture.key(cards)+"\t"+Texture.change(cards));
    }
}
