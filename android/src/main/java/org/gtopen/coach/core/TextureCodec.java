package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.CRC32;

/** Lossless GTB1 format for canonical UTF-8 decision pages from PackTextures.
 * Keep the dictionary and board classifier stable or bump the format version.
 * The five columns group like values together for the APK's Deflate compressor. */
public final class TextureCodec {
    private TextureCodec() {}
    private static final int MAGIC=0x47544231, LIMIT=4<<20, MAX_ROWS=8192;
    private static final int GROUP=0, BOARD=1, SAMPLES=2, LOW=3, HIGH=4, COLUMNS=5;
    private static final String[] LABELS=labels();

    private static String[] labels() {
        List<String> names=new ArrayList<>(Arrays.asList("*","Board plays","Board quads","Flush",
                "Flush draw","Flush draw + gutshot","Flush draw + straight draw","Full house","Gutshot",
                "High card","Quads","Straight","Straight + flush draw","Straight draw","Straight flush"));
        for (String base:new String[]{"Board pair","Board trips","Board two pair","Low pair","Overpair",
                "Second pair","Set","Top pair","Trips","Two pair"})
            for (String draw:new String[]{""," + flush draw"," + flush draw + gutshot",
                    " + flush draw + straight draw"," + gutshot"," + straight draw"}) names.add(base+draw);
        Collections.sort(names);
        return names.toArray(new String[0]);
    }
    public static boolean encoded(byte[] data) {
        return data!=null && data.length>=4 && data[0]=='G' && data[1]=='T' && data[2]=='B' && data[3]=='1';
    }
    /** Read and close one bundled page. Plain TSVs remain readable on older installations. */
    public static byte[] read(InputStream in) throws IOException {
        try (InputStream stream=in) {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buffer=new byte[16384];
            for (int n;(n=stream.read(buffer))!=-1;) {
                require(n<=LIMIT-out.size());
                out.write(buffer,0,n);
            }
            byte[] data=out.toByteArray();
            return encoded(data) ? decode(data) : data;
        }
    }
    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid GTB1 decision page");
    }
    private static int checksum(byte[] bytes) {
        CRC32 crc=new CRC32();
        crc.update(bytes);
        return (int)crc.getValue();
    }
    private static int number(String text,int min,int max) throws IOException {
        int value=Integer.parseInt(text);
        require(value>=min && value<=max && text.equals(Integer.toString(value)));
        return value;
    }
    private static void samples(ByteArrayOutputStream out,int count) {
        while (count>=128) {
            out.write((count&127)|128);
            count>>>=7;
        }
        out.write(count);
    }
    private static int samples(DataInputStream in) throws IOException {
        int count=0;
        for (int shift=0;shift<=28;shift+=7) {
            int b=in.readUnsignedByte();
            require(shift<28 || b<=7);
            count|=(b&127)<<shift;
            if (b<128) {
                require(b>0);
                return count;
            }
        }
        throw new IOException("Invalid sample count");
    }
    private static String key(int[] cards) {
        return Texture.key(cards)+"\t"+Texture.change(cards);
    }
    private static int[] board(String example,int n) throws IOException {
        require(example.length()==n*2);
        int[] cards=new int[n+2];
        long mask=0;
        for (int i=0;i<n;i++) {
            int rank=Cards.RANK.indexOf(example.charAt(2*i)), suit=Cards.SUIT.indexOf(example.charAt(2*i+1));
            require(rank>=0 && suit>=0);
            cards[i+2]=4*rank+suit;
            mask|=1L<<cards[i+2];
        }
        require(Long.bitCount(mask)==n);
        return cards;
    }

    /** Build-time encoder. Reject noncanonical input to preserve exact round trips. */
    public static byte[] encode(byte[] tsv) {
        try {
            require(tsv!=null && tsv.length>0 && tsv.length<=LIMIT && tsv[tsv.length-1]=='\n');
            String[] rows=new String(tsv,0,tsv.length-1,StandardCharsets.UTF_8).split("\n",-1);
            require(rows.length<=MAX_ROWS);
            ByteArrayOutputStream[] columns=new ByteArrayOutputStream[COLUMNS];
            for (int i=0;i<COLUMNS;i++) columns[i]=new ByteArrayOutputStream();
            DataOutputStream group=new DataOutputStream(columns[GROUP]);
            Set<String> keys=new HashSet<>();
            int n=0;
            for (String row:rows) {
                String[] fields=row.split("\t",-1);
                int size=(fields.length-3)/4;
                require(size>=1 && size<=LABELS.length && fields.length==3+4*size);
                if (n==0) n=fields[6].length()/2;
                require(n>=3 && n<=5);
                String key=fields[0]+"\t"+fields[1];
                require(keys.add(key) && key.equals(key(board(fields[6],n))));
                group.writeShort(number(fields[2],0,1000));
                group.writeByte(size);
                Map<String,Integer> examples=new HashMap<>();
                int max=Integer.MAX_VALUE, previous=-1;
                for (int j=0;j<size;j++) {
                    int offset=3+4*j;
                    int label=Arrays.binarySearch(LABELS,fields[offset]);
                    require(label>previous && (j!=0 || label==0));
                    if (j>0) group.writeByte(label);
                    previous=label;
                    int p=number(fields[offset+1],0,1000);
                    columns[LOW].write(p);
                    columns[HIGH].write(p>>>8);
                    int count=number(fields[offset+2],1,max);
                    if (j==0) max=count;
                    samples(columns[SAMPLES],count);
                    String example=fields[offset+3];
                    Integer ref=examples.putIfAbsent(example,j);
                    if (ref!=null) columns[BOARD].write(52+ref);
                    else {
                        int[] cards=board(example,n);
                        for (int i=2;i<cards.length;i++) columns[BOARD].write(cards[i]);
                    }
                }
            }
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            DataOutputStream out=new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(tsv.length);
            out.writeInt(checksum(tsv));
            out.writeByte(n);
            out.writeShort(rows.length);
            for (ByteArrayOutputStream column:columns) {
                out.writeInt(column.size());
                column.writeTo(out);
            }
            require(bytes.size()<=LIMIT);
            return bytes.toByteArray();
        } catch (IOException|NumberFormatException e) {
            throw new IllegalArgumentException("Invalid texture TSV",e);
        }
    }

    /** The fixed output buffer and column windows bound memory even for corrupt input. */
    public static byte[] decode(byte[] binary) throws IOException {
        require(encoded(binary) && binary.length<=LIMIT);
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(binary));
        require(in.readInt()==MAGIC);
        int length=in.readInt(), crc=in.readInt(), n=in.readUnsignedByte(), rows=in.readUnsignedShort();
        require(length>0 && length<=LIMIT && n>=3 && n<=5 && rows>0 && rows<=MAX_ROWS);
        DataInputStream[] columns=new DataInputStream[COLUMNS];
        for (int i=0;i<COLUMNS;i++) {
            int size=in.readInt();
            require(size>0 && size<=in.available());
            columns[i]=new DataInputStream(new ByteArrayInputStream(binary,binary.length-in.available(),size));
            require(in.skipBytes(size)==size);
        }
        require(in.available()==0);
        DataInputStream group=columns[GROUP], boards=columns[BOARD];
        byte[] result=new byte[length];
        int pos=0;
        int[] cards=new int[n+2];
        Set<String> keys=new HashSet<>();
        for (int row=0;row<rows;row++) {
            int gap=group.readUnsignedShort(), size=group.readUnsignedByte();
            require(gap<=1000 && size>0 && size<=LABELS.length);
            String[] examples=new String[size];
            StringBuilder line=new StringBuilder();
            int max=Integer.MAX_VALUE, previous=-1;
            for (int j=0;j<size;j++) {
                int label=j==0 ? 0 : group.readUnsignedByte();
                require(label>previous && label<LABELS.length);
                previous=label;
                int first=boards.readUnsignedByte();
                if (first>=52) {
                    require(first-52<j);
                    examples[j]=examples[first-52];
                } else {
                    long mask=0;
                    StringBuilder example=new StringBuilder();
                    for (int i=0;i<n;i++) {
                        int card=i==0 ? first : boards.readUnsignedByte();
                        require(card<52 && (mask&(1L<<card))==0);
                        mask|=1L<<card;
                        cards[i+2]=card;
                        example.append(Cards.RANK.charAt(card/4)).append(Cards.SUIT.charAt(card%4));
                    }
                    examples[j]=example.toString();
                }
                int p=columns[LOW].readUnsignedByte()|(columns[HIGH].readUnsignedByte()<<8);
                int count=samples(columns[SAMPLES]);
                require(p<=1000 && count<=max);
                if (j==0) {
                    String key=key(cards);
                    require(keys.add(key));
                    line.append(key).append('\t').append(gap);
                    max=count;
                }
                line.append('\t').append(LABELS[label]).append('\t').append(p).append('\t')
                        .append(count).append('\t').append(examples[j]);
            }
            byte[] bytes=line.append('\n').toString().getBytes(StandardCharsets.UTF_8);
            require(bytes.length<=length-pos);
            System.arraycopy(bytes,0,result,pos,bytes.length);
            pos+=bytes.length;
        }
        for (DataInputStream column:columns) require(column.available()==0);
        require(pos==length && checksum(result)==crc);
        return result;
    }
}
