package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;

/** Desktop build step. Keep the published catalogue and pack files byte-for-byte unchanged. */
public final class BundlePacks {
    private static final String ROOTS="roots.tsv", INDEX="index.tsv";
    private static int pages;
    private static long before,after;

    private static void require(boolean ok,String message) throws IOException {
        if (!ok) throw new IOException(message);
    }
    private static byte[] encode(byte[] text,String name) throws IOException {
        if (ROOTS.equals(name)) return text;
        byte[] encoded=TextureCodec.encode(text);
        require(Arrays.equals(text,TextureCodec.decode(encoded)),"Round trip failed for "+name);
        pages++;
        before+=text.length;
        after+=encoded.length;
        return encoded;
    }
    private static byte[] archive(Path file,Scenario spot) throws IOException {
        PackStore.validate(file);
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        try (ZipFile original=new ZipFile(file.toFile()); ZipOutputStream packed=new ZipOutputStream(buffer)) {
            int expected=1;
            for (int n=3;n<=5;n++) for (int line:spot.lines(n)) for (int role:TextureBook.decisions(n,line)) {
                String name=spot.page(n,line,role);
                require(original.getEntry(name)!=null,"Missing "+name+" for "+spot.id);
                expected++;
            }
            require(original.size()==expected,"Unexpected decision table for "+spot.id);
            List<? extends ZipEntry> entries=Collections.list(original.entries());
            entries.sort(Comparator.comparing(ZipEntry::getName));
            packed.setLevel(Deflater.BEST_COMPRESSION);
            for (ZipEntry page:entries) {
                ZipEntry entry=new ZipEntry(page.getName());
                entry.setTimeLocal(LocalDateTime.of(1980,1,2,0,0));
                packed.putNextEntry(entry);
                try (InputStream in=original.getInputStream(page)) {
                    packed.write(encode(in.readAllBytes(),page.getName()));
                }
                packed.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
    private static void packs(Path source,Path dest) throws IOException {
        Path index=source.resolve(INDEX);
        Map<String,PackStore.Item> originals=PackStore.parseIndex(Files.newInputStream(index));
        Map<String,Scenario> required=new TreeMap<>();
        for (int depth:Scenario.DEPTHS) for (int a=0;a<Scenario.BB;a++)
            for (int b=a+1;b<=Scenario.BB;b++) for (boolean three:new boolean[]{false,true}) {
                Scenario spot=new Scenario(a,b,depth,three);
                required.putIfAbsent(spot.id,spot);
            }
        require(required.keySet().equals(originals.keySet()),"Pack catalogue does not match the tournament scenarios");
        StringBuilder catalogue=new StringBuilder();
        Path compact=dest.resolve("compact.tsv");
        Set<String> previous=new HashSet<>();
        if (Files.isRegularFile(compact)) {
            for (PackStore.Item old:PackStore.parseIndex(Files.newInputStream(compact)).values())
                previous.add(old.hash);
        }
        long compressed=0;
        for (String id:required.keySet()) {
            PackStore.Item item=originals.get(id);
            Path file=source.resolve(item.hash+".zip");
            require(PackStore.matches(file,item),"Missing or corrupt pack "+id);
            byte[] bytes=archive(file,required.get(id));
            MessageDigest digest=PackStore.digest();
            digest.update(bytes);
            String hash=PackStore.hex(digest);
            previous.remove(hash);
            Path target=dest.resolve(hash+".zip");
            Files.write(target,bytes);
            PackStore.validate(target);
            catalogue.append(id).append('\t').append(bytes.length).append('\t').append(hash).append('\n');
            compressed+=bytes.length;
        }
        Files.copy(index,dest.resolve(INDEX),StandardCopyOption.REPLACE_EXISTING);
        // Only drop outputs listed by the preceding build in this generated directory.
        for (String stale:previous) Files.deleteIfExists(dest.resolve(stale+".zip"));
        Files.writeString(compact,catalogue,StandardCharsets.UTF_8);
        System.out.println(originals.size()+" offline packs, "+compressed+" ZIP bytes");
    }
    private static void textures(Path source,Path dest) throws IOException {
        Map<Integer,Set<String>> roots=new TreeMap<>();
        for (String row:Files.readAllLines(source.resolve(ROOTS))) {
            String[] f=row.split("\t",-1);
            require(f.length==4 && f[1].matches("([2-9TJQKA][cdhs]){3}")
                    && Integer.parseInt(f[2])>0 && Integer.parseInt(f[3])>=0 && Integer.parseInt(f[3])<=1000,
                    "Invalid built-in root");
            require(roots.computeIfAbsent(Integer.parseInt(f[0]),k->new HashSet<>()).add(f[1]),"Duplicate root");
        }
        require(roots.keySet().containsAll(List.of(12,20,30)),"Missing built-in depth");
        Set<String> expected=new HashSet<>();
        for (int depth:roots.keySet()) for (int n=3;n<=5;n++)
            for (int line:TextureBook.lines(n)) for (int role:TextureBook.decisions(n,line)) {
                String name=TextureBook.page(depth,n,line,role);
                expected.add(name);
                Path file=source.resolve(name);
                require(Files.size(file)<=4<<20,"Oversized page "+name);
                byte[] text=Files.readAllBytes(file);
                TextureBook book=new TextureBook(new ByteArrayInputStream(text));
                for (TextureBook.Group g:book.groups()) for (TextureBook.Mix mix:g.mixes.values())
                    require(mix.example.length()==n*2 && roots.get(depth).contains(mix.example.substring(0,6)),
                            "Wrong source flop in "+name);
                Files.write(dest.resolve(name),encode(text,name));
            }
        try (DirectoryStream<Path> files=Files.newDirectoryStream(source,"*.tsv")) {
            for (Path f:files) {
                String name=f.getFileName().toString();
                require(ROOTS.equals(name) || expected.contains(name),"Unexpected page "+name);
            }
        }
        Files.copy(source.resolve(ROOTS),dest.resolve(ROOTS),StandardCopyOption.REPLACE_EXISTING);
    }
    public static void main(String[] args) throws IOException {
        if (args.length!=3) throw new IllegalArgumentException("BundlePacks <packs/v1> <textures> <generated-assets>");
        Path source=Path.of(args[0]).toRealPath(), tables=Path.of(args[1]).toRealPath();
        Path output=Files.createDirectories(Path.of(args[2])).toRealPath();
        Path packs=Files.createDirectories(output.resolve("packs")).toRealPath();
        Path textures=Files.createDirectories(output.resolve("textures")).toRealPath();
        require(!packs.equals(source) && !textures.equals(tables),"Generated assets must be separate from sources");
        textures(tables,textures);
        packs(source,packs);
        System.out.println(pages+" decision pages verified, "+before+" TSV bytes to "+after+" GTB1 bytes");
    }
}
