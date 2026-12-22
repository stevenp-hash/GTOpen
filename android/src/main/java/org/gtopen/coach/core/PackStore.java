package org.gtopen.coach.core;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.net.ssl.HttpsURLConnection;

/** Private on-device cache. Only refresh and download contact the pack host. */
public final class PackStore {
    private static final String HOST="https://raw.githubusercontent.com/stevenp-hash/GTOpen/codex/android-tournament-coach/android/packs/v1/";
    private static final String INDEX="index.tsv", ROOTS="roots.tsv";
    private static final int MAX_INDEX=128*1024, MAX_DOWNLOAD=32<<20, MAX_PAGE=4<<20, MAX_TOTAL=64<<20;
    private static final Pattern ID=Pattern.compile("[a-z0-9-]{1,80}");
    private static final Pattern ROW=Pattern.compile("("+ID+")\t([1-9][0-9]{0,8})\t([0-9a-f]{64})");
    private static final Pattern PAGE=Pattern.compile("([1-9][0-9]{0,3})-([345])-([0-9]|10)-([0-3])\\.tsv");
    private static final Pattern ROOT=Pattern.compile("([1-9][0-9]{0,3})\t([2-9TJQKAcdhs]{6})\t[1-9][0-9]{0,8}\t([0-9]{1,4})");
    static final class Item {
        final long size;
        final String hash;
        Item(long size,String hash) { this.size=size; this.hash=hash; }
    }
    public interface Assets { InputStream open(String name) throws IOException; }
    interface Source extends Assets {}
    private final Source source;
    private final Assets assets;
    private final Path dir;
    private final boolean compact;
    private Map<String,Item> index,embedded,bundles;

    public PackStore(File directory) { this(directory,PackStore::open); }
    public static PackStore withAssets(File directory,Assets assets) {
        return new PackStore(directory,PackStore::open,Objects.requireNonNull(assets));
    }
    public static PackStore withCompactAssets(File directory,Assets assets) {
        return new PackStore(directory,PackStore::open,Objects.requireNonNull(assets),true);
    }
    PackStore(File directory,Source source) { this(directory,source,null); }
    PackStore(File directory,Source source,Assets assets) { this(directory,source,assets,false); }
    PackStore(File directory,Source source,Assets assets,boolean compact) {
        dir=directory.toPath();
        this.source=source;
        this.assets=assets;
        this.compact=compact;
    }

    private static InputStream open(String name) throws IOException {
        HttpsURLConnection c=(HttpsURLConnection)new URL(HOST+name).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(12000);
        c.setReadTimeout(25000);
        c.setRequestProperty("Accept-Encoding","identity");
        try {
            if (c.getResponseCode()!=200) throw new IOException("Pack server returned HTTP "+c.getResponseCode());
            return new FilterInputStream(c.getInputStream()) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { c.disconnect(); }
                }
            };
        } catch (IOException e) { c.disconnect(); throw e; }
    }
    private static boolean valid(String id) { return id!=null && ID.matcher(id).matches(); }
    private Path file(String id) throws IOException {
        if (!valid(id)) throw new IOException("Invalid pack ID");
        return dir.resolve(id+".zip");
    }
    static Map<String,Item> parseIndex(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (InputStream in=stream) { copy(in,bytes,MAX_INDEX,null); }
        Map<String,Item> result=new HashMap<>();
        try (BufferedReader in=new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(bytes.toByteArray()),StandardCharsets.UTF_8.newDecoder()))) {
            for (String row;(row=in.readLine())!=null;) {
                Matcher m=ROW.matcher(row);
                if (!m.matches() || result.size()>=512) throw new IOException("Invalid pack index");
                long size=Long.parseLong(m.group(2));
                if (size>MAX_DOWNLOAD || result.put(m.group(1),new Item(size,m.group(3)))!=null)
                    throw new IOException("Invalid pack size or duplicate ID");
            }
        }
        if (result.isEmpty()) throw new IOException("Empty pack index");
        return result;
    }
    private synchronized Item lookup(String id) {
        if (!valid(id)) return null;
        if (index==null) {
            try { index=parseIndex(Files.newInputStream(dir.resolve(INDEX))); }
            catch (IOException e) { index=Collections.emptyMap(); }
        }
        return index.get(id);
    }
    private synchronized Item builtIn(String id) throws IOException {
        if (assets==null || !valid(id)) return null;
        if (embedded==null) embedded=parseIndex(assets.open(INDEX));
        return embedded.get(id);
    }
    // Compare updates using the original published hashes. The APK stores a
    // lossless re-encoding of each archive with its own independent digest.
    private synchronized Item compactItem(String id) throws IOException {
        if (bundles==null) {
            Map<String,Item> local=parseIndex(assets.open("compact.tsv"));
            if (!local.keySet().equals(embedded.keySet())) throw new IOException("Incomplete bundled pack index");
            bundles=local;
        }
        return bundles.get(id);
    }
    public boolean available(String id) { return lookup(id)!=null; }
    public boolean cached(String id) {
        return valid(id) && Files.isRegularFile(dir.resolve(id+".zip"),LinkOption.NOFOLLOW_LINKS);
    }
    public long bytes(String id) {
        Item item=lookup(id);
        if (item!=null) return item.size;
        if (cached(id)) return dir.resolve(id+".zip").toFile().length();
        try { item=builtIn(id); }
        catch (IOException e) { return 0; }
        return item!=null ? item.size : 0;
    }
    public void remove(String id) throws IOException { Files.deleteIfExists(file(id)); }

    private static void copy(InputStream in,OutputStream out,long limit,MessageDigest hash) throws IOException {
        byte[] buf=new byte[16384];
        for (int n;(n=in.read(buf))!=-1;) {
            limit-=n;
            if (limit<0) throw new IOException("Pack exceeds size limit");
            if (hash!=null) hash.update(buf,0,n);
            if (out!=null) out.write(buf,0,n);
        }
    }
    static MessageDigest digest() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256 unavailable",e); }
    }
    static String hex(MessageDigest digest) {
        StringBuilder hex=new StringBuilder();
        for (byte b:digest.digest()) hex.append(Character.forDigit((b&255)>>4,16)).append(Character.forDigit(b&15,16));
        return hex.toString();
    }
    static boolean matches(Path path,Item item) throws IOException {
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)!=item.size) return false;
        MessageDigest hash=digest();
        try (InputStream in=Files.newInputStream(path)) { copy(in,null,item.size,hash); }
        return item.hash.equals(hex(hash));
    }
    /** Compare only against the last explicit refresh. This never opens a network connection. */
    public boolean hasUpdate(String id) throws IOException {
        Item latest=lookup(id);
        if (latest==null) return false;
        if (cached(id)) return !matches(file(id),latest);
        Item local=builtIn(id);
        return local==null || !local.hash.equals(latest.hash);
    }
    public void refresh() throws IOException {
        Files.createDirectories(dir);
        Path temp=Files.createTempFile(dir,"index-",".part");
        try {
            try (InputStream in=source.open(INDEX); OutputStream out=Files.newOutputStream(temp)) {
                copy(in,out,MAX_INDEX,null);
            }
            Map<String,Item> next=parseIndex(Files.newInputStream(temp));
            synchronized (this) {
                Files.move(temp,dir.resolve(INDEX),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                index=next;
            }
        } finally { Files.deleteIfExists(temp); }
    }
    public void download(String id) throws IOException {
        Item item=lookup(id);
        if (item==null) throw new IOException("Pack is unavailable");
        if (assets!=null) {
            if (!hasUpdate(id)) return;
            Item local=builtIn(id);
            if (local!=null && local.hash.equals(item.hash)) {
                bundledFile(id,local);
                remove(id);
                return;
            }
        }
        install(source,item,file(id));
    }
    private void install(Assets from,Item item,Path target) throws IOException {
        MessageDigest digest=digest();
        Files.createDirectories(dir);
        Path temp=Files.createTempFile(dir,"pack-",".part");
        try {
            try (InputStream in=from.open(item.hash+".zip"); OutputStream out=Files.newOutputStream(temp)) {
                copy(in,out,item.size,digest);
            }
            if (Files.size(temp)!=item.size || !item.hash.equals(hex(digest))) throw new IOException("Pack verification failed");
            validate(temp);
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
    // The first use of each bundled pack creates a private, seekable copy. Its
    // digest comes from this APK and may change when a new APK is installed.
    private Path bundledFile(String id,Item item) throws IOException {
        if (compact) item=compactItem(id);
        Path path=dir.resolve(id+".bundled");
        if (!matches(path,item)) install(assets,item,path);
        return path;
    }

    // ZIP entries are bounded, read in memory and never extracted to disk.
    private static byte[] data(ZipFile zip,ZipEntry entry) throws IOException {
        if (entry==null || entry.getSize()<=0 || entry.getSize()>MAX_PAGE)
            throw new IOException("Missing or oversized pack table");
        byte[] bytes=new byte[(int)entry.getSize()];
        try (DataInputStream in=new DataInputStream(zip.getInputStream(entry))) {
            in.readFully(bytes);
            if (in.read()!=-1) throw new IOException("Invalid table length");
        }
        CRC32 crc=new CRC32();
        crc.update(bytes);
        if (crc.getValue()!=entry.getCrc()) throw new IOException("Corrupt table");
        if (!ROOTS.equals(entry.getName()) && TextureCodec.encoded(bytes)) bytes=TextureCodec.decode(bytes);
        int length=0,rows=0;
        for (byte c:bytes) {
            if (c=='\n') { length=0; rows++; }
            if (++length>16384 || rows>8192) throw new IOException("Invalid table dimensions");
        }
        return bytes;
    }
    private static Matcher page(String name) throws IOException {
        Matcher m=PAGE.matcher(name==null ? "" : name);
        if (!m.matches()) throw new IOException("Invalid table name");
        int n=Integer.parseInt(m.group(2)),line=Integer.parseInt(m.group(3)),role=Integer.parseInt(m.group(4));
        for (int l:TextureBook.lines(n)) if (l==line)
            for (int r:TextureBook.decisions(n,line)) if (r==role) return m;
        throw new IOException("Unknown decision");
    }
    private static int[] board(String s,int n) throws IOException {
        if (s.length()!=n*2) throw new IOException("Invalid board length");
        int[] cards=new int[2+n];
        long seen=0;
        for (int i=0;i<s.length();i+=2) {
            int r=Cards.RANK.indexOf(s.charAt(i)), u=Cards.SUIT.indexOf(s.charAt(i+1));
            if (r<0 || u<0) throw new IOException("Invalid board card");
            cards[2+i/2]=4*r+u;
            seen|=1L<<(4*r+u);
        }
        if (Long.bitCount(seen)!=n) throw new IOException("Duplicate board card");
        return cards;
    }
    private static TextureBook table(byte[] data,int n,Set<String> flops) throws IOException {
        TextureBook book=new TextureBook(new ByteArrayInputStream(data));
        for (TextureBook.Group group:book.groups()) {
            for (TextureBook.Mix mix:group.mixes.values()) {
                int[] cards=board(mix.example,n);
                if (mix==group.range() && (!Texture.key(cards).equals(group.texture)
                        || !Texture.change(cards).equals(group.change))) throw new IOException("Incorrect board label");
                if (mix.boards>group.range().boards || (flops!=null && !flops.contains(mix.example.substring(0,6))))
                    throw new IOException("Invalid table sample");
            }
        }
        return book;
    }
    static void validate(Path path) throws IOException {
        try (ZipFile zip=new ZipFile(path.toFile())) {
            if (zip.size()<2 || zip.size()>64) throw new IOException("Invalid number of pack tables");
            byte[] roots=data(zip,zip.getEntry(ROOTS));
            Set<String> flops=new HashSet<>(), names=new HashSet<>();
            String depth=null;
            try (BufferedReader in=new BufferedReader(new InputStreamReader(new ByteArrayInputStream(roots),StandardCharsets.UTF_8))) {
                for (String row;(row=in.readLine())!=null;) {
                    Matcher m=ROOT.matcher(row);
                    if (!m.matches() || !flops.add(m.group(2)) || Integer.parseInt(m.group(3))>1000)
                        throw new IOException("Invalid root solves");
                    board(m.group(2),3);
                    if (depth==null) depth=m.group(1);
                    if (!depth.equals(m.group(1))) throw new IOException("Mixed pack depths");
                }
            }
            long total=roots.length;
            for (Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();) {
                ZipEntry entry=it.nextElement();
                String name=entry.getName();
                if (!names.add(name)) throw new IOException("Duplicate pack table");
                if (ROOTS.equals(name)) continue;
                Matcher m=page(name);
                byte[] bytes=data(zip,entry);
                total+=bytes.length;
                if (total>MAX_TOTAL || !m.group(1).equals(depth)) throw new IOException("Invalid pack size or depth");
                table(bytes,Integer.parseInt(m.group(2)),flops);
            }
        } catch (IllegalArgumentException e) { throw new IOException("Invalid pack archive",e); }
    }
    private static TextureBook readPage(Path path,String page,int n) throws IOException {
        try (ZipFile zip=new ZipFile(path.toFile())) {
            return table(data(zip,zip.getEntry(page)),n,null);
        } catch (IllegalArgumentException e) { throw new IOException("Invalid pack archive",e); }
    }
    public TextureBook read(String id,String page) throws IOException {
        int n=Integer.parseInt(page(page).group(2));
        if (cached(id)) {
            try { return readPage(file(id),page,n); }
            catch (IOException e) {
                if (builtIn(id)==null) throw e;
            }
        }
        Item item=builtIn(id);
        if (item==null) throw new IOException("Pack is not installed");
        return readPage(bundledFile(id,item),page,n);
    }
}
