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
    private static PackStore.Assets privateSource(Map<String,byte[]> server) {
        return path->{
            check(path.equals("v1/index.tsv") || path.matches("v1/[0-9a-f]{64}\\.zip"),"unexpected pack route "+path);
            return from(server,path.substring(3));
        };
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
    private static byte[] compactArchive(byte[] page) throws IOException {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try (ZipOutputStream zip=new ZipOutputStream(data)) {
            zip.putNextEntry(new ZipEntry("roots.tsv"));
            zip.write(bytes(ROOT));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(PAGE));
            zip.write(page);
            zip.closeEntry();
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
    private static void compact() throws Exception {
        Path dir=Files.createTempDirectory("gtopen-compact-");
        try {
            Map<String,byte[]> apk=new HashMap<>(), server=new HashMap<>();
            byte[] original=archive("roots.tsv",ROOT,PAGE,TABLE);
            byte[] binary=TextureCodec.encode(bytes(TABLE));
            check(Arrays.equals(bytes(TABLE),TextureCodec.read(new ByteArrayInputStream(binary))),"read GTB1 asset");
            check(Arrays.equals(bytes(TABLE),TextureCodec.read(new ByteArrayInputStream(bytes(TABLE)))),"read TSV asset");
            fail(()->TextureCodec.read(new ByteArrayInputStream(new byte[(4<<20)+1])));
            publish(apk,compactArchive(binary));
            apk.put("compact.tsv",apk.remove(INDEX));
            publish(server,original);
            apk.put(INDEX,server.get(INDEX));
            PackStore.Assets assets=name->from(apk,name);
            PackStore.Assets offline=name->{ throw new AssertionError("Unexpected network request "+name); };
            PackStore cold=new PackStore(dir.toFile(),assets,offline);
            read(cold,371);
            check(!cold.cached(ID) && !cold.hasUpdate(ID),"offline compact pack");
            server.clear();
            server.put(INDEX,apk.get(INDEX));
            PackStore store=new PackStore(dir.toFile(),assets,privateSource(server));
            store.refresh();
            check(!store.hasUpdate(ID),"compare published ZIP with original SHA");
            store.download(ID);
            Files.write(dir.resolve(ID+".zip"),original);
            check(!store.hasUpdate(ID),"compare v4 override with original SHA");
            store.remove(ID);
            publish(server,archive("roots.tsv",ROOT,PAGE,TABLE.replace("371","725")));
            store.refresh();
            check(store.hasUpdate(ID),"new text pack over GTB1");
            store.download(ID);
            read(store,725);
            store.remove(ID);
            read(new PackStore(dir.toFile(),assets,offline),371);
            binary[binary.length-1]^=1;
            publish(server,compactArchive(binary));
            store.refresh();
            fail(()->store.download(ID));
            read(store,371);
            apk.put("compact.tsv",bytes(new String(apk.get("compact.tsv"),StandardCharsets.UTF_8).replace(ID,"other")));
            fail(()->new PackStore(dir.toFile(),assets,offline).read(ID,PAGE));
            System.out.println("Compact assets, original SHA matching, downloads and fallback passed");
        } finally { clear(dir); }
    }
    private static InputStream from(Map<String,byte[]> files,String name) throws IOException {
        byte[] data=files.get(name);
        if (data==null) throw new FileNotFoundException(name);
        return new ByteArrayInputStream(data);
    }
    private static void embedded() throws Exception {
        Path dir=Files.createTempDirectory("gtopen-embedded-");
        try {
            Map<String,byte[]> apk=new HashMap<>(), server=new HashMap<>();
            byte[] original=archive("roots.tsv",ROOT,PAGE,TABLE);
            String originalHash=publish(apk,original);
            PackStore.Assets offline=name->{ throw new AssertionError("Unexpected network request "+name); };
            List<String> opened=new ArrayList<>();
            PackStore.Assets assets=name->{ opened.add(name); return from(apk,name); };
            PackStore cold=new PackStore(dir.toFile(),assets,offline,false);
            check(opened.isEmpty(),"constructor opened assets");
            check(!cold.hasUpdate(ID) && !cold.cached(ID),"offline initial state");
            fail(()->cold.read("../"+ID,PAGE));
            fail(()->cold.read(ID,"../"+PAGE));
            read(cold,371);
            read(cold,371);
            check(opened.equals(List.of(INDEX,originalHash+".zip")),"load one asset only on first use");
            check(!cold.cached(ID) && cold.bytes(ID)==original.length,"bundled pack is not an override");
            Files.writeString(dir.resolve(ID+".bundled"),"bad");
            read(cold,371);

            PackStore store=new PackStore(dir.toFile(),assets,privateSource(server),false);
            server.put(INDEX,apk.get(INDEX)); // No remote ZIP. Identical versions must skip.
            store.refresh();
            check(!store.hasUpdate(ID),"same embedded version");
            store.download(ID);
            check(!store.cached(ID),"no redundant override");
            Path override=dir.resolve(ID+".zip");
            Files.write(override,original); // Existing v4 cache.
            check(!store.hasUpdate(ID) && store.cached(ID),"existing v4 download recognized");
            store.download(ID);
            store.remove(ID);

            byte[] update=archive("roots.tsv",ROOT,PAGE,TABLE.replace("371","622"));
            String updatedHash=publish(server,update);
            store.refresh();
            check(store.hasUpdate(ID),"new version");
            server.remove(updatedHash+".zip");
            fail(()->store.download(ID));
            read(store,371);
            server.put(updatedHash+".zip",update);
            store.download(ID);
            check(!store.hasUpdate(ID) && store.cached(ID),"installed update");
            read(store,622);
            PackStore restart=new PackStore(dir.toFile(),assets,offline,false);
            check(!restart.hasUpdate(ID),"offline update on restart");
            read(restart,622);
            restart.download(ID);
            restart.remove(ID);
            read(restart,371);
            check(restart.hasUpdate(ID) && !restart.cached(ID),"remove restores original");
            store.download(ID);
            Files.writeString(override,"corrupt");
            read(store,371);
            check(store.hasUpdate(ID),"corrupt download can be replaced");
            store.download(ID);
            read(store,622);
            server.clear();
            fail(store::refresh);
            read(store,622);
            server.put(INDEX,apk.get(INDEX));
            store.refresh();
            store.download(ID);
            check(!store.cached(ID) && !store.hasUpdate(ID),"revert to bundled without download");
            read(store,371);
            publish(apk,update);
            read(new PackStore(dir.toFile(),assets,offline,false),622);
            System.out.println("Offline first use, bundled fallback, overrides, identical versions and APK upgrade passed");
        } finally { clear(dir); }
    }

    static void run() throws Exception {
        compact();
        embedded();
        Path dir=Files.createTempDirectory("gtopen-packs-");
        try {
            Map<String,byte[]> server=new HashMap<>();
            PackStore store=new PackStore(dir.toFile(),privateSource(server));
            PackStore.Assets offline=name->{ throw new AssertionError("Unexpected network request "+name); };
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
                PackStore.Assets offline=name->{ throw new AssertionError("Network request "+name); };
                boolean compact=Files.isRegularFile(source.resolve("compact.tsv"));
                PackStore store=new PackStore(dir.toFile(),name->Files.newInputStream(source.resolve(name)),offline,compact);
                int packs=0, pages=0;
                for (String row:Files.readAllLines(source.resolve(compact ? "compact.tsv" : INDEX))) {
                    String id=row.split("\t")[0];
                    String depth=id.substring(id.lastIndexOf('-')+1);
                    String page=depth+"-3-0-2.tsv";
                    check(!store.read(id,page).groups().isEmpty(),"offline read "+id);
                    check(!store.cached(id) && !store.hasUpdate(id),"no downloads "+id);
                    try (ZipFile zip=new ZipFile(source.resolve(row.split("\t")[2]+".zip").toFile())) {
                        pages+=zip.size()-1; // First read validates every table and roots.
                    }
                    packs++;
                }
                System.out.println("Verified "+packs+" embedded packs and "+pages+" tables offline");
            } finally { clear(dir); }
        }
    }
}
