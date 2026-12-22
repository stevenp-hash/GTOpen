package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;

/**
 * Offline staging only. Input is a batch of immutable <model>.gtc and <model>.gtc.roots copies.
 * GTC1 records the depth but not the ranges, so the controller must preserve original model names.
 * Only consume a successful staging directory. Upload objects before replacing the merged indexes.
 */
public final class PublishCheckpoint {
    private static final String INDEX="index.tsv";

    private static final class Catalogue {
        final Path base, stage;
        final boolean online;
        final Map<String,PackStore.Item> entries;
        int created;
        long bytes;

        Catalogue(Path deploy,Path output,boolean online) throws IOException {
            this.online=online;
            String name=online?"online":"v1";
            base=deploy.resolve(name);
            stage=Files.createDirectory(output.resolve(name));
            Path index=base.resolve(INDEX);
            entries=new TreeMap<>(online ? RemoteStudies.parse(Files.readAllBytes(index))
                    : PackStore.parseIndex(Files.newInputStream(index)));
        }

        void add(String key,byte[] data) throws IOException {
            var digest=PackStore.digest();
            digest.update(data);
            PackStore.Item item=new PackStore.Item(data.length,PackStore.hex(digest));
            String name=item.hash+(online?".gtz":".zip");
            Path file=base.resolve(name);
            if (!PackStore.matches(file,item)) {
                file=stage.resolve(name);
                if (!PackStore.matches(file,item)) {
                    Files.write(file,data,StandardOpenOption.CREATE_NEW);
                    if (!PackStore.matches(file,item)) throw new IOException("Failed checksum for "+key);
                    bytes+=data.length;
                    created++;
                }
            }
            if (online) RemoteStudies.decode(key,item,data);
            else PackStore.validate(file);
            entries.put(key,item);
        }

        void archive(String id,Map<String,byte[]> pages) throws IOException {
            // A previous release can have identical content with different ZIP timestamps/metadata.
            PackStore.Item old=entries.get(id);
            if (old!=null) {
                Path existing=base.resolve(old.hash+".zip");
                if (PackStore.matches(existing,old) && sameTables(existing,pages)) {
                    PackStore.validate(existing);
                    return;
                }
            }
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try (ZipOutputStream zip=new ZipOutputStream(bytes)) {
                for (var table:pages.entrySet()) {
                    ZipEntry entry=new ZipEntry(table.getKey());
                    entry.setTimeLocal(LocalDateTime.of(1980,1,2,0,0));
                    zip.putNextEntry(entry);
                    zip.write(table.getValue());
                    zip.closeEntry();
                }
            }
            add(id,bytes.toByteArray());
        }

        private static boolean sameTables(Path file,Map<String,byte[]> pages) throws IOException {
            try (ZipFile zip=new ZipFile(file.toFile())) {
                if (zip.size()!=pages.size() || !matches(zip,"roots.tsv",pages.get("roots.tsv"))) return false;
                for (var page:pages.entrySet())
                    if (!matches(zip,page.getKey(),page.getValue())) return false;
                return true;
            }
        }
        private static boolean matches(ZipFile zip,String key,byte[] data) throws IOException {
            ZipEntry entry=zip.getEntry(key);
            if (entry==null || entry.getSize()!=data.length) return false;
            try (InputStream in=zip.getInputStream(entry)) {
                return Arrays.equals(in.readNBytes(data.length+1),data);
            }
        }

        byte[] manifest() throws IOException {
            StringBuilder rows=new StringBuilder();
            entries.forEach((key,item)->rows.append(key).append('\t').append(item.size).append('\t')
                    .append(item.hash).append('\n'));
            byte[] data=rows.toString().getBytes(StandardCharsets.US_ASCII);
            if (online) RemoteStudies.parse(data);
            else PackStore.parseIndex(new ByteArrayInputStream(data));
            return data;
        }

        void finish(byte[] data) throws IOException {
            Files.write(stage.resolve(INDEX),data,StandardOpenOption.CREATE_NEW);
            System.out.printf("%s: %d objects staged, %d bytes, merged index %d entries, %d bytes%n",
                    stage.getFileName(),created,bytes,entries.size(),data.length);
        }
    }

    private static void export(Path input,Scenario game,Catalogue online,Catalogue v1) throws IOException {
        String id=game.id;
        Path file=input.resolve(id+".gtc"), sidecar=input.resolve(id+".gtc.roots");
        Map<String,byte[]> pages=PackTextures.snapshot(file,sidecar,game.solvedDepth);
        int count=0;
        for (int n=3;n<=5;n++) for (int line:game.lines(n)) for (int role:TextureBook.decisions(n,line)) {
            String name=game.page(n,line,role);
            String key=RemoteStudies.key(game,n,line,role);
            byte[] text=pages.get(name);
            if (text==null || text.length==0) throw new IOException("Missing decision "+key);
            online.add(key,PublishStudies.encode(key,text));
            count++;
        }
        if (pages.size()!=count+1) throw new IOException("Unexpected decision pages in "+id);
        if (v1!=null) v1.archive(id,pages);
    }

    private static List<Scenario> selected(Path input) throws IOException {
        Map<String,Scenario> models=PublishStudies.models();
        List<Scenario> result=new ArrayList<>();
        try (var files=Files.list(input)) {
            for (Path file:files.sorted().toList()) {
                String name=file.getFileName().toString();
                if (name.endsWith(".gtc.roots")) {
                    if (!Files.isRegularFile(input.resolve(name.substring(0,name.length()-6)),LinkOption.NOFOLLOW_LINKS))
                        throw new IOException("Orphan sidecar "+name);
                } else if (name.endsWith(".gtc")) {
                    Scenario game=models.get(name.substring(0,name.length()-4));
                    if (game==null || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
                            || !Files.isRegularFile(input.resolve(name+".roots"),LinkOption.NOFOLLOW_LINKS))
                        throw new IOException("Unknown model or missing checkpoint pair "+name);
                    result.add(game);
                }
            }
        }
        if (result.isEmpty()) throw new IOException("No checkpoint copies in "+input);
        return result;
    }

    public static void main(String[] args) throws IOException {
        if (args.length!=3 && !(args.length==4 && args[3].equals("--online-only")))
            throw new IllegalArgumentException("PublishCheckpoint <copies> <empty-output> <private-deploy> [--online-only]");
        long start=System.nanoTime();
        Path input=Path.of(args[0]).toRealPath(), deploy=Path.of(args[2]).toRealPath();
        Path output=Path.of(args[1]).toAbsolutePath().normalize();
        List<Scenario> batch=selected(input);
        if (output.startsWith(input) || output.startsWith(deploy))
            throw new IOException("Use a separate staging directory");
        output=Files.createDirectories(output).toRealPath();
        try (var files=Files.list(output)) {
            if (output.startsWith(input) || output.startsWith(deploy) || files.findAny().isPresent())
                throw new IOException("Expected an empty staging directory");
        }
        Catalogue online=new Catalogue(deploy,output,true);
        Catalogue v1=args.length==4?null:new Catalogue(deploy,output,false);
        for (Scenario game:batch) {
            try { export(input,game,online,v1); }
            catch (IOException|IllegalArgumentException e) { throw new IOException("Failed "+game.id,e); }
        }
        // No indexes until the entire batch and both merged manifests pass the Android readers.
        byte[] manifest=online.manifest();
        if (v1!=null) v1.finish(v1.manifest());
        online.finish(manifest);
        System.out.printf(Locale.ROOT,"%d models in %.2f s%n",batch.size(),(System.nanoTime()-start)/1e9);
    }
}
