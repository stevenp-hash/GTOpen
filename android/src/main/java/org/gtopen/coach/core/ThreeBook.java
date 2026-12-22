package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** One decision per seat and action sequence. Values are averages for the whole range. */
public final class ThreeBook {
    public static final String[] ACTOR={"SB","BB","BTN","SB","BB","BB","BTN","SB","SB","BB","BTN","BTN"};
    public static final String[] HISTORY={"Start","SB checks","SB checks, BB checks",
            "SB checks, BB checks, BTN bets","SB checks, BB checks, BTN bets, SB folds",
            "SB checks, BB checks, BTN bets, SB calls","SB checks, BB bets",
            "SB checks, BB bets, BTN folds","SB checks, BB bets, BTN calls",
            "SB bets","SB bets, BB folds","SB bets, BB calls"};
    public static int[] board(String example) {
        int n=example.length()/2;
        if (example.length()%2!=0 || n<3 || n>5) throw new IllegalArgumentException("Board length");
        int[] cards=new int[n+2];
        long seen=0;
        for(int i=0;i<n;i++) {
            int c=Cards.parse(example.substring(2*i,2*i+2));
            cards[i+2]=c;
            seen|=1L<<c;
        }
        if(Long.bitCount(seen)!=n) throw new IllegalArgumentException("Duplicate board card");
        return cards;
    }
    public static String key(int[] cards) {
        return Texture.key(cards)+(cards.length==5?"":"\n"+Texture.change(cards));
    }
    public static int potTenths(int action) {
        return action<3?76:HISTORY[action].endsWith("calls")?152:114;
    }
    public static final class Row {
        public final int action,count,permille,street;
        public final String example,label;
        public final double gap;
        Row(String line) throws IOException {
            String[] columns=line.split("\t",-1);
            if (columns.length!=5) throw new IOException("Missing three-way fields");
            int[] cards=board(columns[0]);
            label=key(cards); street=cards.length-2;
            StringBuilder sample=new StringBuilder();
            for(int i=2;i<cards.length;i++) sample.append(Cards.display(cards[i])).append(' ');
            example=sample.toString().trim();
            action=Integer.parseInt(columns[1]);
            count=Integer.parseInt(columns[2]);
            permille=Integer.parseInt(columns[3]);
            gap=Double.parseDouble(columns[4]);
            if(action<0 || action>=ACTOR.length || count<1 || permille<0 || permille>1000 ||
                    !(gap>=0 && gap<=1)) throw new IOException("Invalid three-way mix");
        }
    }
    private final Map<Integer,Map<String,List<Row>>> data=new TreeMap<>();
    public ThreeBook(InputStream stream) throws IOException {
        try(BufferedReader in=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
            for(String line;(line=in.readLine())!=null;) {
                Row row=new Row(line);
                List<Row> rows=data.computeIfAbsent(row.street,k->new LinkedHashMap<>())
                        .computeIfAbsent(row.label,k->new ArrayList<>());
                if (!rows.isEmpty() && row.action<=rows.get(rows.size()-1).action)
                    throw new IOException("Unordered decision");
                rows.add(row);
            }
        } catch(IllegalArgumentException e) { throw new IOException("Invalid example",e); }
        if (data.size()!=3) throw new IOException("Missing street");
    }
    public List<String> labels(int street) {
        return new ArrayList<>(data.get(street).keySet());
    }
    public List<Row> rows(int street,String label) { return data.get(street).get(label); }
}
