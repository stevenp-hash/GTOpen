package org.gtopen.coach;

import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.webkit.*;
import android.widget.*;

import org.gtopen.coach.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** The installed ARM64 executable and WebView share an app-private session. */
public final class SolverActivity extends Activity {
    private static final int PICK=51;
    private static final Pattern READY=Pattern.compile("GTO solver running at http://127[.]0[.]0[.]1:([0-9]+)");
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile Process server;
    private volatile boolean closed;
    private TextView status;
    private WebView web;
    private LinearLayout root;
    private String home;
    private int port;
    private ValueCallback<Uri[]> chooser;
    private final Runnable timeout=()->{
        if (home==null && !closed) {
            status.setText(R.string.start_failed);
            stopServer();
        }
    };

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Pane.BG);
        root.setFitsSystemWindows(true);
        status=new TextView(this);
        status.setTextColor(Pane.MINT);
        status.setGravity(Gravity.CENTER);
        status.setPadding(18,24,18,24);
        status.setTextSize(15);
        status.setText(R.string.preparing);
        root.addView(status,-1,-2);
        setContentView(root);
        if (android.os.Build.VERSION.SDK_INT>=33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
        }
        io.submit(this::startServer);
    }

    private void install(String asset,File target) throws IOException {
        if (closed) throw new InterruptedIOException();
        String[] children=getAssets().list(asset);
        if (children!=null && children.length>0) {
            if (!target.isDirectory() && !target.mkdirs()) throw new IOException("Storage unavailable");
            for (String child:children) install(asset+"/"+child,new File(target,child));
            return;
        }
        try (InputStream in=getAssets().open(asset,AssetManager.ACCESS_STREAMING)) {
            Files.copy(in,target.toPath(),StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void startServer() {
        try {
            File work=new File(getNoBackupFilesDir(),"gtopen");
            SharedPreferences prefs=getSharedPreferences("solver",MODE_PRIVATE);
            long version=getPackageManager().getPackageInfo(getPackageName(),0).lastUpdateTime;
            if (prefs.getLong("installed",0)!=version || !new File(work,"web/index.html").isFile()) {
                install("runtime",work);
                prefs.edit().putLong("installed",version).apply();
            }
            if (closed) return;
            ui.post(()->{
                status.setText(R.string.starting);
                ui.postDelayed(timeout,30000);
            });
            File binary=new File(getApplicationInfo().nativeLibraryDir,"libgtopen.so");
            ProcessBuilder builder=new ProcessBuilder(binary.getAbsolutePath());
            builder.directory(work);
            builder.redirectErrorStream(true);
            Map<String,String> env=builder.environment();
            env.put("PORT",Integer.toString(prefs.getInt("port",0)));
            env.put("SOLVER_THREADS",Integer.toString(Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()/2))));
            env.put("TOKIO_WORKER_THREADS","2");
            env.put("TMPDIR",getCacheDir().getAbsolutePath());
            env.put("PREFLOP_MAX_ARENA_MB","1250");
            String key=(UUID.randomUUID().toString()+UUID.randomUUID()).replace("-","");
            Process process=builder.start();
            server=process;
            if (closed) { stopServer(); return; }
            OutputStream pipe=process.getOutputStream();
            pipe.write((key+"\n").getBytes(StandardCharsets.US_ASCII));
            pipe.flush();
            try (BufferedReader lines=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8))) {
                String line;
                boolean ready=false;
                while (!closed && (line=lines.readLine())!=null) {
                    Matcher match=READY.matcher(line);
                    if (!ready && match.matches()) {
                        ready=true;
                        int assigned=Integer.parseInt(match.group(1));
                        prefs.edit().putInt("port",assigned).apply();
                        ui.post(()->display(assigned,key));
                    }
                }
            }
            if (!closed) failed("The solver stopped. Reopen it with a smaller tree.");
        } catch (Exception e) {
            if (!closed) failed("Couldn’t start the local ARM64 solver. Check storage and reinstall the full APK.");
        }
    }
    private void failed(String reason) {
        ui.post(()->{
            if (closed) return;
            ui.removeCallbacks(timeout);
            if (web!=null) web.setVisibility(View.GONE);
            status.setText(reason);
        });
    }

    private boolean internal(Uri url) {
        return "http".equals(url.getScheme()) && "127.0.0.1".equals(url.getHost()) && url.getPort()==port;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void display(int assigned,String key) {
        if (closed) return;
        ui.removeCallbacks(timeout);
        port=assigned;
        home="http://127.0.0.1:"+port+"/";
        web=new WebView(this);
        web.setBackgroundColor(Color.rgb(20,20,20));
        WebSettings settings=web.getSettings();
        settings.setUserAgentString(settings.getUserAgentString()+" GTOpenAndroid");
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request) {
                Uri uri=request.getUrl();
                if (internal(uri)) return false;
                if (request.hasGesture() && "https".equals(uri.getScheme())) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW,uri)); }
                    catch (ActivityNotFoundException ignored) {}
                }
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest request) {
                if (internal(request.getUrl())) return null;
                return new WebResourceResponse("text/plain","UTF-8",403,"Offline",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v,ValueCallback<Uri[]> callback,FileChooserParams params) {
                if (chooser!=null) chooser.onReceiveValue(null);
                chooser=callback;
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,params.getMode()==FileChooserParams.MODE_OPEN_MULTIPLE);
                try { startActivityForResult(pick,PICK); }
                catch (ActivityNotFoundException e) { chooser=null; callback.onReceiveValue(null); }
                return true;
            }
        });
        status.setText(R.string.coach_link);
        status.setOnClickListener(v->confirmExit());
        root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        CookieManager cookies=CookieManager.getInstance();
        cookies.setAcceptThirdPartyCookies(web,false);
        cookies.setCookie(home,"gtopen_session="+key+"; Path=/; HttpOnly; SameSite=Strict",ok->{
            if (closed) return;
            if (!ok) { failed("Unable to establish the local solver session."); return; }
            web.loadUrl(home+study());
        });
    }

    private String study() {
        if (!getIntent().getBooleanExtra("board",false)) return "";
        Session session=(Session)getApplication();
        Spot s=session.seen;
        if (s==null || session.replaying() || s.cards.length<5 || session.ending()!=null) return "";
        StringBuilder board=new StringBuilder();
        for (int i=2;i<s.cards.length;i++)
            board.append(Cards.RANK.charAt(s.cards[i]/4)).append(Cards.SUIT.charAt(s.cards[i]%4));
        // Reconstruct the beginning of this street before the BB lead.
        return "#practice="+board+","+Spot.bb(s.pot-s.call)+","+Spot.bb(s.behind);
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=PICK || chooser==null) return;
        ArrayList<Uri> paths=new ArrayList<>();
        if (result==RESULT_OK && data!=null) {
            ClipData clip=data.getClipData();
            if (clip!=null) {
                for (int i=0;i<clip.getItemCount();i++) paths.add(clip.getItemAt(i).getUri());
            } else if (data.getData()!=null) paths.add(data.getData());
        }
        paths.removeIf(u->u==null || !"content".equals(u.getScheme()));
        chooser.onReceiveValue(paths.isEmpty()?null:paths.toArray(new Uri[0]));
        chooser=null;
    }
    private void confirmExit() {
        new AlertDialog.Builder(this).setTitle("Leave the solver?")
                .setMessage("Running solves will stop. Save your work inside GTOpen first.")
                .setNegativeButton("Stay",null).setPositiveButton("Leave",(d,w)->finish()).show();
    }
    @SuppressLint("GestureBackNavigation") // Legacy fallback through API 32. API 33+ registers above.
    @Override public void onBackPressed() { back(); }
    private void back() {
        if (web!=null && web.canGoBack()) web.goBack();
        else if (home!=null) confirmExit();
        else finish();
    }
    private void stopServer() {
        Process process=server;
        if (process!=null) {
            try { process.getOutputStream().close(); } catch (IOException ignored) {}
            process.destroy();
        }
    }
    @Override protected void onDestroy() {
        closed=true;
        ui.removeCallbacks(timeout);
        if (chooser!=null) chooser.onReceiveValue(null);
        if (web!=null) {
            root.removeView(web);
            web.destroy();
        }
        stopServer();
        io.shutdownNow();
        super.onDestroy();
    }
}
