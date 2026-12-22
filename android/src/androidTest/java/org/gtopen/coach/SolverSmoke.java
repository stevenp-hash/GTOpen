package org.gtopen.coach;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.view.*;
import android.webkit.WebView;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Instrumentation for a clean test device. Uses the packaged UI, cookie, native process and API. */
public final class SolverSmoke extends Instrumentation {
    private Activity solver;
    private static WebView find(View v) {
        if (v instanceof WebView browser) return browser;
        if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) {
            WebView browser=find(g.getChildAt(i));
            if (browser!=null) return browser;
        }
        return null;
    }

    private String js(String expr) throws Exception {
        AtomicReference<String> value=new AtomicReference<>("null");
        CountDownLatch done=new CountDownLatch(1);
        runOnMainSync(()->{
            WebView view=find(solver.getWindow().getDecorView());
            if (view==null) { done.countDown(); return; }
            view.evaluateJavascript(expr,s->{ value.set(s); done.countDown(); });
        });
        if (!done.await(20,TimeUnit.SECONDS)) throw new AssertionError("WebView did not respond");
        return value.get();
    }

    @Override public void onCreate(Bundle b) { super.onCreate(b); start(); }
    @Override public void onStart() {
        Bundle results=new Bundle();
        try {
            Activity coach=startActivitySync(new Intent(getTargetContext(),CoachActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Session session=(Session)coach.getApplication();
            AtomicReference<Boolean> ready=new AtomicReference<>(false);
            for (int i=0;i<120 && !ready.get();i++) {
                Thread.sleep(250);
                runOnMainSync(()->ready.set(session.result!=null && session.seen!=null));
            }
            if (!ready.get()) throw new AssertionError("OCR or coach failed");
            solver=startActivitySync(new Intent(getTargetContext(),SolverActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            for (int i=0;i<120;i++) {
                if ("6".equals(js("document.querySelectorAll('#tabs .tab').length"))) break;
                if (i==119) throw new AssertionError("Solver workspace did not appear");
                Thread.sleep(500);
            }
            js("""
                (async()=>{
                  const api=async(route,body)=>{
                    const r=await fetch('/api/'+route,body===undefined?{}:{
                      method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
                    if(!r.ok) throw Error(route+' '+r.status+' '+await r.text());
                    return r.json();
                  };
                  try {
                    const version=await api('version');
                    const nets=await api('preflop/leafnets');
                    if(!JSON.stringify(nets).includes('v4')) throw Error('Missing networks');
                    const menu=Array(3).fill({bet:'50%',raise:'',donk:''});
                    await api('spot',{board:'Ks7h2d8c3s',range_oop:'AA,QQ,AKs',range_ip:'KK,JJ,AQs',
                        starting_pot:6,effective_stack:15,max_raises:0,oop:menu,ip:menu});
                    await api('solve',{max_iterations:10,target_exploit_pct:0.01});
                    for(let n=0;n<100;n++){
                      const st=await api('status');
                      if(st.state==='done'&&st.iteration>0){
                        const node=await api('node',{path:[]});
                        if(node.actions.length<2) throw Error('No actions');
                        window.smoke='PASS '+st.iteration+' iterations, '+node.actions.length+' actions';
                        return;
                      }
                      if(st.error) throw Error(st.error);
                      await new Promise(resolve=>setTimeout(resolve,100));
                    }
                    throw Error('No result');
                  } catch(e) {window.smoke='FAILED '+e.message}
                })();true
                """);
            String answer="null";
            for(int i=0;i<80 && "null".equals(answer);i++) {
                Thread.sleep(300); answer=js("window.smoke||null");
            }
            if (!answer.contains("PASS")) throw new AssertionError(answer);
            results.putString("solver",answer);
            finish(Activity.RESULT_OK,results);
        } catch (Throwable failure) {
            results.putString("failure",failure.toString());
            finish(Activity.RESULT_CANCELED,results);
        }
    }
}
