package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class ThreeChecks {
    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("Three-player study data");
    }
    private static void invalid(String data) throws IOException {
        try {
            new ThreeBook(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
            throw new AssertionError("Accepted invalid three-player study data");
        } catch (IOException expected) {}
    }
    static void run() throws IOException {
        ThreeBook book=new ThreeBook(Files.newInputStream(Path.of("study/three.tsv")));
        int groups=0;
        for (int n=3;n<=5;n++) {
            Set<Integer> decisions=new HashSet<>();
            for (String label:book.labels(n)) {
                List<ThreeBook.Row> rows=book.rows(n,label);
                check(!rows.isEmpty() && rows.size()<=12);
                int prev=-1;
                for (ThreeBook.Row row:rows) {
                    check(row.street==n && row.action>prev && row.label.equals(label));
                    check(row.count>0 && row.permille>=0 && row.permille<=1000 && row.gap>=0 && row.gap<=1);
                    check(ThreeBook.potTenths(row.action)==(row.action<3 ? 76 :
                            Set.of(5,8,11).contains(row.action) ? 152 : 114));
                    decisions.add(row.action);
                    prev=row.action;
                }
                groups++;
            }
            check(decisions.size()==12);
        }
        String first="As7h2d\t0\t1\t520\t0.5\n";
        String rest="As7h2dAh\t0\t1\t400\t0\nAs7h2dAh6d\t0\t1\t200\t1\n";
        invalid(first);
        invalid(first+first+rest);
        invalid(first.replace("520","1001")+rest);
        invalid(first.replace("0.5","NaN")+rest);
        invalid(first.replace("2d","As")+rest);
        System.out.println("Three-player study passed for "+groups+" textures, all three streets and 12 decisions");
    }
}
