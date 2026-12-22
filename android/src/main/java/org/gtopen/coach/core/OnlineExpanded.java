package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** Private catalogue -> one scenario manifest -> just the selected decision page.
 * Authentication and the hosting location belong to the supplied transport. */
public final class OnlineExpanded {
    private static final int INDEX_LIMIT=1<<20, LIMIT=8<<20, MAX_PAGES=150000;
    private static final Pattern SHA=Pattern.compile("[0-9a-f]{64}");
    private final PackStore.Assets source;
    // Cache only verified compressed bytes in this browsing session. No private files on disk.
    private final LinkedHashMap<String,byte[]> cache=new LinkedHashMap<>(16,0.75f,true);
    private int cached;
    private List<Study> studies=Collections.emptyList();

    public OnlineExpanded(File directory,PackStore.Assets source) {
        this.source=Objects.requireNonNull(source);
    }
    public static final class Study {
        public final String title;
        public final int pages;
        private final PackStore.Item manifest;
        public boolean sameVersion(Study other) {
            return other!=null && title.equals(other.title) && pages==other.pages &&
                    manifest.hash.equals(other.manifest.hash) && manifest.size==other.manifest.size;
        }
        private Study(String[] f) throws IOException {
            require(f.length==4);
            title=ExpandedBook.label(f[0],320);
            pages=ExpandedBook.integer(f[1],1,MAX_PAGES);
            manifest=item(f[2],f[3]);
        }
    }
    private static final class Ref {
        final String header;
        final PackStore.Item file;
        Ref(String[] fields) throws IOException {
            header=String.join("\t",Arrays.copyOf(fields,7))+"\n";
            file=item(fields[7],fields[8]);
        }
    }
    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid expanded study");
    }
    private static PackStore.Item item(String size,String hash) throws IOException {
        require(SHA.matcher(hash).matches());
        return new PackStore.Item(ExpandedBook.integer(size,1,LIMIT),hash);
    }
    private static byte[] bounded(InputStream stream,int limit) throws IOException {
        if (stream==null) throw new IOException("Missing expanded study data");
        try (InputStream in=stream) {
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            byte[] buffer=new byte[16384];
            for (int n;(n=in.read(buffer,0,Math.min(buffer.length,limit-data.size()+1)))!=-1;) {
                require(n>0 && n<=limit-data.size());
                data.write(buffer,0,n);
            }
            require(data.size()>0);
            return data.toByteArray();
        }
    }
    public List<Study> catalogue() throws IOException {
        byte[] data=bounded(source.open("expanded/index.tsv"),INDEX_LIMIT);
        List<Study> next=new ArrayList<>();
        Set<String> names=new HashSet<>();
        ExpandedBook.rows(data,4096,f->{
            Study s=new Study(f);
            require(names.add(s.title));
            next.add(s);
        });
        studies=Collections.unmodifiableList(next);
        return studies;
    }

    private synchronized byte[] fetch(PackStore.Item item) throws IOException {
        byte[] hit=cache.get(item.hash);
        if (hit!=null) {
            require(hit.length==item.size);
            return hit;
        }
        byte[] bytes=bounded(source.open("expanded/"+item.hash+".gtx"),(int)item.size);
        require(bytes.length==item.size);
        var digest=PackStore.digest();
        digest.update(bytes);
        require(PackStore.hex(digest).equals(item.hash));
        while (cached+bytes.length>LIMIT || cache.size()>=256) {
            String oldest=cache.keySet().iterator().next();
            cached-=cache.remove(oldest).length;
        }
        cache.put(item.hash,bytes);
        cached+=bytes.length;
        return bytes;
    }
    private byte[] inflate(PackStore.Item file,String header) throws IOException {
        try (DataInputStream gzip=new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(fetch(file))))) {
            // A page includes its own manifest row, preventing a swap between decisions.
            if (header!=null) {
                byte[] expected=header.getBytes(StandardCharsets.UTF_8), actual=new byte[expected.length];
                gzip.readFully(actual);
                require(Arrays.equals(expected,actual));
            }
            return bounded(gzip,LIMIT);
        }
    }
    public ExpandedBook open(Study study) throws IOException {
        require(studies.contains(study));
        List<ExpandedBook.Page> pages=new ArrayList<>();
        Map<ExpandedBook.Page,Ref> refs=new IdentityHashMap<>();
        ExpandedBook.rows(inflate(study.manifest,null),study.pages,f->{
            require(f.length==9 && study.title.equals(f[1]));
            ExpandedBook.Page page=ExpandedBook.onlinePage(f);
            pages.add(page);
            refs.put(page,new Ref(f));
        });
        require(pages.size()==study.pages);
        return new ExpandedBook(study.title,pages,page->{
            Ref ref=refs.get(page);
            require(ref!=null);
            return inflate(ref.file,ref.header);
        });
    }
}
