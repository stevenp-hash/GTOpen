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
    private static final class Item {
        final long size;
        final String hash;
        Item(long size,String hash) { this.size=size; this.hash=hash; }
    }
    interface Source { InputStream open(String name) throws IOException; }
    private final Source source;
    private final Path dir;
    private Map<String,Item> index;

    public PackStore(File directory) { this(directory,PackStore::open); }
    PackStore(File directory,Source source) { dir=directory.toPath(); this.source=source; }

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
    private static Map<String,Item> parseIndex(Path path) throws IOException {
        if (Files.size(path)>MAX_INDEX) throw new IOException("Pack index too large");
        Map<String,Item> result=new HashMap<>();
        try (BufferedReader in=Files.newBufferedReader(path,StandardCharsets.UTF_8)) {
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
            try { index=parseIndex(dir.resolve(INDEX)); }
            catch (IOException e) { index=Collections.emptyMap(); }
        }
        return index.get(id);
    }
    public boolean available(String id) { return lookup(id)!=null; }
    public boolean cached(String id) {
        return valid(id) && Files.isRegularFile(dir.resolve(id+".zip"),LinkOption.NOFOLLOW_LINKS);
    }
    public long bytes(String id) {
        Item item=lookup(id);
        if (item!=null) return item.size;
        return cached(id) ? dir.resolve(id+".zip").toFile().length() : 0;
    }
    public void remove(String id) throws IOException { Files.deleteIfExists(file(id)); }

    private void fetch(String name,Path temp,long limit,MessageDigest hash) throws IOException {
        try (InputStream in=source.open(name); OutputStream out=Files.newOutputStream(temp)) {
            byte[] buf=new byte[16384];
            for (int n;(n=in.read(buf))!=-1;) {
                limit-=n;
                if (limit<0) throw new IOException("Download exceeds size limit");
                if (hash!=null) hash.update(buf,0,n);
                out.write(buf,0,n);
            }
        }
    }
    public void refresh() throws IOException {
        Files.createDirectories(dir);
        Path temp=Files.createTempFile(dir,"index-",".part");
        try {
            fetch(INDEX,temp,MAX_INDEX,null);
            Map<String,Item> next=parseIndex(temp);
            synchronized (this) {
                Files.move(temp,dir.resolve(INDEX),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                index=next;
            }
        } finally { Files.deleteIfExists(temp); }
    }
    public void download(String id) throws IOException {
        Item item=lookup(id);
        if (item==null) throw new IOException("Pack is unavailable");
        MessageDigest digest;
        try { digest=MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256 unavailable",e); }
        Files.createDirectories(dir);
        Path temp=Files.createTempFile(dir,"pack-",".part");
        try {
            fetch(item.hash+".zip",temp,item.size,digest);
            StringBuilder hex=new StringBuilder();
            for (byte b:digest.digest()) hex.append(Character.forDigit((b&255)>>4,16)).append(Character.forDigit(b&15,16));
            if (Files.size(temp)!=item.size || !item.hash.contentEquals(hex)) throw new IOException("Pack verification failed");
            validate(temp);
            Files.move(temp,file(id),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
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
    private static void validate(Path path) throws IOException {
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
                total+=entry.getSize();
                if (total>MAX_TOTAL || !m.group(1).equals(depth)) throw new IOException("Invalid pack size or depth");
                table(data(zip,entry),Integer.parseInt(m.group(2)),flops);
            }
        } catch (IllegalArgumentException e) { throw new IOException("Invalid pack archive",e); }
    }
    public TextureBook read(String id,String page) throws IOException {
        int n=Integer.parseInt(page(page).group(2));
        if (!cached(id)) throw new IOException("Pack is not installed");
        try (ZipFile zip=new ZipFile(file(id).toFile())) {
            return table(data(zip,zip.getEntry(page)),n,null);
        } catch (IllegalArgumentException e) { throw new IOException("Invalid pack archive",e); }
    }
}
