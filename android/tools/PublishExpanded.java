package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Build a private, content-addressed expanded library locally. No upload or credentials. */
public final class PublishExpanded {
    private final Path target;
    private final Map<String,String> catalogue=new LinkedHashMap<>();
    private long bytes;
    private int pages;

    private PublishExpanded(Path target) throws IOException {
        this.target=Files.createDirectories(target);
    }
    private String save(String header,byte[] text) throws IOException {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        try (GZIPOutputStream out=new GZIPOutputStream(buffer)) {
            if (header!=null) out.write((header+"\n").getBytes(StandardCharsets.UTF_8));
            out.write(text);
        }
        byte[] data=buffer.toByteArray();
        var digest=PackStore.digest();
        digest.update(data);
        String hash=PackStore.hex(digest);
        Files.write(target.resolve(hash+".gtx"),data);
        bytes+=data.length;
        return data.length+"\t"+hash;
    }
    private void add(Path path) throws IOException {
        ExpandedBook.validate(path);
        // The first seven fields reproduce the source index. Size and digest
        // point at a single compressed page, with its own copy of that row.
        Map<String,StringBuilder> manifests=new LinkedHashMap<>();
        Map<String,Integer> counts=new HashMap<>();
        try (ZipFile zip=new ZipFile(path.toFile());
             BufferedReader in=new BufferedReader(new InputStreamReader(zip.getInputStream(zip.getEntry("index.tsv")),StandardCharsets.UTF_8))) {
            for (String row;(row=in.readLine())!=null;) {
                String[] fields=row.split("\t",-1);
                String title=fields[1];
                if (catalogue.containsKey(title)) throw new IOException("Duplicate study "+title);
                StringBuilder manifest=manifests.computeIfAbsent(title,k->new StringBuilder());
                try (InputStream data=zip.getInputStream(zip.getEntry(fields[0]+".tsv"))) {
                    manifest.append(row).append('\t').append(save(row,data.readAllBytes())).append('\n');
                }
                counts.merge(title,1,Integer::sum);
                pages++;
            }
        }
        for (var entry:manifests.entrySet()) {
            String ref=save(null,entry.getValue().toString().getBytes(StandardCharsets.UTF_8));
            catalogue.put(entry.getKey(),counts.get(entry.getKey())+"\t"+ref);
        }
    }
    private void finish() throws IOException {
        StringBuilder text=new StringBuilder();
        catalogue.forEach((title,ref)->text.append(title).append('\t').append(ref).append('\n'));
        byte[] index=text.toString().getBytes(StandardCharsets.UTF_8);
        OnlineExpanded verify=new OnlineExpanded(target.toFile(),name->{
            if (name.equals("expanded/index.tsv")) return new ByteArrayInputStream(index);
            return Files.newInputStream(target.resolve(name.substring("expanded/".length())));
        });
        int count=0;
        for (OnlineExpanded.Study study:verify.catalogue()) {
            try (ExpandedBook book=verify.open(study)) {
                for (int n=3;n<=5;n++) for (ExpandedBook.Page page:book.models.get(0).pages(n)) {
                    book.read(page);
                    count++;
                }
            }
        }
        if (count!=pages) throw new IOException("Incomplete expanded library");
        Path temp=Files.createTempFile(target,"index-",".tmp");
        try {
            Files.write(temp,index);
            Files.move(temp,target.resolve("index.tsv"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
        System.out.println("Verified "+catalogue.size()+" studies and "+pages+" pages, "+index.length+
                " index bytes, "+bytes+" compressed bytes");
    }
    public static void main(String[] args) throws IOException {
        if (args.length<2) throw new IllegalArgumentException("PublishExpanded <output-dir> <study.zip or release-dir or release/study-*.zip> ...");
        PublishExpanded build=new PublishExpanded(Path.of(args[0]));
        for (int i=1;i<args.length;i++) {
            // PowerShell may pass the wildcard literally. Resolve it before creating a Windows Path.
            String input=args[i], glob="study-*.zip";
            if (input.endsWith(glob)) input=input.substring(0,input.length()-glob.length());
            Path source=Path.of(input);
            if (Files.isDirectory(source)) {
                try (var files=Files.list(source)) {
                    List<Path> inputs=files.filter(p->Files.isRegularFile(p) &&
                            p.getFileName().toString().matches("study-.+\\.zip")).sorted().toList();
                    if (inputs.isEmpty()) throw new IOException("No study-*.zip archives in "+source);
                    for (Path file:inputs) build.add(file);
                }
            } else build.add(source);
        }
        build.finish();
    }
}
