package org.gtopen.coach.core;

import java.io.*;
import java.net.URL;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;

/** Only fixed GitHub Contents API paths. Never follow redirects with a credential. */
public final class StudyEndpoint {
    private static final Pattern REPOSITORY=Pattern.compile("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9_-]{1,100}");
    private static final Pattern FILE=Pattern.compile(
        "(?:online|v1|expanded|three)/index\\.tsv|(?:online/[a-f0-9]{64}\\.gtz|v1/[a-f0-9]{64}\\.zip|expanded/[a-f0-9]{64}\\.gtx|three/[a-f0-9]{64}\\.gz)");
    static URL url(String repo,String path) throws IOException {
        if (!REPOSITORY.matcher(repo).matches() || (!path.isEmpty() && !FILE.matcher(path).matches()))
            throw new IOException("Unrecognised library path");
        return new URL("https://api.github.com/repos/"+repo+(path.isEmpty()?"":"/contents/"+path+"?ref=main"));
    }
    public static boolean fineGrained(String token) {
        return token!=null && token.matches("github_pat_[A-Za-z0-9_]{32,240}");
    }
    public static InputStream read(String repo,String path,String token) throws IOException {
        if (!fineGrained(token)) throw new IOException("Connect your private library first");
        HttpsURLConnection c=(HttpsURLConnection)url(repo,path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(5500);
        c.setReadTimeout(9000);
        c.setRequestMethod("GET");
        c.setRequestProperty("User-Agent","GTOpen-Android");
        c.setRequestProperty("Accept",path.isEmpty()?"application/vnd.github+json":"application/vnd.github.raw+json");
        c.setRequestProperty("Authorization","Bearer "+token);
        c.setRequestProperty("Accept-Encoding","identity");
        try {
            if (c.getResponseCode()!=200) throw new IOException("Private library unavailable");
            return new FilterInputStream(c.getInputStream()){
                @Override public void close() throws IOException {
                    try { super.close(); } finally { c.disconnect(); }
                }
            };
        } catch (IOException | RuntimeException e) {
            c.disconnect();
            throw e;
        }
    }
    private StudyEndpoint() {}
}
