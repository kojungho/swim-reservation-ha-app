package kr.swim.phone;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import org.json.JSONObject;

/** Runs on an isolated test device; does not start a booking. */
public final class PaymentReminderRunner extends Instrumentation {
    private static final String TITLE="다른 앱 사용 중에도 결제창을 열까요?";
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    private AccessibilityNodeInfo find(String text){
        AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
        if(root==null)return null;
        List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByText(text);
        for(AccessibilityNodeInfo node:nodes)if(text.contentEquals(node.getText()==null?"":node.getText()))return node;
        return null;
    }
    private MainActivity launch(){
        return (MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
    private void awaitPrompt()throws Exception{
        long end=SystemClock.elapsedRealtime()+12000;
        while(find(TITLE)==null&&SystemClock.elapsedRealtime()<end)Thread.sleep(100);
        if(find(TITLE)==null)throw new AssertionError("missing permission reminder");
    }
    @Override public void onStart(){
        Bundle result=new Bundle();
        MainActivity activity=null;
        try{
            PhoneReads.testMode=true;
            AppUpdates.source=()->new JSONObject().put("packageId","kr.swim.phone").put("versionCode",BuildConfig.VERSION_CODE).put("versionName",BuildConfig.VERSION_NAME).put("sha256","0".repeat(64)).put("apkUrl","https://github.com/kojungho/swim-reservation-ha-app/releases/download/phone-test/mock.apk");
            Plan plan=Plan.sample();plan.mode="reserve";plan.manualCard=true;
            new PhoneRepository(getTargetContext()).saveDraft(plan.json());
            activity=launch();
            if(Settings.canDrawOverlays(getTargetContext())){
                Thread.sleep(4000);
                if(find(TITLE)!=null)throw new AssertionError("reminder after grant");
            }else{
                awaitPrompt();
                if(!find("나중에").performAction(AccessibilityNodeInfo.ACTION_CLICK))throw new AssertionError("dismiss failed");
                Thread.sleep(3200);
                if(find(TITLE)!=null)throw new AssertionError("repeat in same activity");
                runOnMainSync(activity::finish);waitForIdleSync();
                activity=launch();awaitPrompt();
            }
            result.putString("stream","PASS permission reminder lifecycle");
        }catch(Throwable t){result.putString("stream","FAIL "+t);}
        finally{if(activity!=null)runOnMainSync(activity::finish);}
        finish(result.getString("stream").startsWith("PASS")?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
    }
}
