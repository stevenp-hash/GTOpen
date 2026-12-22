package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Offline integration checks for downloads, updates and cached lookups. */
final class PackStoreChecks {
    private static final String ID="btn-bb-20", INDEX="index.tsv", PAGE="20-3-0-2.tsv";
    private static final String ROOT="20\tAs7h2d\t56\t121\n";
    private static final String TABLE="Ace-high · Rainbow · Dry\t\t121\t*\t371\t1\tAs7h2d\n";
    private interface Action { void run() throws IOException; }
    private static void fail(Action action) {
        try { action.run(); throw new AssertionError("Accepted invalid pack data"); }
        catch (IOException expected) { /* invalid data or failed transport */ }
    }
    private static void check(boolean ok,String reason) {
        if (!ok) throw new AssertionError(reason);
    }
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static byte[] archive(String... entries) throws IOException {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try (ZipOutputStream zip=new ZipOutputStream(data)) {
            for (int i=0;i<entries.length;i+=2) {
                zip.putNextEntry(new ZipEntry(entries[i]));
                zip.write(bytes(entries[i+1]));
                zip.closeEntry();
            }
        }
        return data.toByteArray();
    }
    private static String publish(Map<String,byte[]> server,byte[] body) throws Exception {
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        server.put(INDEX,bytes(ID+"\t"+body.length+"\t"+hash+"\n"));
        server.put(hash+".zip",body);
        return hash;
    }
    private static void read(PackStore store,int expected) throws IOException {
        TextureBook book=store.read(ID,PAGE);
        check(book.groups().get(0).range().permille==expected,"wrong cached strategy");
    }
    private static void clear(Path dir) throws IOException {
        try (DirectoryStream<Path> files=Files.newDirectoryStream(dir)) {
            for (Path p:files) Files.delete(p);
        }
        Files.delete(dir);
    }

    static void run() throws Exception {
        Path dir=Files.createTempDirectory("gtopen-packs-");
        try {
            Map<String,byte[]> server=new HashMap<>();
            PackStore store=new PackStore(dir.toFile(),name->{
                byte[] body=server.get(name);
                if (body==null) throw new FileNotFoundException(name);
                return new ByteArrayInputStream(body);
            });
            PackStore.Source offline=name->{ throw new AssertionError("Unexpected network request "+name); };
            byte[] good=archive("roots.tsv",ROOT,PAGE,TABLE);
            String hash=publish(server,good);
            check(!store.available(ID) && !store.cached(ID) && store.bytes(ID)==0,"empty cache");
            store.refresh();
            check(store.available(ID) && !store.cached(ID) && store.bytes(ID)==good.length,"catalogue");
            store.download(ID);
            PackStore cold=new PackStore(dir.toFile(),offline);
            check(cold.available(ID) && cold.cached(ID),"persistent catalogue and pack");
            read(cold,371);
            fail(()->cold.read(ID,"../"+PAGE));
            fail(()->cold.read(ID,"roots.tsv"));
            fail(()->cold.read(ID,"20-3-0-1.tsv"));
            fail(()->cold.remove("../"+ID));
            fail(()->store.download("../"+ID));
            check(!cold.available("../"+ID) && !cold.cached("../"+ID),"path traversal");

            String row=ID+"\t"+good.length+"\t"+hash+"\n";
            for (String bad:new String[]{"",row+row,"../"+row,"Bad\t1\t"+hash,row+"broken\n",
                    ID+"\t0\t"+hash,ID+"\t999999999\t"+hash,ID+"\t1\tbad",ID+"\t1\t"+hash.toUpperCase(Locale.ROOT)}) {
                server.put(INDEX,bytes(bad));
                fail(store::refresh);
                check(store.available(ID) && store.bytes(ID)==good.length,"catalogue rolled back");
            }
            server.put(INDEX,new byte[130*1024]);
            fail(store::refresh);
            server.clear();
            fail(store::refresh);
            fail(()->store.download(ID));
            check(new PackStore(dir.toFile(),offline).available(ID),"index retained on disk");
            for (int length:new int[]{good.length-1,good.length,good.length+1}) {
                server.put(hash+".zip",new byte[length]);
                fail(()->store.download(ID));
                read(cold,371);
            }
            for (byte[] bad:new byte[][]{
                    bytes("not a ZIP"),archive(PAGE,TABLE),archive("roots.tsv",ROOT),
                    archive("roots.tsv",ROOT,"../"+PAGE,TABLE),archive("roots.tsv",ROOT,PAGE,TABLE,"extra.bin","x"),
                    archive("roots.tsv",ROOT,"20-3-1-0.tsv",TABLE),archive("roots.tsv",ROOT,"21-3-0-2.tsv",TABLE),
                    archive("roots.tsv",ROOT,PAGE,TABLE.replace("371","1001")),
                    archive("roots.tsv",ROOT,PAGE,TABLE.replace("Ace-high · Rainbow · Dry","wrong")),
                    archive("roots.tsv",ROOT,PAGE,TABLE.replace("\t\t","\tOvercard\t")),
                    archive("roots.tsv",ROOT,PAGE,TABLE.replace("As7h2d","As7hAs")),
                    archive("roots.tsv",ROOT,PAGE,"a".repeat((4<<20)+1))}) {
                publish(server,bad);
                store.refresh();
                fail(()->store.download(ID));
                read(cold,371);
            }
            publish(server,archive("roots.tsv",ROOT,PAGE,TABLE.replace("371","614")));
            store.refresh();
            store.download(ID);
            read(cold,614);
            server.put(INDEX,bytes("other\t123\t"+hash+"\n"));
            store.refresh();
            PackStore old=new PackStore(dir.toFile(),offline);
            check(!old.available(ID) && old.cached(ID) && old.bytes(ID)>0,"delisted pack kept offline");
            read(old,614);
            old.remove(ID);
            old.remove(ID);
            check(!old.cached(ID) && old.bytes(ID)==0,"removed pack");
            fail(()->old.read(ID,PAGE));
            try (DirectoryStream<Path> files=Files.newDirectoryStream(dir,"*.part")) {
                check(!files.iterator().hasNext(),"abandoned downloads");
            }
            System.out.println("Offline pack downloads, validation, replacement, persistence and removal passed");
        } finally { clear(dir); }
    }
    public static void main(String[] args) throws Exception {
        run();
        for (String arg:args) {
            Path source=Path.of(arg), dir=Files.createTempDirectory("gtopen-published-");
            try {
                PackStore store=new PackStore(dir.toFile(),name->Files.newInputStream(source.resolve(name)));
                store.refresh();
                for (String row:Files.readAllLines(source.resolve(INDEX))) {
                    String id=row.split("\t")[0];
                    store.download(id);
                    check(store.cached(id),"pack "+id);
                    System.out.println("Verified "+id+" ("+store.bytes(id)+" bytes)");
                }
            } finally { clear(dir); }
        }
    }
}
