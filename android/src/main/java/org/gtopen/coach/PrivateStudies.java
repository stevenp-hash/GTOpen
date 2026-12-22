package org.gtopen.coach;

import android.content.*;
import android.os.SystemClock;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;
import org.gtopen.coach.core.*;

final class PrivateStudies implements PackStore.Assets {
    private static final String STORE="AndroidKeyStore", ALIAS="study-reader-v1";
    private static final String REPO=BuildConfig.STUDY_REPO, ID=BuildConfig.STUDY_ID;
    private final SharedPreferences prefs;
    private long checkedUntil;
    private String verifiedBlob;
    PrivateStudies(Context app) { prefs=app.getSharedPreferences("study-reader",Context.MODE_PRIVATE); }
    boolean configured() { return !REPO.isEmpty() && !ID.isEmpty(); }
    boolean connected() { return configured() && prefs.contains("sealed"); }
    private static SecretKey key(boolean create) throws GeneralSecurityException,IOException {
        KeyStore store=KeyStore.getInstance(STORE);
        store.load(null);
        Key current=store.getKey(ALIAS,null);
        if (current instanceof SecretKey) return (SecretKey)current;
        if (!create) throw new IOException("Reconnect the library");
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,STORE);
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    private static byte[] context() { return (REPO+"/"+ID).getBytes(StandardCharsets.US_ASCII); }
    private static String seal(String token) throws GeneralSecurityException,IOException {
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE,key(true));
        c.updateAAD(context());
        byte[] iv=c.getIV();
        if (iv.length!=12) throw new IOException("Unexpected nonce");
        byte[] plain=token.getBytes(StandardCharsets.US_ASCII);
        try {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            out.write(iv);
            out.write(c.doFinal(plain));
            return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP);
        } finally { Arrays.fill(plain,(byte)0); }
    }
    private static String unseal(String blob) throws GeneralSecurityException,IOException {
        byte[] value=Base64.decode(blob,Base64.NO_WRAP);
        if (value.length<=28 || value.length>512) throw new IOException("Reconnect the library");
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,value,0,12));
        c.updateAAD(context());
        byte[] plain=c.doFinal(value,12,value.length-12);
        try { return new String(plain,StandardCharsets.US_ASCII); }
        finally { Arrays.fill(plain,(byte)0); }
    }
    private static void verify(String token) throws IOException {
        try (InputStream in=StudyEndpoint.read(REPO,"",token)) {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[4096];
            for (int n;(n=in.read(buf))!=-1;) {
                if (n+out.size()>131072) throw new IOException("Repository response too large");
                out.write(buf,0,n);
            }
            JSONObject meta=new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
            if (!meta.getBoolean("private") || !"private".equals(meta.getString("visibility"))
                    || !ID.equals(meta.getString("id")) || !REPO.equalsIgnoreCase(meta.getString("full_name")))
                throw new IOException("Unexpected study repository");
        } catch (JSONException e) { throw new IOException("Cannot verify the private repository"); }
    }
    void connect(String token) throws IOException,GeneralSecurityException {
        if (!configured()) throw new IOException("No study library configured");
        verify(token);
        // Metadata access alone is insufficient. Confirm that the token can read contents.
        try (InputStream in=StudyEndpoint.read(REPO,"online/index.tsv",token)) {
            if (in.read()==-1) throw new IOException("Empty study catalogue");
        }
        String blob=seal(token);
        if (!prefs.edit().putString("sealed",blob).commit()) throw new IOException("Could not save access");
        synchronized(this) { verifiedBlob=blob; checkedUntil=SystemClock.elapsedRealtime()+300_000; }
    }
    void disconnect() throws IOException,GeneralSecurityException {
        boolean removed=prefs.edit().clear().commit();
        synchronized(this) { verifiedBlob=null; checkedUntil=0; }
        KeyStore store=KeyStore.getInstance(STORE);
        store.load(null);
        store.deleteEntry(ALIAS);
        if (!removed) throw new IOException("Could not remove saved access");
    }
    @Override public InputStream open(String path) throws IOException {
        String blob=prefs.getString("sealed",null);
        if (!configured() || blob==null || path.isEmpty()) throw new IOException("Connect the private library");
        try {
            String token=unseal(blob);
            boolean check;
            synchronized(this) { check=!blob.equals(verifiedBlob) || SystemClock.elapsedRealtime()>=checkedUntil; }
            if (check) {
                verify(token);
                synchronized(this) { verifiedBlob=blob; checkedUntil=SystemClock.elapsedRealtime()+300_000; }
            }
            if (!blob.equals(prefs.getString("sealed",null))) throw new IOException("Library changed");
            return StudyEndpoint.read(REPO,path,token);
        } catch (GeneralSecurityException | RuntimeException e) { throw new IOException("Reconnect the private library"); }
    }
}
