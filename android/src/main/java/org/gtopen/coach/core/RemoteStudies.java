package org.gtopen.coach.core;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.HttpsURLConnection;

/** One background reader per app. Only the catalogue and content hashes leave the device. */
public final class RemoteStudies {
    private static final String HOST="https://raw.githubusercontent.com/stevenp-hash/GTOpen/codex/android-tournament-coach/android/packs/online/";
    private static final String INDEX="index.tsv";
    private static final int MAX_INDEX=512<<10, MAX_PAGE=(4<<20)+65536;
    private static final long REFRESH_MS=60*60*1000L;
    private static final Pattern KEY=Pattern.compile("[a-z0-9-]{1,64}/[0-9]{1,3}-[345]-([0-9]|10)-[0-3]\\.tsv");
    private static final Pattern HASH=Pattern.compile("[a-f0-9]{64}");
    private final Path dir;
    private final PackStore.Assets source;
    private final long budget;
    private Map<String,PackStore.Item> index;
    private long nextRefresh;

    public RemoteStudies(File dir) { this(dir,RemoteStudies::open,12L<<20); }
    RemoteStudies(File dir,PackStore.Assets source,long budget) {
        this.dir=dir.toPath();
        this.source=source;
        this.budget=budget;
    }
    public static String key(Scenario game,int street,int line,int role) {
        if (!game.supports(street,line,role)) throw new IllegalArgumentException("Outside betting tree");
        // Dedicated BTN charts and the shared late-opener profile have different ranges.
        return (game.bundled?"button-":"")+game.id+"/"+game.page(street,line,role);
    }
    public static final class Result {
        public final TextureBook page;
        public final TextureBook.Group group;
        public final boolean cached;
        private Result(TextureBook page,int[] cards,boolean cached) {
            this.page=page;
            this.cached=cached;
            TextureBook.Group g=page.find(cards);
            group=g!=null && g.mixes.containsKey(Texture.holding(cards)) ? g : null;
        }
    }
    private static InputStream open(String name) throws IOException {
        HttpsURLConnection c=(HttpsURLConnection)new URL(HOST+name).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(5500);
        c.setReadTimeout(7500);
        c.setRequestProperty("Accept-Encoding","identity");
        try {
            if (c.getResponseCode()!=200) throw new IOException("Study unavailable");
            return new FilterInputStream(c.getInputStream()) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { c.disconnect(); }
                }
            };
        } catch (IOException e) { c.disconnect(); throw e; }
    }
    private static byte[] read(InputStream stream,int limit) throws IOException {
        try (InputStream in=stream) {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[16384];
            for (int count;(count=in.read(buf))!=-1;) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                if (count>limit-out.size()) throw new IOException("Oversized study");
                out.write(buf,0,count);
            }
            return out.toByteArray();
        }
    }
    static Map<String,PackStore.Item> parse(byte[] bytes) throws IOException {
        if (bytes.length==0 || bytes.length>MAX_INDEX) throw new IOException("Invalid study index length");
        Map<String,PackStore.Item> result=new HashMap<>();
        try (BufferedReader in=new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(bytes),StandardCharsets.US_ASCII.newDecoder()))) {
            for (String row;(row=in.readLine())!=null;) {
                String[] f=row.split("\t",-1);
                if (f.length!=3 || !KEY.matcher(f[0]).matches() || !HASH.matcher(f[2]).matches()
                        || result.size()>=4096) throw new IOException("Invalid study index");
                int length=Integer.parseInt(f[1]);
                if (length<1 || length>MAX_PAGE || result.put(f[0],new PackStore.Item(length,f[2]))!=null)
                    throw new IOException("Study size or duplicate ID");
            }
        } catch (NumberFormatException e) { throw new IOException("Invalid study size",e); }
        if (result.isEmpty()) throw new IOException("Empty study index");
        return result;
    }
    private void catalogue() throws IOException {
        long now=System.currentTimeMillis();
        Path path=dir.resolve(INDEX);
        if (index==null && Files.isRegularFile(path)) {
            try {
                index=parse(read(Files.newInputStream(path),MAX_INDEX));
                nextRefresh=Math.min(now,Files.getLastModifiedTime(path).toMillis())+REFRESH_MS;
            } catch (IOException corrupt) { Files.deleteIfExists(path); }
        }
        if (now<nextRefresh && index!=null) return;
        try {
            byte[] bytes=read(source.open(INDEX),MAX_INDEX);
            Map<String,PackStore.Item> updated=parse(bytes);
            save(path,bytes);
            index=updated;
            nextRefresh=now+REFRESH_MS;
        } catch (IOException e) {
            if (index==null || Thread.currentThread().isInterrupted()) throw e;
            nextRefresh=now+60000; // Allow offline use of the last verified page catalogue.
        }
    }
    private void save(Path target,byte[] bytes) throws IOException {
        Path idx=dir.resolve(INDEX);
        long size=bytes.length;
        if (!target.equals(idx)) size+=Files.size(idx);
        if (size>budget) throw new IOException("Study exceeds cache budget");
        List<File> cached=new ArrayList<>();
        try (DirectoryStream<Path> files=Files.newDirectoryStream(dir,"*.gtz")) {
            for (Path path:files) if (!target.equals(path)) {
                cached.add(path.toFile());
                size+=Files.size(path);
            }
        }
        cached.sort(Comparator.comparingLong(File::lastModified));
        for (File old:cached) {
            if (size<=budget) break;
            size-=Files.size(old.toPath());
            Files.delete(old.toPath());
        }
        Path temp=dir.resolve("incoming.part");
        try {
            Files.write(temp,bytes);
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
    static TextureBook decode(String key,PackStore.Item item,byte[] packed) throws IOException {
        if (packed.length!=item.size) throw new IOException("Short study page");
        var digest=PackStore.digest();
        digest.update(packed);
        if (!PackStore.hex(digest).equals(item.hash)) throw new IOException("Study checksum mismatch");
        byte[] bytes=read(new GZIPInputStream(new ByteArrayInputStream(packed)),MAX_PAGE);
        byte[] header=(key+"\n").getBytes(StandardCharsets.US_ASCII);
        if (bytes.length<=header.length || !Arrays.equals(header,Arrays.copyOf(bytes,header.length)))
            throw new IOException("Incorrect model or decision");
        byte[] data=TextureCodec.decode(Arrays.copyOfRange(bytes,header.length,bytes.length));
        TextureBook page=new TextureBook(new ByteArrayInputStream(data));
        int street=Integer.parseInt(key.substring(key.indexOf('/')+1).split("-")[1]);
        for (TextureBook.Group group:page.groups()) if (group.range().example.length()!=street*2)
            throw new IOException("Incorrect study street");
        return page;
    }
    /** Called exclusively on a dedicated background executor after the user opts in. */
    public synchronized Result find(Scenario game,int line,int role,int[] cards) throws IOException {
        int street=cards.length-2;
        if (!Cards.valid(cards) || !game.supports(street,line,role)) return null;
        String key=key(game,street,line,role);
        Files.createDirectories(dir);
        catalogue();
        PackStore.Item item=index.get(key);
        if (item==null) return null;
        String filename=item.hash+".gtz";
        Path file=dir.resolve(filename);
        if (Files.isRegularFile(file)) {
            try {
                TextureBook book=decode(key,item,read(Files.newInputStream(file),(int)item.size));
                Files.setLastModifiedTime(file,FileTime.fromMillis(System.currentTimeMillis()));
                return new Result(book,cards,true);
            } catch (InterruptedIOException e) { throw e; }
            catch (IOException corrupt) { Files.deleteIfExists(file); }
        }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        byte[] bytes=read(source.open(filename),(int)item.size);
        TextureBook book=decode(key,item,bytes);
        save(file,bytes);
        return new Result(book,cards,false);
    }
}
