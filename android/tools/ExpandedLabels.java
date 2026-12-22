package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** One line per board and concatenated holdings, using the exact app classifiers. */
public final class ExpandedLabels {
    public static void main(String[] args) throws IOException {
        var in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
        var out=new PrintWriter(new OutputStreamWriter(System.out,StandardCharsets.UTF_8),true);
        for(String line;(line=in.readLine())!=null;) {
            String[] parts=line.split("\t",-1);
            if(parts.length!=2 || parts[1].length()%4!=0) throw new IOException("Input");
            int[] cards=ThreeBook.board(parts[0]);
            StringBuilder labels=new StringBuilder(Texture.key(cards));
            if (cards.length>5) labels.append(" · ").append(Texture.change(cards));
            for (int i=0;i<parts[1].length();i+=4) {
                cards[0]=Cards.parse(parts[1].substring(i,i+2));
                cards[1]=Cards.parse(parts[1].substring(i+2,i+4));
                if (!Cards.valid(cards)) throw new IOException("Cards");
                labels.append('\t').append(Texture.holding(cards));
            }
            out.println(labels);
        }
    }
}
