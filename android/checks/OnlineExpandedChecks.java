package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Synthetic private transport. Tests never contact a host or use credentials. */
final class OnlineExpandedChecks {
    private static final String INDEX="expanded/index.tsv", TITLE="20 BB · BTN opens, BB calls";
    private static final String FIRST="1\t"+TITLE+"\t3\tAce-high · Rainbow · Dry\tAs7h2d\t3\t0.654";
    private static final String SECOND="2\t"+TITLE+"\t4\tOvercard\t9d6c3sAh\t2\t0.01";
    private static final String BODY="BB\tStart\t5.90\tCheck|Bet 33%|Bet 75%\t*\t700|250|50\n"+
            "BB\tStart\t5.90\tCheck|Bet 33%|Bet 75%\tTop pair\t310|190|500\n";
    private interface Action { void run() throws IOException; }
    private static void fail(Action action) {
        try { action.run(); throw new AssertionError("Accepted bad private study data"); }
        catch (IOException expected) { /* expected */ }
    }
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Online study check failed");
    }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static byte[] gzip(String text) throws IOException {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try (GZIPOutputStream out=new GZIPOutputStream(data)) { out.write(bytes(text)); }
        return data.toByteArray();
    }
    private static final class Site implements PackStore.Assets {
        final Map<String,byte[]> files=new HashMap<>();
        final List<String> calls=new ArrayList<>();
        String put(byte[] data) throws IOException {
            var hash=PackStore.digest();
            hash.update(data);
            String name=PackStore.hex(hash);
            files.put("expanded/"+name+".gtx",data);
            return data.length+"\t"+name;
        }
        void catalogue(String manifest,int count) throws IOException {
            files.put(INDEX,bytes(TITLE+"\t"+count+"\t"+put(gzip(manifest))+"\n"));
        }
        @Override public InputStream open(String path) throws IOException {
            check(path.equals(INDEX) || path.matches("expanded/[0-9a-f]{64}\\.gtx"));
            calls.add(path);
            if (!files.containsKey(path)) throw new FileNotFoundException(path);
            return new ByteArrayInputStream(files.get(path));
        }
    }
    private static String path(String ref) { return "expanded/"+ref.split("\t")[1]+".gtx"; }
    private static void rejectPage(byte[] zip) throws IOException {
        Site site=new Site();
        site.catalogue(FIRST+"\t"+site.put(zip)+"\n",1);
        OnlineExpanded client=new OnlineExpanded(new File("."),site);
        try (ExpandedBook book=client.open(client.catalogue().get(0))) {
            fail(()->book.read(book.models.get(0).pages(3).get(0)));
        }
    }
    static void run() throws Exception {
        Site site=new Site();
        String ref=site.put(gzip(FIRST+"\n"+BODY)), other=site.put(gzip(SECOND+"\n"+BODY));
        String manifest=FIRST+"\t"+ref+"\n"+SECOND+"\t"+other+"\n";
        site.catalogue(manifest,2);
        OnlineExpanded client=new OnlineExpanded(new File("."),site);
        check(site.calls.isEmpty());
        OnlineExpanded.Study study=client.catalogue().get(0);
        check(study.title.equals(TITLE) && study.pages==2 && site.calls.equals(List.of(INDEX)));
        try (ExpandedBook book=client.open(study)) {
            check(site.calls.size()==2 && book.pages==2 && book.models.size()==1);
            check(!site.calls.contains(path(ref)) && !site.calls.contains(path(other)));
            ExpandedBook.Page first=book.models.get(0).pages(3).get(0);
            ExpandedBook.Page second=book.models.get(0).pages(4).get(0);
            var result=book.read(first).seats.get("BB").get("Start");
            check(result.mixes.get("Top pair")[2]==500 && result.mixes.get("*")[1]==250);
            check(site.calls.size()==3 && site.calls.get(2).equals(path(ref)));
            book.read(first);
            check(site.calls.size()==3);
            OnlineExpanded fresh=new OnlineExpanded(new File("."),site);
            fail(()->fresh.open(study));
            byte[] data=site.files.remove(path(other));
            fail(()->book.read(second));
            site.files.put(path(other),Arrays.copyOf(data,data.length-1));
            fail(()->book.read(second));
            site.files.put(path(other),Arrays.copyOf(data,data.length+1));
            fail(()->book.read(second));
            byte[] corrupt=data.clone();
            corrupt[10]^=1;
            site.files.put(path(other),corrupt);
            fail(()->book.read(second));
            site.files.put(path(other),data);
            check(book.read(second).seats.containsKey("BB"));
            int before=site.calls.size();
            try (ExpandedBook reopened=client.open(study)) {
                fail(()->reopened.read(first));
                reopened.read(reopened.models.get(0).pages(4).get(0));
                check(site.calls.size()==before);
            }
        }
        rejectPage(gzip(SECOND+"\n"+BODY));
        rejectPage(gzip(FIRST+"\n"+BODY.replace("700","701")));
        rejectPage(gzip(FIRST+"\n"+BODY.replace("*","High card")));
        rejectPage(bytes("invalid gzip"));
        ByteArrayOutputStream large=new ByteArrayOutputStream();
        try (GZIPOutputStream zip=new GZIPOutputStream(large)) {
            zip.write(bytes(FIRST+"\n"));
            byte[] block=new byte[8192];
            for (int i=0;i<=1024;i++) zip.write(block);
        }
        rejectPage(large.toByteArray());
        for (String invalid:new String[]{manifest.replace(TITLE,"Another study"),manifest.replace("As7h2d","AsAs2d"),
                manifest.replace("0.654","1.01"),manifest.replace(SECOND,FIRST),manifest.replace(ref,"0\t../bad")}) {
            site.catalogue(invalid,2);
            fail(()->client.open(client.catalogue().get(0)));
        }
        site.catalogue(manifest,3);
        fail(()->client.open(client.catalogue().get(0)));
        for (String bad:new String[]{"",TITLE+"\t1\t17\t../file",TITLE+"\t0\t"+ref,
                TITLE+"\t1\t"+ref+"\n"+TITLE+"\t2\t"+other}) {
            site.files.put(INDEX,bytes(bad));
            fail(client::catalogue);
        }
        site.files.put(INDEX,new byte[(1<<20)+1]);
        fail(client::catalogue);
        System.out.println("Private catalogue, one-page loading, per-session cache, integrity, retry and limits passed");
    }
    public static void main(String[] args) throws Exception {
        run();
        for (String dir:args) {
            Path root=Path.of(dir);
            OnlineExpanded client=new OnlineExpanded(root.toFile(),name->Files.newInputStream(root.resolve(name)));
            List<OnlineExpanded.Study> studies=client.catalogue();
            int pages=0;
            for (OnlineExpanded.Study study:studies) try (ExpandedBook book=client.open(study)) {
                for (int n=3;n<=5;n++) for (ExpandedBook.Page p:book.models.get(0).pages(n)) {
                    book.read(p);
                    pages++;
                }
            }
            System.out.println("Verified "+studies.size()+" private studies and "+pages+" individual pages");
        }
    }
}
