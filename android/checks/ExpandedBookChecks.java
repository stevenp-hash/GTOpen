package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

final class ExpandedBookChecks {
    private static final String FIRST="1\t20 BB · BTN opens, BB calls\t3\tAce-high · Dry\tAs7h2d\t6\t0.15\n";
    private static final String TABLE="BB\tStart\t5.9\tCheck|Bet 33%|Bet 75%\t*\t400|123|477\n"+
            "BB\tStart\t5.9\tCheck|Bet 33%|Bet 75%\tTop pair\t0|800|200\n"+
            "BTN\tBB bets 33%\t7.85\tFold|Call|Raise\t*\t1|599|400\n"+
            "BB\tBB bets 33%, BTN raises\t16.2\tFold|Call\t*\t610|390\n";

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Expanded study check failed");
    }
    private static void write(ZipOutputStream zip,String name,Object content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content instanceof byte[] b ? b : content.toString().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
    private static byte[] archive(Object index,Object... entries) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (ZipOutputStream zip=new ZipOutputStream(bytes)) {
            write(zip,"index.tsv",index);
            for (int i=0;i<entries.length;i+=2) write(zip,(String)entries[i],entries[i+1]);
        }
        return bytes.toByteArray();
    }
    private static void reject(File dir,byte[] data) throws IOException {
        try (ExpandedBook invalid=ExpandedBook.install(dir,new ByteArrayInputStream(data),(n,total)->{})) {
            throw new AssertionError("Invalid ZIP accepted with "+invalid.pages+" pages");
        } catch (IOException expected) { /* previous import must survive */ }
    }
    private static void clear(Path dir) throws IOException {
        try (DirectoryStream<Path> files=Files.newDirectoryStream(dir)) {
            for (Path p:files) Files.delete(p);
        }
        Files.delete(dir);
    }
    static void run() throws Exception {
        Path dir=Files.createTempDirectory("gtopen-expanded-");
        try {
            File folder=dir.toFile();
            byte[] example=archive(FIRST,"1.tsv",TABLE);
            try (ExpandedBook book=ExpandedBook.open(folder,()->new ByteArrayInputStream(example))) {
                check(!book.imported && book.pages==1 && book.models.size()==1);
                ExpandedBook.Page page=book.models.get(0).pages(3).get(0);
                check(page.board.equals("A♠ 7♥ 2♦") && page.count==6 && page.gap==0.15);
                ExpandedBook.Decisions data=book.read(page);
                check(data.seats.size()==2 && data.seats.get("BB").size()==2);
                ExpandedBook.Decision root=data.seats.get("BB").get("Start");
                check(root.actions.length==3 && root.actions[2].equals("Bet 75%") && root.pot==5.9);
                check(root.mixes.get("*")[1]==123 && root.mixes.get("Top pair")[1]==800);
                check(data.seats.get("BTN").get("BB bets 33%").mixes.get("*")[2]==400);
            }
            String index=FIRST+"17\t20 BB · BTN opens, BB calls\t4\tOvercard\tKh7d4cAs\t1\t1\n"+
                    "30\t30 BB · CO opens, BB calls\t5\tFour-flush\tKs9s7s4c2s\t20\t0\n";
            byte[] good=archive(index,"17.tsv",TABLE,"30.tsv",TABLE,"1.tsv",TABLE);
            int[] progress={0};
            try (ExpandedBook book=ExpandedBook.install(folder,new ByteArrayInputStream(good),(count,total)->{
                check(total==3); progress[0]=count;
            })) {
                check(progress[0]==3 && book.imported && book.models.size()==2);
                check(book.models.get(0).pages(4).get(0).id==17);
                check(book.models.get(1).pages(3).isEmpty());
                check(book.read(book.models.get(1).pages(5).get(0)).seats.size()==2);
            }
            for (String malformed:new String[]{"",FIRST+FIRST,FIRST.replace("1\t","0\t"),
                    FIRST.replace("As7h2d","AsAs2d"),FIRST.replace("0.15","NaN"),FIRST.replace("0.15","1.1"),
                    FIRST.replace("\t3\t","\t4\t"),FIRST.replace("\t6\t","\t0\t")})
                reject(folder,archive(malformed,"1.tsv",TABLE));
            for (String malformed:new String[]{"",TABLE+TABLE,TABLE.replace("123","122"),
                    TABLE.replace("123|477","600"),TABLE.replace("123|477","-5|605"),
                    TABLE.replace("\t*\t","\tPair\t"),TABLE.replace("Bet 33%","Check"),
                    TABLE.replace("5.9","NaN"),TABLE.replace("\tTop pair\t","\t*\t")})
                reject(folder,archive(FIRST,"1.tsv",malformed));
            reject(folder,archive(FIRST,"1.tsv",new byte[]{(byte)0xc3,1}));
            reject(folder,archive(FIRST,"../1.tsv",TABLE));
            reject(folder,archive(FIRST,"2.tsv",TABLE));
            reject(folder,archive(FIRST,"1.tsv",TABLE,"2.tsv",TABLE));
            reject(folder,archive(FIRST,"1.tsv",new byte[(8<<20)+1]));
            reject(folder,archive(index,"1.tsv",TABLE,"17.tsv",TABLE,"30.tsv","bad\n"));
            reject(folder,Arrays.copyOf(good,good.length/2));
            try (ExpandedBook saved=ExpandedBook.open(folder,()->{throw new AssertionError("Lost previous study");})) {
                check(saved.imported && saved.pages==3 && saved.read(saved.models.get(0).pages(4).get(0)).seats.size()==2);
            }
            try (DirectoryStream<Path> files=Files.newDirectoryStream(dir,"*.part")) {
                check(!files.iterator().hasNext());
            }
            System.out.println("Expanded study, betting lines, hand groups, import limits and rollback passed");
        } finally { clear(dir); }
    }
    private static byte[] manyPages(int count) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (ZipOutputStream zip=new ZipOutputStream(bytes)) {
            StringBuilder index=new StringBuilder();
            for (int i=1;i<=count;i++) {
                index.append(i).append("\tModel ").append(i/100).append("\t3\tTexture ").append(i%100)
                        .append("\tAs7h2d\t1\t0.01\n");
                write(zip,i+".tsv",TABLE);
            }
            write(zip,"index.tsv",index);
        }
        return bytes.toByteArray();
    }
    public static void main(String[] args) throws Exception {
        run();
        for (String name:args) {
            Path dir=Files.createTempDirectory("gtopen-expanded-large-");
            try (InputStream in=name.equals("--large") ? new ByteArrayInputStream(manyPages(12000)) :
                    Files.newInputStream(Path.of(name));
                 ExpandedBook book=ExpandedBook.install(dir.toFile(),in,(n,total)->{})) {
                check(book.imported && book.pages>0);
                System.out.println("Verified "+book.pages+" pages from "+book.models.size()+" scenarios");
            } finally { clear(dir); }
        }
    }
}
