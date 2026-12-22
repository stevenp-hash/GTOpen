package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** No host or credentials. Serve copies of the bundled three-player fixture. */
final class RemoteThreeChecks {
    private static final String INDEX="three/index.tsv";
    private static final class Site implements PackStore.Assets {
        final List<String> calls=new ArrayList<>();
        String index,path;
        byte[] payload;
        void publish(int flops,int boards,byte[] gzip) throws IOException {
            payload=gzip;
            var digest=PackStore.digest();
            digest.update(gzip);
            String hash=PackStore.hex(digest);
            index=flops+"\t"+boards+"\t"+gzip.length+"\t"+hash+"\n";
            path="three/"+hash+".gz";
        }
        @Override public InputStream open(String name) throws IOException {
            calls.add(name);
            if (name.equals(INDEX)) return new ByteArrayInputStream(index.getBytes(StandardCharsets.US_ASCII));
            check(name.equals(path));
            if (payload==null) throw new IOException("Offline");
            return new ByteArrayInputStream(payload);
        }
    }
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Three-player update check failed");
    }
    private static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try (GZIPOutputStream zip=new GZIPOutputStream(out)) { zip.write(data); }
        return out.toByteArray();
    }
    private static void reject(Site source) {
        try {
            RemoteThree.fetch(source,null);
            throw new AssertionError("Accepted malformed private three-player data");
        } catch (IOException expected) { /* rejected */ }
    }
    static void run() throws IOException {
        byte[] text=Files.readAllBytes(Path.of("study/three.tsv"));
        ThreeBook expected=new ThreeBook(new ByteArrayInputStream(text));
        int flops=0,boards=0;
        for (int n=3;n<=5;n++) for (String key:expected.labels(n)) {
            int count=expected.rows(n,key).get(0).count;
            if (n==3) flops+=count;
            boards+=count;
        }
        Site source=new Site();
        byte[] data=gzip(text);
        source.publish(flops,boards,data);
        String index=source.index;
        RemoteThree first=RemoteThree.fetch(source,null);
        check(first.flops==flops && first.boards==boards && source.calls.equals(List.of(INDEX,source.path)));
        for (int n=3;n<=5;n++) check(first.book.labels(n).equals(expected.labels(n)));
        check(first==RemoteThree.fetch(source,first) && source.calls.equals(List.of(INDEX,source.path,INDEX)));

        for (String bad:new String[]{"",index+index,index.trim(),index.replaceFirst("[0-9]+","0"),
                index.replaceFirst("[0-9]+","-1"),index.replaceFirst("[a-f0-9]{64}","../bad"),
                "1\t3\t8388609\t"+"0".repeat(64)+"\n","x".repeat(129)}) {
            source.index=bad;
            int before=source.calls.size();
            reject(source);
            check(source.calls.size()==before+1);
        }
        source.index=index;
        source.payload=null;
        reject(source);
        source.payload=Arrays.copyOf(data,data.length-1);
        reject(source);
        source.payload=Arrays.copyOf(data,data.length+1);
        reject(source);
        source.payload=data.clone();
        source.payload[data.length/2]^=1;
        reject(source);
        source.publish(flops+1,boards,data);
        reject(source);
        source.publish(flops,boards+1,data);
        reject(source);
        source.publish(flops,boards,Arrays.copyOf(data,data.length-1));
        reject(source);
        source.publish(flops,boards,gzip("bad row\n".getBytes(StandardCharsets.US_ASCII)));
        reject(source);
        source.publish(flops,boards,gzip(new byte[(8<<20)+1]));
        reject(source);

        String original=new String(text,StandardCharsets.UTF_8);
        byte[] changed=(original.contains("\r\n") ? original.replace("\r\n","\n") :
                original.replace("\n","\r\n")).getBytes(StandardCharsets.UTF_8);
        source.publish(flops,boards,gzip(changed));
        RemoteThree next=RemoteThree.fetch(source,first);
        check(next!=first && next.boards==boards && first.book.labels(3).equals(next.book.labels(3)));
        int before=source.calls.size();
        try {
            Thread.currentThread().interrupt();
            reject(source);
        } finally { Thread.interrupted(); }
        check(source.calls.size()==before);
        System.out.println("Private three-player study passed for "+flops+" flops, "+boards+
                " boards, digest, size, cancellation and unchanged index");
    }
    public static void main(String[] args) throws IOException { run(); }
}
