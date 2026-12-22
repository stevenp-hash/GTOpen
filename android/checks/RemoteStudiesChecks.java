package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Offline transport checks. Pass a local private catalogue directory to main for an additional full audit. */
final class RemoteStudiesChecks {
    private static final String INDEX="index.tsv";
    private static final Scenario BTN=new Scenario(6,8,20,false);
    private static final Scenario LATE=new Scenario(5,8,20,false);
    private static final Scenario THREE=new Scenario(6,8,20,true);
    private static final String BUTTON=RemoteStudies.key(BTN,3,0,2);
    private static final int[] HERO=cards("Ad Qh As 7h 2d");
    private static int[] cards(String text) {
        return Arrays.stream(text.split(" ")).mapToInt(Cards::parse).toArray();
    }
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }
    private interface Task { void run() throws IOException; }
    private static void reject(Task task) {
        try { task.run(); throw new AssertionError("Expected invalid online data to be rejected"); }
        catch (IOException expected) { /* expected */ }
    }
    private static String name(Map<String,PackStore.Item> index,String key) {
        return index.get(key).hash+".gtz";
    }

    private static Map<String,byte[]> fixture() throws IOException {
        Map<String,byte[]> files=new HashMap<>();
        StringBuilder rows=new StringBuilder();
        int probability=230;
        for (Scenario game:new Scenario[]{BTN,LATE,THREE}) {
            String key=RemoteStudies.key(game,3,0,2);
            String row="Ace-high · Rainbow · Dry\t\t135\t*\t360\t1\tAs7h2d\tTop pair\t"+probability+"\t1\tAs7h2d\n";
            probability+=200;
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try (GZIPOutputStream zip=new GZIPOutputStream(out)) {
                zip.write((key+"\n").getBytes(StandardCharsets.US_ASCII));
                zip.write(TextureCodec.encode(row.getBytes(StandardCharsets.UTF_8)));
            }
            byte[] page=out.toByteArray();
            var digest=PackStore.digest();
            digest.update(page);
            String hash=PackStore.hex(digest);
            files.put(hash+".gtz",page);
            rows.append(key).append('\t').append(page.length).append('\t').append(hash).append('\n');
        }
        files.put(INDEX,rows.toString().getBytes(StandardCharsets.US_ASCII));
        return files;
    }
    private static void audit(Path data) throws IOException {
        var index=RemoteStudies.parse(Files.readAllBytes(data.resolve(INDEX)));
        Set<String> reachable=new HashSet<>(), models=new HashSet<>();
        for (int depth:Scenario.DEPTHS) for (int a=0;a<Scenario.BB;a++) for (int b=a+1;b<=Scenario.BB;b++)
            for (boolean three:new boolean[]{false,true}) {
                Scenario game=new Scenario(a,b,depth,three);
                for (int street=3;street<=5;street++) for (int line:game.lines(street))
                    for (int role:TextureBook.decisions(street,line))
                        reachable.add(RemoteStudies.key(game,street,line,role));
            }
        for (var entry:index.entrySet()) {
            PackStore.Item item=entry.getValue();
            String key=entry.getKey();
            check(reachable.contains(key),"Unknown study "+key);
            models.add(key.substring(0,key.indexOf('/')));
            RemoteStudies.decode(key,item,Files.readAllBytes(data.resolve(item.hash+".gtz")));
        }
        for (String key:reachable) if (models.contains(key.substring(0,key.indexOf('/'))))
            check(index.containsKey(key),"Incomplete model, missing "+key);
        System.out.printf("Verified %d private study models and %d/%d reachable pages%n",
                models.size(),index.size(),reachable.size());
    }

    static void run() throws IOException {
        Path dir=Files.createTempDirectory("studies-");
        try {
            Map<String,byte[]> data=fixture();
            byte[] manifest=data.get(INDEX);
            Map<String,PackStore.Item> index=RemoteStudies.parse(manifest);
            List<String> requested=new ArrayList<>();
            PackStore.Assets host=path->{
                check(path.equals("online/index.tsv") || path.matches("online/[0-9a-f]{64}\\.gtz"),
                        "unexpected study route "+path);
                String file=path.substring("online/".length());
                requested.add(file);
                if (!data.containsKey(file)) throw new FileNotFoundException(file);
                return new ByteArrayInputStream(data.get(file));
            };
            String late=RemoteStudies.key(LATE,3,0,2), three=RemoteStudies.key(THREE,3,0,2);
            check(BTN.id.equals(LATE.id) && !late.equals(BUTTON),"dedicated button profile");
            check(!three.equals(late) && !three.equals(BUTTON),"three-bet model");
            check(!RemoteStudies.key(BTN,4,0,2).equals(RemoteStudies.key(BTN,4,1,2)),"previous bets");
            check(!RemoteStudies.key(BTN,4,0,2).equals(RemoteStudies.key(BTN,4,0,3)),"facing bet");
            check(!RemoteStudies.key(BTN,3,0,2).equals(RemoteStudies.key(BTN,4,0,2)),"street");
            check(!RemoteStudies.key(BTN,3,0,2).equals(RemoteStudies.key(new Scenario(6,8,12,false),3,0,2)),"depth");
            String buttonFile=name(index,BUTTON);
            long budget=manifest.length+index.get(BUTTON).size+Math.max(index.get(late).size,index.get(three).size);
            RemoteStudies studies=new RemoteStudies(dir.toFile(),host,budget);
            check(studies.find(BTN,0,2,cards("Ah As"))==null,"preflop");
            check(studies.find(BTN,1,2,HERO)==null,"illegal action line");
            check(studies.find(BTN,0,2,cards("As Qh As 7h 2d"))==null,"duplicate card");
            check(requested.isEmpty(),"invalid inputs must not access the network");
            var hit=studies.find(BTN,0,2,HERO);
            check(!hit.cached && hit.group!=null && hit.group.mixes.containsKey("Top pair"),"downloaded texture");
            check(requested.equals(List.of(INDEX,buttonFile)),"one table per lookup");
            check(studies.browse(BTN,3,0,2).find(HERO)!=null && requested.size()==2,"browse cached decision");
            check(studies.browse(BTN,3,1,2)==null && requested.size()==2,"skip invalid browser lines");
            var alternate=studies.find(BTN,0,2,cards("As Tc Ac 9h 3d"));
            check(alternate.cached && alternate.group.label().equals(hit.group.label()),"match by texture");
            check(studies.find(BTN,0,2,cards("5h 6s 2h 2d 2s")).group==null,"unsupported board");
            check(requested.size()==2,"cached table required another request");
            check(studies.find(LATE,0,2,HERO).group.mixes.get("Top pair").permille==430,"wrong late model");
            check(requested.get(2).equals(name(index,late)),"late opener never reuses button table");
            Files.setLastModifiedTime(dir.resolve(name(index,late)),FileTime.fromMillis(1000));
            studies.find(BTN,0,2,HERO);
            check(studies.find(THREE,0,2,HERO).group.mixes.get("Top pair").permille==630,"wrong three-bet model");
            check(Files.exists(dir.resolve(buttonFile)) && !Files.exists(dir.resolve(name(index,late))),
                    "evict least recently used table");
            try (var files=Files.list(dir)) {
                check(files.mapToLong(path->path.toFile().length()).sum()<=budget,"bounded local storage");
            }
            PackStore.Assets offline=file->{ throw new IOException("offline"); };
            Files.setLastModifiedTime(dir.resolve(INDEX),FileTime.fromMillis(1000));
            check(new RemoteStudies(dir.toFile(),offline).find(BTN,0,2,HERO).cached,"offline startup");
            Files.write(dir.resolve(buttonFile),new byte[]{1,2,3});
            check(!studies.find(BTN,0,2,HERO).cached,"repair bad cache from verified source");
            byte[] packed=data.get(buttonFile).clone();
            reject(()->RemoteStudies.decode(late,index.get(BUTTON),packed));
            packed[packed.length-1]^=1;
            reject(()->RemoteStudies.decode(BUTTON,index.get(BUTTON),packed));
            reject(()->RemoteStudies.parse("bad row".getBytes(StandardCharsets.US_ASCII)));
            reject(()->RemoteStudies.parse(new byte[512*1024+1]));
            check(!Files.exists(dir.resolve("incoming.part")),"no incomplete cache entries");
            System.out.println("Verified private study routes, model separation, local matching and cache eviction");
        } finally {
            try (var files=Files.list(dir)) {
                for (Path path:files.toList()) Files.deleteIfExists(path);
            }
            Files.deleteIfExists(dir);
        }
    }
    public static void main(String[] args) throws IOException {
        run();
        for (String dir:args) audit(Path.of(dir));
    }
}
