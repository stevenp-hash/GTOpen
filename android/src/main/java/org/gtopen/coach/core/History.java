package org.gtopen.coach.core;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** English PokerCraft NLHE tournament exports. Keep no names or source text in the session. */
public final class History {
    private static final Pattern HEADER=Pattern.compile("^(?:Poker|GGPoker|PokerStars) Hand #([\\w-]+):.*", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEAT=Pattern.compile("^Seat (\\d+): (.+) \\(([\\d,.]+) in chips\\).*");
    private static final Pattern HERO=Pattern.compile("^Dealt to Hero \\[(\\S+) (\\S+)]$");
    private static final Pattern CARD=Pattern.compile("(?i)\\b(10|[2-9ajtqk])[cdhs]\\b");
    private static final Pattern MONEY=Pattern.compile("[\\d,]+(?:\\.\\d+)?");
    private static final int LIMIT=12*1024*1024;
    public static final class Hand {
        public final String id;
        public final List<Spot> decisions = new ArrayList<>();
        Hand(String id) { this.id=id; }
    }
    public final List<Hand> hands=new ArrayList<>();
    public int skipped;

    public History(InputStream stream) throws IOException {
        BufferedInputStream in=new BufferedInputStream(stream);
        in.mark(4);
        boolean zip=in.read()=='P' && in.read()=='K';
        in.reset();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        if (zip) {
            ZipInputStream entries=new ZipInputStream(in);
            ZipEntry entry;
            int count=0;
            while ((entry=entries.getNextEntry())!=null) {
                if (++count>256) throw new IOException("Too many files");
                if (entry.isDirectory()) continue;
                if (!entry.getName().toLowerCase(Locale.ROOT).endsWith(".txt"))
                    throw new IOException("Choose a text file or a ZIP of text files");
                append(entries,bytes);
                bytes.write('\n');
            }
        } else append(in,bytes);
        String[] lines=bytes.toString("UTF-8").replace("\uFEFF","").split("\\r?\\n");
        List<String> block=new ArrayList<>();
        for (String raw:lines) {
            String line=raw.trim();
            if (line.length()>4096) throw new IOException("Invalid line length");
            if (HEADER.matcher(line).matches()) {
                finish(block);
                block.clear();
            }
            if (!line.isEmpty()) block.add(line);
            if (block.size()>2048) throw new IOException("Invalid hand length");
        }
        finish(block);
    }

    private static void append(InputStream input, ByteArrayOutputStream out) throws IOException {
        byte[] buf=new byte[8192];
        int n;
        while ((n=input.read(buf))!=-1) {
            if (out.size()+n>LIMIT) throw new IOException("Choose a smaller export (12 MB max)");
            out.write(buf,0,n);
        }
    }

    private void finish(List<String> block) {
        if (block.isEmpty()) return;
        try {
            Hand h=parse(block);
            if (h!=null && !h.decisions.isEmpty()) { hands.add(h); return; }
        } catch (IllegalArgumentException ignore) { /* skip a malformed hand as a unit */ }
        ++skipped;
    }

    private static class Seat {
        int number;
        double left, put;
        boolean folded;
        Seat(int n,double stack) { number=n; left=stack; }
    }
    private static double amount(String text) { return Double.parseDouble(text.replace(",","")); }
    private static double chips(String line) {
        Matcher m=MONEY.matcher(line);
        double value=0;
        while (m.find()) value=amount(m.group());
        return value;
    }
    private static Hand parse(List<String> block) {
        String head=block.get(0);
        Matcher header=HEADER.matcher(head);
        if (!header.matches() || !head.contains("Tournament") || !head.matches(".*Hold'?em No Limit.*")
                || !block.contains("*** SUMMARY ***") || head.contains("Short Deck")) return null;
        Hand hand=new Hand(header.group(1));
        Map<String,Seat> seats=new HashMap<>();
        Seat big=null, small=null;
        double bb=0, pot=0, high=0, minRaise=0;
        int[] cards=null;
        for (String line:block) {
            if (line.startsWith("*** SUMMARY") || line.startsWith("*** SHOW")) break;
            Matcher m=SEAT.matcher(line);
            if (m.matches()) {
                if (seats.put(m.group(2),new Seat(Integer.parseInt(m.group(1)),amount(m.group(3))))!=null) return null;
                continue;
            }
            m=HERO.matcher(line);
            if (m.matches()) {
                cards=new int[]{Cards.parse(m.group(1)),Cards.parse(m.group(2))};
                if (!Cards.valid(cards)) return null;
                continue;
            }
            if (line.startsWith("*** ") && !line.startsWith("*** HOLE")) {
                if (cards==null || bb<=0) return null;
                int expected=switch (cards.length) { case 2 -> 5; case 5 -> 6; case 6 -> 7; default -> -1; };
                if (expected<0 || !line.startsWith("*** "+Cards.street(expected).toUpperCase(Locale.ROOT)+" ***")) return null;
                int[] next=Arrays.copyOf(cards,expected);
                int pos=2;
                m=CARD.matcher(line);
                while (m.find()) {
                    if (pos>=expected) return null;
                    int c=Cards.parse(m.group());
                    if (pos<cards.length && cards[pos]!=c) return null;
                    next[pos++]=c;
                }
                if (pos!=expected || !Cards.valid(next)) return null;
                cards=next;
                for (Seat player:seats.values()) player.put=0;
                high=0;
                minRaise=bb;
                continue;
            }
            int colon=line.indexOf(": ");
            if (colon<0) continue;
            String name=line.substring(0,colon);
            Seat p=seats.get(name);
            if (p==null) continue;
            String move=line.substring(colon+2);
            boolean post=move.startsWith("posts ");
            boolean ante=post && move.contains("ante");
            boolean raise=move.startsWith("raises ");
            boolean bet=move.startsWith("bets ");
            boolean fold=move.equals("folds");
            boolean call=move.startsWith("calls ");
            if (move.startsWith("shows ") || move.startsWith("mucks ")) continue;
            if (!post && !raise && !bet && !fold && !call && !move.equals("checks")) return null;
            double paid=chips(move)-(raise?p.put:0);
            if (paid<0 || paid>p.left+0.001) return null;
            if (post && move.startsWith("posts big blind ")) {
                big=p; bb=paid; minRaise=bb;
            }
            if (post && move.startsWith("posts small blind ")) small=p;
            if (post && !ante && !move.startsWith("posts small blind ") && !move.startsWith("posts big blind ")) return null;
            if (!post && name.equals("Hero")) {
                if (big==null || bb<=0 || cards==null) return null;
                int others=0;
                double maxLeft=0;
                for (Seat opp:seats.values()) if (opp!=p && !opp.folded) {
                    ++others;
                    maxLeft=Math.max(maxLeft,opp.left);
                }
                double cost=high-p.put;
                double stack=Math.min(p.left,cost+maxLeft);
                if (stack<=0) return null;
                String seat=p==big?"BB":p==small?"SB":"Seat "+p.number;
                hand.decisions.add(new Spot(cards,pot/bb,cost/bb,stack/bb,minRaise/bb,
                        others,seat,move));
            }
            if (fold) p.folded=true;
            p.left-=paid;
            pot+=paid;
            if (!ante) p.put+=paid;
            if (raise || bet) minRaise=Math.max(minRaise,p.put-high);
            high=Math.max(high,p.put);
        }
        return hand;
    }
}
