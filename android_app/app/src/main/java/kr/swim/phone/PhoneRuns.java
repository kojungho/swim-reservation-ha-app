package kr.swim.phone;
import android.content.*;
import org.json.*;
import java.util.*;

/** Five independent schedules. Slot zero retains legacy runs and read-only inspection. */
final class PhoneRuns {
    static final int LIMIT=5;
    static boolean anyActive(Context c){for(int n=0;n<=LIMIT;n++)if(new LocalStore(c,n).active())return true;return false;}
    static boolean executing(Context c){for(int n=0;n<=LIMIT;n++){LocalStore s=new LocalStore(c,n);if(s.active()&&!s.stage().equals("WAITING")&&!s.stage().equals("WATCHING"))return true;}return false;}
    static boolean activePlan(Context c,String id)throws Exception{if(id.isEmpty())return false;for(int n=0;n<=LIMIT;n++){LocalStore s=new LocalStore(c,n);if(s.active()&&id.equals(s.runPlanId()))return true;}return false;}
    static boolean anyUncertain(Context c){for(int n=0;n<=LIMIT;n++)if(new LocalStore(c,n).uncertain())return true;return false;}
    static void acknowledge(Context c){for(int n=0;n<=LIMIT;n++){LocalStore s=new LocalStore(c,n);if(!s.active()){s.acknowledgeReceiptCheck();if(s.stage().equals("CHECK_REQUIRED"))s.state("STOPPED","공식 내역 확인 완료 · 필요하면 직접 다시 시작하세요.",false);}}}
    static int count(Context c)throws Exception{int count=0;for(int n=0;n<=LIMIT;n++){LocalStore s=new LocalStore(c,n);JSONObject run=s.loadDocument("run");if(s.active()&&(run==null||!run.optBoolean("_lookup")))count++;}return count;}
    static boolean legacyUnbound(Context c)throws Exception{LocalStore s=new LocalStore(c,0);JSONObject run=s.loadDocument("run");return s.active()&&run!=null&&!run.optBoolean("_lookup")&&run.optString("_planId").isEmpty();}
    static int allocate(Context c,boolean lookup,String id)throws Exception{
        if(!lookup&&legacyUnbound(c))throw new IllegalStateException("이전 버전 실행을 연결할 수 없습니다. 전체 중지 후 다시 시작하세요.");
        if(!id.isEmpty()){JSONObject history=new LocalStore(c,0).loadDocument("run-history");if(history!=null&&history.has(id))requireRestartable(history.getJSONObject(id));for(int n=0;n<=LIMIT;n++){JSONObject row=record(c,n);if(id.equals(row.optString("planId")))requireRestartable(row);}}
        if(activePlan(c,id))throw new IllegalStateException("이미 진행 중인 일정입니다.");
        if(lookup){if(new LocalStore(c,0).active()||!PhoneSessions.supported()&&anyActive(c))throw new IllegalStateException("진행 중인 조회가 끝난 뒤 다시 시도하세요.");return 0;}
        if(count(c)>=LIMIT)throw new IllegalStateException("동시 진행 일정은 최대 5개입니다.");
        if(!PhoneSessions.supported()){
            if(anyActive(c))throw new IllegalStateException("현재 Android System WebView는 세션 분리를 지원하지 않습니다. WebView를 업데이트한 뒤 여러 일정을 시작하세요.");
            return 0;
        }
        for(int n=1;n<=LIMIT;n++){LocalStore s=new LocalStore(c,n);if(!s.active()&&!s.uncertain())return n;}
        for(int n=1;n<=LIMIT;n++)if(!new LocalStore(c,n).active())return n;
        throw new IllegalStateException("모든 예약 세션이 진행 중입니다.");
    }
    static void requireRestartable(JSONObject row){if(row.optString("stage").equals("CHECK_REQUIRED")||row.optBoolean("uncertain")||java.util.Set.of("SUCCESS","PARTIAL").contains(row.optString("stage")))throw new IllegalStateException("완료 또는 제출 결과 확인이 필요한 일정입니다. 공식 내역을 확인한 뒤 필요한 항목만 새 일정으로 등록하세요.");}
    static final class PendingReview extends IllegalStateException {
        final int slot;
        final long updated;
        final boolean active;
        final String stay;
        final String archivedKey;
        PendingReview(int slot, LocalStore store, Plan prior) {
            this(slot,store,prior,null);
        }
        PendingReview(int slot, LocalStore store, Plan prior,String archivedKey) {
            super("겹치는 예약의 이전 제출 결과가 미확인입니다. 공식 내역을 먼저 확인하세요.");
            this.archivedKey=archivedKey;
            this.slot=slot;
            updated=store.heartbeat();
            active=archivedKey==null&&store.active();
            stay=prior.date+" · "+prior.nights+"박 · "+prior.rooms;
        }
        boolean clearAfterReview(Context context) {
            LocalStore store=new LocalStore(context,slot);
            if(archivedKey!=null){
                try{
                    JSONObject pending=store.loadDocument("pending-submissions");
                    if(pending==null||!pending.has(archivedKey))return false;
                    String id=pending.getJSONObject(archivedKey).optString("_planId");
                    LocalStore global=new LocalStore(context,0);
                    JSONObject history=global.loadDocument("run-history");
                    JSONObject row=history==null?null:history.optJSONObject(id);
                    if(row!=null&&row.optBoolean("uncertain")&&!Set.of("SUCCESS","PARTIAL").contains(row.optString("stage"))){
                        row.put("uncertain",false).put("stage","STOPPED").put("message","이전 예약 확인 완료");
                        global.saveDocument("run-history",history);
                    }
                    pending.remove(archivedKey);
                    store.saveDocument("pending-submissions",pending);
                    return true;
                }catch(Exception e){return false;}
            }
            if(active||store.active()||!store.uncertain()||store.heartbeat()!=updated)return false;
            store.acknowledgeReceiptCheck();
            if(store.stage().equals("CHECK_REQUIRED"))store.state("STOPPED","공식 내역 확인 후 재예약 잠금을 해제했습니다.",false);
            return true;
        }
    }
    static void guardUncertain(Context c,Plan plan)throws Exception{
        for(int n=0;n<=LIMIT;n++){
            LocalStore store=new LocalStore(c,n);
            if(store.uncertain()){
                Plan prior=store.load("run");
                if(overlaps(plan,prior))throw new PendingReview(n,store,prior);
            }
            JSONObject saved=store.loadDocument("pending-submissions");
            if(saved==null)continue;
            for(Iterator<String> keys=saved.keys();keys.hasNext();){
                String key=keys.next();
                Plan prior=Plan.from(saved.getJSONObject(key));
                if(overlaps(plan,prior))throw new PendingReview(n,store,prior,key);
            }
        }
    }
    static void preservePending(LocalStore store)throws Exception{
        if(!store.uncertain())return;
        if(store.active())throw new IllegalStateException("진행 중인 예약은 완료된 뒤 다시 시도하세요.");
        JSONObject prior=store.loadDocument("run");
        if(prior==null)throw new IllegalStateException("이전 제출 내역을 확인하세요.");
        JSONObject saved=store.loadDocument("pending-submissions");
        if(saved==null)saved=new JSONObject();
        String key=UUID.randomUUID().toString();
        saved.put(key,prior);
        store.saveDocument("pending-submissions",saved);
        store.acknowledgeReceiptCheck();
    }
    private static boolean overlaps(Plan plan,Plan old)throws Exception{
        java.time.LocalDate a=java.time.LocalDate.parse(plan.date),b=java.time.LocalDate.parse(old.date);
        if(!a.isBefore(b.plusDays(old.nights))||!b.isBefore(a.plusDays(plan.nights)))return false;
        Set<String> phones=targets(plan,false),rooms=targets(plan,true);
        phones.retainAll(targets(old,false));rooms.retainAll(targets(old,true));
        return !phones.isEmpty()&&!rooms.isEmpty();
    }
    private static Set<String> targets(Plan p,boolean rooms)throws Exception{
        Set<String> values=new HashSet<>();if(rooms)values.addAll(p.priorities());else if(!p.phone.isEmpty())values.add(p.phone);
        for(int i=0;i<p.people.length();i++){JSONObject person=p.people.getJSONObject(i);if(rooms)for(String room:person.optString("rooms").split("[,\\n]")){if(!room.trim().isEmpty())values.add(room.trim());}else if(!person.optString("phone").isEmpty())values.add(person.optString("phone"));}return values;
    }
    static JSONObject record(Context c,int slot)throws Exception{
        LocalStore s=new LocalStore(c,slot);JSONObject run=s.loadDocument("run");
        return new JSONObject().put("slot",slot).put("planId",run==null?"":run.optString("_planId")).put("trigger",run==null?0:run.optLong("trigger")).put("lookup",run!=null&&run.optBoolean("_lookup")).put("stage",s.stage()).put("message",s.message()).put("active",s.active()).put("uncertain",s.uncertain()).put("updated",s.heartbeat());
    }
    static synchronized void archive(Context c,int slot)throws Exception{
        JSONObject previous=record(c,slot);String id=previous.optString("planId");if(id.isEmpty())return;
        LocalStore global=new LocalStore(c,0);JSONObject history=global.loadDocument("run-history");if(history==null)history=new JSONObject();history.put(id,previous);
        while(history.length()>20){String oldest=null;long time=Long.MAX_VALUE;for(Iterator<String> keys=history.keys();keys.hasNext();){String key=keys.next();long updated=history.getJSONObject(key).optLong("updated");if(updated<time){time=updated;oldest=key;}}if(oldest==null)break;history.remove(oldest);}
        global.saveDocument("run-history",history);
    }
    static synchronized JSONObject snapshot(Context c)throws Exception{
        JSONObject history=new LocalStore(c,0).loadDocument("run-history");if(history==null)history=new JSONObject();
        JSONObject main=record(c,0);StringBuilder logs=new StringBuilder();
        for(int n=0;n<=LIMIT;n++){
            LocalStore s=new LocalStore(c,n);JSONObject row=record(c,n);String id=row.optString("planId");
            if(!id.isEmpty()&&(!history.has(id)||history.getJSONObject(id).optLong("updated")<=row.optLong("updated")))history.put(id,row);
            if(row.optBoolean("active")&&(!main.optBoolean("active")||priority(row)>priority(main))||!main.optBoolean("active")&&row.optLong("updated")>main.optLong("updated"))main=row;
            if(!s.log().isEmpty())logs.append("[세션 ").append(n).append("]\n").append(s.log());
        }
        JSONArray records=new JSONArray();for(Iterator<String> keys=history.keys();keys.hasNext();)records.put(history.get(keys.next()));
        return new JSONObject(main.toString()).put("runPlanId",main.optString("planId")).put("runTrigger",main.optLong("trigger")).put("runLookup",main.optBoolean("lookup")).put("active",anyActive(c)).put("activeCount",count(c)).put("capacity",PhoneSessions.supported()?LIMIT:1).put("multiProfile",PhoneSessions.supported()).put("executing",executing(c)).put("inspectBusy",new LocalStore(c,0).active()).put("uncertain",anyUncertain(c)).put("runs",records).put("legacyUnbound",legacyUnbound(c)).put("log",logs.toString());
    }
    private static int priority(JSONObject r){if(r.optBoolean("lookup"))return 0;return r.optString("stage").equals("SUBMITTING")?3:r.optString("stage").equals("WAITING")||r.optString("stage").equals("WATCHING")?1:2;}
    static void reschedule(Context c)throws Exception{for(int n=0;n<=LIMIT;n++){LocalStore s=new LocalStore(c,n);if(s.active()&&s.stage().equals("WAITING")){AlarmReceiver.schedule(c,s.load("run").trigger,n);PreflightReceiver.arm(c,n);}}}
    static void reconcile(Context c){for(int n=0;n<=LIMIT;n++){ResultStatus.repairLegacyResult(c,n);LocalStore s=new LocalStore(c,n);if(s.active()&&!s.stage().equals("WAITING")&&!(s.stage().equals("WATCHING")&&RecoveryReceiver.RESTORED_WATCH.equals(s.message())&&s.watchDueElapsed()>0&&!s.uncertain()&&AlarmReceiver.permitted(c))&&!ReservationService.alive(n)&&!PhoneInspection.alive(n)&&System.currentTimeMillis()-s.heartbeat()>10000)s.state(s.uncertain()?"CHECK_REQUIRED":"STOPPED","실행 서비스 종료 확인 · 자동 재제출 없이 중지",false);}}
}
