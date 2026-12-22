package org.gtopen.coach.core;
import java.io.*;
import java.net.URL;

final class StudyEndpointChecks {
    static void run() throws IOException {
        String repo="demo/Library", hash="a".repeat(64);
        String base="https://api.github.com/repos/"+repo;
        if (!StudyEndpoint.url(repo,"").toString().equals(base)) throw new AssertionError();
        for (String file:new String[]{"online/index.tsv","expanded/index.tsv","v1/index.tsv",
                "online/"+hash+".gtz","expanded/"+hash+".gtx","v1/"+hash+".zip",
                "three/index.tsv","three/"+hash+".gz"}) {
            URL url=StudyEndpoint.url(repo,file);
            if (!url.toString().equals(base+"/contents/"+file+"?ref=main")) throw new AssertionError();
        }
        for (String path:new String[]{"https://elsewhere.invalid/","//other","online/index.tsv?ref=next",
                "v1/../index.tsv","v1/index.tsv\n","online/"+hash+".zip","expanded/%2e%2e"}) {
            try { StudyEndpoint.url(repo,path); throw new AssertionError(); } catch (IOException correct) {}
        }
        for (String invalid:new String[]{"","demo/../private","foo/bar?x","demo@host/foo"}) {
            try { StudyEndpoint.url(invalid,""); throw new AssertionError(); } catch (IOException correct) {}
        }
        String sample="github_pat_"+"a".repeat(80);
        if (!StudyEndpoint.fineGrained(sample) || StudyEndpoint.fineGrained(sample+"\n") ||
                StudyEndpoint.fineGrained("ghp_"+"a".repeat(40))) throw new AssertionError();
        System.out.println("Private study host and file allowlist passed");
    }
}
