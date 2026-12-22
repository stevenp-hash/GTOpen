package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Consolidate the staged three-way samples by texture. No work files go into the APK. */
public final class PackThree {
    private static final class Stats {
        final String board;
        final int id;
        int count;
        long sum;
        double maxGap;
        Stats(String board,int id) { this.board=board; this.id=id; }
    }
    public static void main(String[] args) throws IOException {
        Path dir=Path.of(args[0]),dest=Path.of(args[1]);
        Set<String> examples=new HashSet<>();
        Map<String,Map<Integer,Stats>> byTexture=new TreeMap<>();
        int roots=0, decisions=0;
        try(var paths=Files.list(dir)) {
            for(Path p:paths.filter(x->x.toString().endsWith(".zip")).sorted().toList()) {
                String flop=p.getFileName().toString().substring(0,6);
                try(ZipFile zip=new ZipFile(p.toFile());
                    BufferedReader in=new BufferedReader(new InputStreamReader(zip.getInputStream(
                            zip.getEntry("decisions.tsv")),StandardCharsets.UTF_8))) {
                    Set<String> seen=new HashSet<>();
                    for(String line;(line=in.readLine())!=null;) {
                        String[] f=line.split("\t",-1);
                        int id=Arrays.asList(ThreeBook.HISTORY).indexOf(f[2]);
                        int[] board=ThreeBook.board(f[0]);
                        double gap=Double.parseDouble(f[7]);
                        String[] mix=f[5].split("[|]");
                        int value=Integer.parseInt(mix[1]);
                        if(f.length!=8 || !f[0].startsWith(flop) || id<0 || !ThreeBook.ACTOR[id].equals(f[1])
                            || Math.abs(Double.parseDouble(f[3])*10-ThreeBook.potTenths(id))>0.01
                            || !f[4].equals(id<3?"Check|Bet 50%":"Fold|Call") || value<0 || value>1000
                            || value+Integer.parseInt(mix[0])!=1000 || Integer.parseInt(f[6])<1
                            || !(gap>=0 && gap<=1) || !seen.add(f[0]+"/"+id))
                            throw new IOException("Incorrect three-way decision in "+p);
                        String label=board.length+" "+ThreeBook.key(board);
                        Stats stats=byTexture.computeIfAbsent(label,x->new TreeMap<>())
                                .computeIfAbsent(id,x->new Stats(f[0],id));
                        stats.count++;
                        stats.sum+=value;
                        stats.maxGap=Math.max(stats.maxGap,gap);
                        examples.add(f[0]);
                        decisions++;
                    }
                    roots++;
                }
            }
        }
        StringBuilder text=new StringBuilder();
        for(var group:byTexture.values()) for(Stats s:group.values()) {
            text.append(s.board).append('\t').append(s.id).append('\t').append(s.count).append('\t')
                    .append(Math.round((double)s.sum/s.count)).append('\t').append(s.maxGap).append('\n');
        }
        byte[] data=text.toString().getBytes(StandardCharsets.UTF_8);
        new ThreeBook(new ByteArrayInputStream(data));
        Files.createDirectories(dest.toAbsolutePath().getParent());
        Files.write(dest,data);
        System.out.printf("%d source flops, %d boards, %d decisions, %d board groups, %d bytes%n",
                roots,examples.size(),decisions,byTexture.size(),data.length);
    }
}
