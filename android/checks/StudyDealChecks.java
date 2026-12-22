package org.gtopen.coach.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class StudyDealChecks {
    private static void require(boolean value,String message) {
        if (!value) throw new AssertionError(message);
    }
    private static TextureBook.Group fixture(String tail) throws IOException {
        String row="Ace-high · Rainbow · Dry\t\t150\t*\t500\t1\tAs7h2d"+tail;
        return new TextureBook(new ByteArrayInputStream(row.getBytes(StandardCharsets.UTF_8))).groups().get(0);
    }
    static void run() throws IOException {
        Random rng=new Random(9765);
        for (int n=3;n<=5;n++) {
            Path path=Path.of("src/main/assets/textures",TextureBook.page(20,n,0,TextureBook.BTN_CHECKED));
            TextureBook page=new TextureBook(Files.newInputStream(path));
            List<TextureBook.Group> groups=page.groups();
            Set<String> labels=new HashSet<>();
            for (int i=0;i<60;i++) {
                TextureBook.Group group=groups.get(rng.nextInt(groups.size()));
                StudyDeal deal=StudyDeal.draw(group,rng);
                require(deal!=null && deal.cards.length==n+2 && Cards.valid(deal.cards),"legal illustration");
                require(page.find(deal.cards)==group,"texture and runout change");
                require(deal.mix!=group.range() && group.mixes.get(Texture.holding(deal.cards))==deal.mix,
                        "saved hand group");
                for (int j=0;j<n;j++) require(deal.cards[2+j]==Cards.parse(deal.mix.example.substring(2*j,2*j+2)),
                        "illustrate the mix's own example in deal order");
                labels.add(deal.mix.holding);
            }
            require(labels.size()>1,"varied hand groups");
        }
        require(StudyDeal.draw(fixture(""),rng)==null,"range-only example");
        require(StudyDeal.draw(fixture("\tFlush\t250\t1\tAs7h2d"),rng)==null,"impossible holding");
        require(StudyDeal.draw(fixture("\tTop pair\t250\t1\tAs7s2d"),rng)==null,"wrong texture");
        require(StudyDeal.draw(fixture("\tTop pair\t250\t1\tAsAs2d"),rng)==null,"duplicate board");
        require(StudyDeal.draw(fixture("\tSet\t250\t1\tAs7h2d"),rng)!=null,"rare holding");
        System.out.println("Texture practice illustrations passed on all three streets");
    }
    public static void main(String[] args) throws IOException { run(); }
}
