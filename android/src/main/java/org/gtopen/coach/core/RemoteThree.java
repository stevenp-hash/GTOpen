package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.GZIPInputStream;

/** One verified private three-player release. Keep the last good version in memory. */
public final class RemoteThree {
    private static final int LIMIT=8<<20;
    private static final Pattern INDEX=Pattern.compile(
            "([1-9][0-9]{0,8})\t([1-9][0-9]{0,8})\t([1-9][0-9]{0,7})\t([0-9a-f]{64})\n");
    public final int flops,boards;
    public final ThreeBook book;
    private final String index;

    private RemoteThree(String index,int flops,int boards,ThreeBook book) throws IOException {
        long roots=0,total=0;
        for (int n=3;n<=5;n++) for (String label:book.labels(n)) {
            List<ThreeBook.Row> rows=book.rows(n,label);
            ThreeBook.Row first=rows.get(0);
            check(first.action==0);
            if (n==3) roots+=first.count;
            total+=first.count;
            for (ThreeBook.Row row:rows) check(row.count<=first.count);
        }
        check(roots==flops && total==boards);
        this.index=index;
        this.flops=flops;
        this.boards=boards;
        this.book=book;
    }
    private static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid three-player release");
    }
    private static void active() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Study check cancelled");
    }
    private static byte[] read(InputStream stream,int limit) throws IOException {
        if (stream==null) throw new IOException("Missing three-player data");
        try (InputStream in=stream) {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buffer=new byte[16384];
            while (true) {
                active();
                int n=in.read(buffer,0,Math.min(buffer.length,limit-out.size()+1));
                if (n<0) break;
                check(n>0 && n<=limit-out.size());
                out.write(buffer,0,n);
            }
            return out.toByteArray();
        }
    }
    public static RemoteThree fetch(PackStore.Assets source,RemoteThree previous) throws IOException {
        active();
        String index=new String(read(source.open("three/index.tsv"),128),StandardCharsets.US_ASCII);
        Matcher row=INDEX.matcher(index);
        check(row.matches());
        if (previous!=null && previous.index.equals(index)) return previous;
        int flops=Integer.parseInt(row.group(1)), boards=Integer.parseInt(row.group(2));
        int size=Integer.parseInt(row.group(3));
        String hash=row.group(4);
        check(flops<=boards && size<=LIMIT);
        active();
        byte[] bytes=read(source.open("three/"+hash+".gz"),size);
        check(bytes.length==size);
        var digest=PackStore.digest();
        digest.update(bytes);
        check(PackStore.hex(digest).equals(hash));
        byte[] data=read(new GZIPInputStream(new ByteArrayInputStream(bytes)),LIMIT);
        int width=0;
        for (byte b:data) {
            if (b=='\n') width=0;
            else check(b>=0 && ++width<=256);
        }
        active();
        return new RemoteThree(index,flops,boards,new ThreeBook(new ByteArrayInputStream(data)));
    }
}
