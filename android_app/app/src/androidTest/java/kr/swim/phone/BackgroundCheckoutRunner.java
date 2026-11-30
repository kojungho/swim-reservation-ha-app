package kr.swim.phone;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.MutableContextWrapper;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.WebView;

/** Start with another app in front; exercise the handoff without creating an order. */
public final class BackgroundCheckoutRunner extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        CampPhoneEngine[] engine=new CampPhoneEngine[1];
        String[] id=new String[1];
        try{
            boolean permitted=Settings.canDrawOverlays(getTargetContext());
            ActivityMonitor monitor=addMonitor(PaymentActivity.class.getName(),null,false);
            runOnMainSync(()->{
                try{
                    RunContext context=new RunContext(getTargetContext(),1);
                    engine[0]=new CampPhoneEngine(context,new Plan(),false,null);
                    engine[0].web=new WebView(new MutableContextWrapper(context));
                    engine[0].web.loadData("<title>Checkout fixture</title>","text/html","UTF-8");
                    id[0]=PaymentActivity.register(engine[0]);
                }catch(Exception e){throw new IllegalStateException(e);}
            });
            Activity payment=waitForMonitorWithTimeout(monitor,permitted?10000:1500);
            if(permitted){
                long end=android.os.SystemClock.elapsedRealtime()+5000;
                while(payment!=null&&!payment.hasWindowFocus()&&android.os.SystemClock.elapsedRealtime()<end)Thread.sleep(100);
                if(payment==null||!payment.hasWindowFocus())throw new AssertionError("payment screen did not take focus");
                runOnMainSync(()->{if(PaymentActivity.visible(engine[0].web)!=payment)throw new AssertionError("wrong checkout document");});
            }else{
                if(payment!=null)throw new AssertionError("unexpected background launch");
                boolean notified=false;
                for(var entry:getTargetContext().getSystemService(NotificationManager.class).getActiveNotifications())
                    if(entry.getId()==701&&entry.getNotification().contentIntent!=null)notified=true;
                if(!notified)throw new AssertionError("missing checkout fallback");
            }
            result.putString("stream",permitted?"PASS automatic background handoff with original WebView":"PASS notification fallback without permission");
        }catch(Throwable error){result.putString("stream","FAIL "+error);}
        finally{runOnMainSync(()->PaymentActivity.remove(id[0]));}
        finish(result.getString("stream").startsWith("PASS")?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
    }
}
