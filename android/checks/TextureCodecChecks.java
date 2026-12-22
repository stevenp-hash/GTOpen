package org.gtopen.coach.core;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

final class TextureCodecChecks {
    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("Texture codec check failed");
    }
    private static void reject(byte[] data) {
        try { TextureCodec.decode(data); throw new AssertionError("Accepted corrupt binary"); }
        catch (IOException expected) { /* rejected */ }
    }
    private static byte[] roundTrip(byte[] tsv) throws IOException {
        byte[] binary=TextureCodec.encode(tsv);
        require(!TextureCodec.encoded(tsv) && TextureCodec.encoded(binary));
        require(Arrays.equals(tsv,TextureCodec.decode(binary)));
        return binary;
    }
    static void run() throws Exception {
        String row="Ace-high · Rainbow · Dry\t\t464\t*\t627\t20000\tAs7h2d"
                +"\tHigh card\t0\t128\tAs7h2d\tTop pair\t1000\t1\tAd8s3h\n";
        byte[] tsv=row.getBytes(StandardCharsets.UTF_8);
        byte[] binary=roundTrip(tsv);
        for (int i=0;i<binary.length;i++) reject(Arrays.copyOf(binary,i));
        reject(Arrays.copyOf(binary,binary.length+1));
        reject(new byte[(4<<20)+1]);
        for (int offset:new int[]{4,15}) {
            byte[] bad=binary.clone();
            ByteBuffer.wrap(bad).putInt(offset,(4<<20)+1);
            reject(bad);
        }
        for (int i=0;i<binary.length;i++) {
            byte[] bad=binary.clone();
            bad[i]^=(byte)255;
            reject(bad);
        }
        for (String bad:new String[]{row+row,row.trim(),row.replace("Top pair","Bogus"),
                row.replace("627","1001"),row.replace("20000","-1"),row.replace("As7h2d","AsAs2d"),
                row.replace("Ace-high","Low")}) {
            try {
                TextureCodec.encode(bad.getBytes(StandardCharsets.UTF_8));
                throw new AssertionError("Accepted malformed TSV");
            } catch (IllegalArgumentException expected) { /* rejected */ }
        }
        System.out.println("GTB1 round trips, boundaries and corruption checks passed");
    }

    private int pages;
    private long text,binary,compressedText,compressedBinary;
    private static int deflated(byte[] data) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        Deflater d=new Deflater(6,true);
        try (DeflaterOutputStream stream=new DeflaterOutputStream(out,d)) { stream.write(data); }
        finally { d.end(); }
        return out.size();
    }
    private void measure(byte[] data) throws IOException {
        byte[] encoded=roundTrip(data);
        pages++;
        text+=data.length;
        binary+=encoded.length;
        compressedText+=deflated(data);
        compressedBinary+=deflated(encoded);
    }
    private void checkDirectory(Path dir) throws IOException {
        try (DirectoryStream<Path> files=Files.newDirectoryStream(dir)) {
            for (Path file:files) {
                String name=file.getFileName().toString();
                if (name.matches("[0-9]+-[345]-[0-9]+-[0-3]\\.tsv")) measure(Files.readAllBytes(file));
                if (name.endsWith(".zip")) try (ZipFile zip=new ZipFile(file.toFile())) {
                    for (ZipEntry e:Collections.list(zip.entries())) {
                        if (e.getName().equals("roots.tsv")) continue;
                        try (InputStream in=zip.getInputStream(e)) { measure(in.readAllBytes()); }
                    }
                }
            }
        }
        require(pages>0 && compressedBinary<compressedText);
        System.out.printf(Locale.ROOT,"%s: %,d identical pages, TSV %,d B to GTB1 %,d B. Deflate %,d B to %,d B (%.1f%% smaller)%n",
                dir,pages,text,binary,compressedText,compressedBinary,100.0*(1.0-(double)compressedBinary/compressedText));
    }
    public static void main(String[] args) throws Exception {
        run();
        for (String arg:args) new TextureCodecChecks().checkDirectory(Path.of(arg));
    }
}
