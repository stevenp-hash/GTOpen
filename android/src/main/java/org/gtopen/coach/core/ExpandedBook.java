package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

/** An indexed, private ZIP or a single study with lazily fetched decision pages. */
public final class ExpandedBook implements Closeable {
    private static final String INDEX="index.tsv", SAVED="expanded-study.zip";
    private static final int MAX_ARCHIVE=512<<20, MAX_PAGES=150000, MAX_INDEX=64<<20, MAX_PAGE=8<<20;
    private static final Pattern DECIMAL=Pattern.compile("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    public interface Source { InputStream open() throws IOException; }
    public interface Progress { void checked(int count,int total); }

    public static final class Page {
        public final int id, street, count;
        public final String texture, board;
        public final double gap;
        private Page(String[] f,String texture) throws IOException {
            id=integer(f[0],1,Integer.MAX_VALUE);
            street=integer(f[2],3,5);
            this.texture=texture;
            check(f[4].length()==street*2);
            StringBuilder display=new StringBuilder();
            long seen=0;
            for (int i=0;i<street;i++) {
                int card=Cards.parse(f[4].substring(i*2,i*2+2));
                check((seen&(1L<<card))==0);
                seen|=1L<<card;
                if (i>0) display.append(' ');
                display.append(Cards.display(card));
            }
            board=display.toString();
            count=integer(f[5],1,Integer.MAX_VALUE);
            gap=decimal(f[6]);
            check(gap<=1);
        }
    }
    public static final class Model {
        public final String title;
        private final Map<Integer,List<Page>> streets=new TreeMap<>();
        private Model(String title) { this.title=title; }
        public List<Page> pages(int n) {
            return streets.containsKey(n) ? Collections.unmodifiableList(streets.get(n)) : Collections.emptyList();
        }
    }
    public static final class Decision {
        public final String actor, history;
        public final double pot;
        public final String[] actions;
        public final Map<String,int[]> mixes=new LinkedHashMap<>();
        private final String labels;
        private Decision(String[] f) throws IOException {
            actor=label(f[0],32);
            history=label(f[1],512);
            pot=decimal(f[2]);
            check(pot>0 && pot<=1_000_000);
            labels=f[3];
            actions=labels.split("\\|",-1);
            check(actions.length>=1 && actions.length<=16);
            Set<String> distinct=new HashSet<>();
            for (String a:actions) check(distinct.add(label(a,64)));
        }
        private void add(String[] f) throws IOException {
            check(f[3].equals(labels) && decimal(f[2])==pot && mixes.size()<2048);
            String[] values=f[5].split("\\|",-1);
            check(values.length==actions.length);
            int[] mix=new int[values.length];
            int sum=0;
            for (int i=0;i<values.length;i++) sum+=mix[i]=integer(values[i],0,1000);
            check(sum==1000 && mixes.put(label(f[4],128),mix)==null);
        }
    }
    public static final class Decisions {
        public final Map<String,Map<String,Decision>> seats=new LinkedHashMap<>();
        private void add(String[] f) throws IOException {
            check(f.length==6);
            Map<String,Decision> lines=seats.computeIfAbsent(f[0],k->new LinkedHashMap<>());
            check(seats.size()<=9);
            Decision d=lines.get(f[1]);
            if (d==null) {
                check(lines.size()<2048);
                d=new Decision(f);
                lines.put(d.history,d);
            }
            d.add(f);
        }
    }

    private final ZipFile zip;
    private final Path example;
    interface Fetch { byte[] page(Page page) throws IOException; }
    private Fetch fetch;
    public final boolean imported;
    public final List<Model> models;
    public final int pages;

    static Page onlinePage(String[] f) throws IOException {
        try { return new Page(f,label(f[3],256)); }
        catch (IllegalArgumentException e) { throw new IOException("Invalid study board",e); }
    }
    ExpandedBook(String title,List<Page> entries,Fetch fetch) throws IOException {
        this.fetch=fetch;
        zip=null; example=null; imported=false;
        pages=entries.size();
        check(pages>0 && pages<=MAX_PAGES);
        Model model=new Model(label(title,320));
        Set<Integer> ids=new HashSet<>();
        Set<String> labels=new HashSet<>();
        for (Page p:entries) {
            check(ids.add(p.id) && labels.add(p.street+"\t"+p.texture));
            model.streets.computeIfAbsent(p.street,k->new ArrayList<>()).add(p);
        }
        models=Collections.singletonList(model);
    }
    static void validate(Path archive) throws IOException {
        try (ExpandedBook checked=new ExpandedBook(archive,false,(i,n)->{})) { check(checked.pages>0); }
    }
    private ExpandedBook(Path path,boolean bundled,Progress validation) throws IOException {
        check(Files.size(path)>0 && Files.size(path)<=MAX_ARCHIVE);
        example=bundled ? path : null;
        imported=!bundled;
        zip=new ZipFile(path.toFile());
        try {
            pages=zip.size()-1;
            check(pages>0 && pages<=MAX_PAGES);
            Set<Integer> missing=new HashSet<>();
            boolean index=false;
            long size=0;
            for (Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();) {
                ZipEntry entry=it.nextElement();
                String name=entry.getName();
                boolean isIndex=INDEX.equals(name);
                check(!entry.isDirectory() && entry.getSize()>0 && entry.getSize()<=(isIndex?MAX_INDEX:MAX_PAGE));
                size+=entry.getSize();
                check(size<=12L<<30);
                if (isIndex) {
                    check(!index);
                    index=true;
                } else {
                    check(name.endsWith(".tsv") && name.length()<=14);
                    check(missing.add(integer(name.substring(0,name.length()-4),1,Integer.MAX_VALUE)));
                }
            }
            check(index);
            Map<String,Model> byName=new LinkedHashMap<>();
            Map<String,String> textures=new HashMap<>();
            rows(INDEX,MAX_PAGES,f->{
                check(f.length==7);
                String texture=label(f[3],256);
                Page page=new Page(f,textures.computeIfAbsent(texture,k->k));
                check(missing.remove(page.id));
                Model model=byName.computeIfAbsent(label(f[1],320),Model::new);
                model.streets.computeIfAbsent(page.street,k->new ArrayList<>()).add(page);
            });
            check(missing.isEmpty());
            models=Collections.unmodifiableList(new ArrayList<>(byName.values()));
            int done=0;
            for (Model model:models) for (List<Page> street:model.streets.values()) {
                Set<String> seen=new HashSet<>();
                for (Page page:street) {
                    check(seen.add(page.texture));
                    if (validation!=null) {
                        read(page);
                        done++;
                        if (done==pages || done%Math.max(1,pages/100)==0) validation.checked(done,pages);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            zip.close();
            throw new IOException("Invalid strategy archive",e);
        }
    }

    private static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid strategy data");
    }
    static String label(String s,int max) throws IOException {
        check(!s.trim().isEmpty() && s.length()<=max);
        for (int i=0;i<s.length();i++) check(!Character.isISOControl(s.charAt(i)));
        return s;
    }
    static int integer(String s,int min,int max) throws IOException {
        check(!s.isEmpty() && s.length()<=10 && (s.length()==1 || s.charAt(0)!='0'));
        long value=0;
        for (int i=0;i<s.length();i++) {
            int digit=s.charAt(i)-'0';
            check(digit>=0 && digit<=9);
            value=value*10+digit;
        }
        check(value>=min && value<=max);
        return (int)value;
    }
    private static double decimal(String s) throws IOException {
        check(s.length()<=32 && DECIMAL.matcher(s).matches());
        double v=Double.parseDouble(s);
        check(Double.isFinite(v));
        return v;
    }

    interface Row { void accept(String[] fields) throws IOException; }
    private void rows(String name,int maxRows,Row sink) throws IOException {
        ZipEntry entry=zip.getEntry(name);
        check(entry!=null);
        rows(zip.getInputStream(entry),entry.getSize(),entry.getCrc(),maxRows,sink);
    }
    static void rows(byte[] data,int maxRows,Row sink) throws IOException {
        rows(new ByteArrayInputStream(data),data.length,-1,maxRows,sink);
    }
    private static void rows(InputStream stream,long size,long expected,int maxRows,Row sink) throws IOException {
        CRC32 crc=new CRC32();
        // Validate actual inflated bytes and bound each line before decoding strings.
        try (InputStream raw=stream;
             InputStream bounded=new FilterInputStream(raw) {
                 long left=size;
                 int width;
                 @Override public int read(byte[] data,int offset,int length) throws IOException {
                     int n=super.read(data,offset,length);
                     if (n<0) { check(left==0); return -1; }
                     check((left-=n)>=0);
                     crc.update(data,offset,n);
                     for (int i=offset;i<offset+n;i++) {
                         if (data[i]=='\n') width=0;
                         else check(++width<=4096);
                     }
                     return n;
                 }
             };
             BufferedReader in=new BufferedReader(new InputStreamReader(bounded,StandardCharsets.UTF_8.newDecoder()))) {
            int count=0;
            for (String row;(row=in.readLine())!=null;) {
                check(++count<=maxRows);
                sink.accept(row.split("\t",-1));
            }
            check(count>0 && (expected==-1 || crc.getValue()==expected));
        }
    }
    public Decisions read(Page page) throws IOException {
        Decisions data=new Decisions();
        if (zip!=null) rows(page.id+".tsv",100000,data::add);
        else {
            if (fetch==null) throw new IOException("Study closed");
            byte[] bytes=fetch.page(page);
            check(bytes.length<=MAX_PAGE);
            rows(bytes,100000,data::add);
        }
        for (Map<String,Decision> seat:data.seats.values())
            for (Decision d:seat.values()) check(d.mixes.containsKey("*"));
        return data;
    }

    private static Path copy(Path directory,InputStream source) throws IOException {
        if (source==null) throw new IOException("Cannot open strategy archive");
        Files.createDirectories(directory);
        Path temp=Files.createTempFile(directory,"expanded-",".part");
        try (InputStream in=new BufferedInputStream(source);
             OutputStream out=new BufferedOutputStream(Files.newOutputStream(temp))) {
            byte[] buffer=new byte[65536];
            int left=MAX_ARCHIVE;
            for (int n;(n=in.read(buffer))!=-1;) {
                check((left-=n)>=0);
                out.write(buffer,0,n);
            }
        } catch (IOException|RuntimeException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
        return temp;
    }
    /** Validate all pages once before replacing the last good private file. */
    public static ExpandedBook install(File directory,InputStream source,Progress progress) throws IOException {
        Path dir=directory.toPath();
        Path temp=copy(dir,source);
        try {
            try (ExpandedBook checked=new ExpandedBook(temp,false,Objects.requireNonNull(progress))) {
                check(checked.pages>0);
            }
            Path saved=dir.resolve(SAVED);
            Files.move(temp,saved,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return new ExpandedBook(saved,false,null);
        } finally { Files.deleteIfExists(temp); }
    }
    public static ExpandedBook open(File directory,Source bundled) throws IOException {
        Path dir=directory.toPath(), saved=dir.resolve(SAVED);
        if (Files.isRegularFile(saved,LinkOption.NOFOLLOW_LINKS)) {
            try { return new ExpandedBook(saved,false,null); }
            catch (IOException|IllegalArgumentException e) { /* damaged local copy, use the included examples */ }
        }
        Path temp=copy(dir,bundled.open());
        try { return new ExpandedBook(temp,true,null); }
        catch (IOException|RuntimeException e) { Files.deleteIfExists(temp); throw e; }
    }
    @Override public void close() throws IOException {
        fetch=null;
        try { if (zip!=null) zip.close(); }
        finally { if (example!=null) Files.deleteIfExists(example); }
    }
}
