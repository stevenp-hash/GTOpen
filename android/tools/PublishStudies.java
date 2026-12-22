package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Local generator for one verified study per decision. Does not publish or read live hands. */
public final class PublishStudies {
    private final Path target;
    private final Map<String,String> rows=new TreeMap<>();
    private final Map<String,Scenario> models=models();
    private final Set<String> retained=new HashSet<>();
    private long total;

    private PublishStudies(Path target) throws IOException {
        Files.createDirectories(target);
        this.target=target;
    }
    static Map<String,Scenario> models() {
        Map<String,Scenario> models=new TreeMap<>();
        for (int d:Scenario.DEPTHS) for (int a=0;a<Scenario.BB;a++) for (int b=a+1;b<=Scenario.BB;b++)
            for (boolean three:new boolean[]{true,false}) {
                Scenario s=new Scenario(a,b,d,three);
                if (!s.bundled) models.putIfAbsent(s.id,s);
            }
        return models;
    }
    // For extending an existing catalogue with a smaller baseline release. The
    // existing, verified rows win even if that release also contains their IDs.
    private void keepExisting() throws IOException {
        var index=RemoteStudies.parse(Files.readAllBytes(target.resolve("index.tsv")));
        for (var entry:index.entrySet()) {
            PackStore.Item item=entry.getValue();
            String key=entry.getKey();
            RemoteStudies.decode(key,item,Files.readAllBytes(target.resolve(item.hash+".gtz")));
            retained.add(key);
            rows.put(key,item.size+"\t"+item.hash);
            total+=item.size;
        }
        System.out.println("Retained "+retained.size()+" verified decision pages");
    }
    static byte[] encode(String key,byte[] text) throws IOException {
        byte[] encoded=TextureCodec.encode(text);
        if (!Arrays.equals(TextureCodec.decode(encoded),text)) throw new IOException("Codec mismatch: "+key);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (GZIPOutputStream out=new GZIPOutputStream(bytes)) {
            out.write((key+"\n").getBytes(StandardCharsets.US_ASCII));
            out.write(encoded);
        }
        return bytes.toByteArray();
    }
    private void add(Scenario game,PackStore.Assets source) throws IOException {
        for (int n=3;n<=5;n++) for (int line:game.lines(n)) for (int role:TextureBook.decisions(n,line)) {
            String name=game.page(n,line,role);
            String key=RemoteStudies.key(game,n,line,role);
            if (retained.contains(key)) continue;
            byte[] text=TextureCodec.read(source.open(name));
            byte[] data=encode(key,text);
            var digest=PackStore.digest();
            digest.update(data);
            String hash=PackStore.hex(digest);
            RemoteStudies.decode(key,new PackStore.Item(data.length,hash),data);
            if (rows.put(key,data.length+"\t"+hash)!=null) throw new IOException("Duplicate page "+key);
            Files.write(target.resolve(hash+".gtz"),data);
            total+=data.length;
        }
    }
    private Scenario model(String id) throws IOException {
        Scenario game=models.get(id);
        if (game==null) throw new IOException("Unknown campaign model: "+id);
        return game;
    }
    private void release(Path dir) throws IOException {
        var index=PackStore.parseIndex(Files.newInputStream(dir.resolve("index.tsv")));
        for (var entry:new TreeMap<>(index).entrySet()) {
            Scenario s=model(entry.getKey());
            PackStore.Item item=entry.getValue();
            Path archive=dir.resolve(item.hash+".zip");
            if (!PackStore.matches(archive,item)) throw new IOException("Bad campaign pack "+s.id);
            PackStore.validate(archive);
            try (ZipFile zip=new ZipFile(archive.toFile())) {
                add(s,name->{
                    ZipEntry page=zip.getEntry(name);
                    if (page==null) throw new IOException("Missing "+s.id+"/"+name);
                    return zip.getInputStream(page);
                });
            }
        }
    }
    private void finish() throws IOException {
        StringBuilder data=new StringBuilder();
        rows.forEach((key,value)->data.append(key).append('\t').append(value).append('\n'));
        byte[] bytes=data.toString().getBytes(StandardCharsets.US_ASCII);
        RemoteStudies.parse(bytes);
        Path temp=Files.createTempFile(target,"index-",".tmp");
        try {
            Files.write(temp,bytes);
            Files.move(temp,target.resolve("index.tsv"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
        System.out.printf("%d verified pages, %d bytes, %d index bytes%n",rows.size(),total,bytes.length);
    }
    public static void main(String[] args) throws IOException {
        if (args.length<3) throw new IllegalArgumentException("OUTPUT [--keep-existing] [--release DIR] [--button DEPTH DIR] [--model ID DIR]");
        PublishStudies build=new PublishStudies(Path.of(args[0]));
        for (int i=1;i<args.length;) {
            String option=args[i++];
            if (option.equals("--keep-existing") && i==2) {
                build.keepExisting();
            } else if (option.equals("--release")) {
                build.release(Path.of(args[i++]));
            } else if (option.equals("--button") || option.equals("--model")) {
                String id=args[i++];
                Path dir=Path.of(args[i++]);
                Scenario s=option.equals("--button") ? new Scenario(Scenario.BTN,Scenario.BB,Integer.parseInt(id),false)
                        : build.model(id);
                if (option.equals("--button") && !s.bundled) throw new IOException("Unknown button depth "+id);
                build.add(s,name->Files.newInputStream(dir.resolve(name)));
            } else throw new IllegalArgumentException("Unknown option "+option);
        }
        build.finish();
    }
}
