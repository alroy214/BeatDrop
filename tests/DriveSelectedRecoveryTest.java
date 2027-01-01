package com.alroy.beatdrop;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
public final class DriveSelectedRecoveryTest {
    static final String EMAIL="selected@example.invalid";
    static final byte[] DATA={1,2,3,4};
    static int checks;
    static final class Disk implements DriveSyncQueue.Store {
        byte[] bytes;boolean lose;
        public byte[] read(){return bytes==null?null:bytes.clone();}
        public void write(byte[] data){if(lose)lose=false;else bytes=data.clone();}
    }
    static final class Provider implements DriveVideoUpload.Transport {
        int reads;String owner="exact-owner";
        public DriveVideoUpload.Response exchange(String m,java.net.URI uri,Map<String,String> h,byte[] b){
            if(!m.equals("GET")||!uri.getPath().equals("/drive/v3/about"))throw new AssertionError("Unexpected provider mutation");
            reads++;return new DriveVideoUpload.Response(200,null,null,null,null,null,owner,null,null,false,EMAIL,null,false,null);
        }
    }
    @FunctionalInterface interface Action{void run()throws Exception;}
    static void check(boolean x,String m){if(!x)throw new AssertionError(m);checks++;}
    static void denied(Action a)throws Exception{try{a.run();}catch(IOException good){checks++;return;}throw new AssertionError("Expected denial");}
    static String hash(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    static DriveSyncQueue.Selection video(int i)throws Exception{return new DriveSyncQueue.Selection("content://media/external/video/media/"+i,"clip "+i,hash(DATA),DATA.length,"video/mp4");}
    static DriveSyncQueue.SelectedAttempt capture(DriveSyncQueue q,DriveSyncQueue.FreshSelection fresh)throws IOException{return q.captureSelected(DriveSyncQueue.confirmSelected(fresh));}
    static DriveSyncQueue.Session reserve(DriveSyncQueue q,DriveSyncQueue.SelectedAttempt a,Provider p)throws IOException{return q.reserveSelected(a,EMAIL,p,(v,r)->{});}
    static void noRun(DriveSyncQueue q,DriveSyncQueue.Session session,DriveSyncQueue.Selection v)throws Exception{
        denied(()->q.requireRunAdmission(session,v));
        denied(()->q.runOnce(session,v,new InputStream(){public int read(){throw new AssertionError("Unauthorized stage read");}},
            ()->{throw new AssertionError("Unauthorized journal read");},
            (x,t)->{throw new AssertionError("Unauthorized provider action");}));
    }
    public static void main(String[] args)throws Exception{
        var disk=new Disk();var p=new Provider();var q=new DriveSyncQueue(disk);var v=video(1);
        var opp=new DriveSelectedOpportunity();
        check(opp.opened(v.video(),false)==null&&disk.bytes==null,"Default-off opening initialized state");
        denied(()->q.captureSelected(null));denied(()->DriveSyncQueue.confirmSelected(null));
        var fresh=new DriveSyncQueue.FreshSelection(UUID.randomUUID(),v);
        var stale=capture(q,fresh);var stop=DriveSyncQueue.disconnectTap();stop.close();
        denied(()->reserve(q,stale,p));check(p.reads==0,"Stale consent reached provider");
        var a=capture(q,fresh);denied(()->q.reserveSelected(a,EMAIL,p,(exact,r)->{throw new IOException("Prior journal");}));
        check(p.reads==0&&q.lookupOwned(v.video())==null,"Legacy uncertainty reached provider or reserved");
        denied(()->reserve(q,a,p));
        var s=reserve(q,capture(q,fresh),p);
        check(p.reads==1&&q.selectedLease(s).equals(v),"Exact lease not reserved");
        denied(()->DriveSyncOwnership.route(q,v.video(),()->{throw new AssertionError("Legacy route escaped");},j->{throw new AssertionError("Lease not job");}));
        denied(()->DriveSyncOwnership.cleanup(q,v.video(),()->{throw new AssertionError("Lease removed");}));
        denied(()->q.beginManualRetry(DriveSyncQueue.manualTap(v.video(),true)));
        var reopened=new DriveSyncQueue(disk);var first=opp.networkChanged(v.video(),true);
        check(first!=null&&opp.networkChanged(v.video(),true)==null,"Repeated validated event offered duplicate");
        var pending=reopened.capturePending(first);check(pending.rememberedEmail().equals(EMAIL),"Wrong remembered account");
        denied(()->reopened.capturePending(first));var wrong=new Provider();wrong.owner="different";
        denied(()->reopened.reconnectPending(pending,wrong));denied(()->reopened.reconnectPending(pending,p));
        opp.finished(first);check(opp.opened(v.video(),true)==null,"Same foreground generated duplicate");
        opp.networkChanged(v.video(),false);var second=opp.networkChanged(v.video(),true);
        var authenticated=reopened.reconnectPending(reopened.capturePending(second),p);
        denied(()->reopened.materializeSelected(authenticated,new ByteArrayInputStream(new byte[DATA.length])));
        denied(()->reopened.lookupOwned(v.video()));
        disk.lose=true;denied(()->reopened.materializeSelected(authenticated,new ByteArrayInputStream(DATA)));
        denied(()->reopened.lookupOwned(v.video()));
        var job=reopened.materializeSelected(authenticated,new ByteArrayInputStream(DATA));
        check(job.phase()==DriveSyncQueue.Phase.PENDING&&job.selectedAllocation().equals(fresh.allocation())&&job.ongoingConsent()!=null&&!job.ongoingConsent().equals(fresh.allocation()),"Missing provenance");
        denied(()->reopened.resume(authenticated,v));denied(()->reopened.verifyUploaded(authenticated,v,()->null));
        opp.closed();denied(()->reopened.runOnce(authenticated,v,new ByteArrayInputStream(DATA),()->null,(x,t)->{throw new AssertionError("Stale screen transferred");}));
        var next=reopened.reconnectPending(reopened.capturePending(opp.opened(v.video(),true)),p);
        denied(()->reopened.runOnce(next,v,new ByteArrayInputStream(DATA),()->null,(x,t)->{throw new IOException("Synthetic ambiguous transfer");}));
        check(reopened.lookupOwned(v.video()).phase()==DriveSyncQueue.Phase.REVIEW,"Ambiguity not REVIEW");
        opp.closed();denied(()->reopened.capturePending(opp.opened(v.video(),true)));
        var ordinary=reopened.reconnect(reopened.beginAccountSelection(),p);denied(()->reopened.resume(ordinary,v));
        var action=reopened.beginManualRetry(DriveSyncQueue.manualTap(v.video(),true));
        var explicit=reopened.reconnectManual(action,reopened.lookupOwned(v.video()),EMAIL,p);
        reopened.resume(explicit,v);
        reopened.requireRunAdmission(explicit,v);
        var beforeStopGeneric=reopened.reconnect(reopened.beginAccountSelection(),p);
        noRun(reopened,beforeStopGeneric,v);
        reopened.stopSelected(v.video());
        check(reopened.lookupOwned(v.video()).ongoingConsent()==null&&reopened.lookupOwned(v.video()).phase()==DriveSyncQueue.Phase.PAUSED,"Opt-out failed");
        opp.closed();denied(()->reopened.capturePending(opp.opened(v.video(),true)));
        // Explicit rearm after opt-out may retain PENDING after process death.
        var afterStop=reopened.beginManualRetry(DriveSyncQueue.manualTap(v.video(),true));
        var afterStopManual=reopened.reconnectManual(afterStop,reopened.lookupOwned(v.video()),EMAIL,p);
        reopened.resume(afterStopManual,v);
        reopened.requireRunAdmission(afterStopManual,v);
        var restarted=new DriveSyncQueue(disk);
        var generic=restarted.reconnect(restarted.beginAccountSelection(),p);
        int reads=p.reads;
        noRun(restarted,generic,v);
        denied(()->restarted.resume(generic,v));
        check(p.reads==reads&&restarted.lookupOwned(v.video()).phase()==DriveSyncQueue.Phase.PENDING,
            "Generic reconnect changed selected-origin PENDING");
        noRun(reopened,afterStopManual,v);
        denied(()->restarted.beginManualRetry(DriveSyncQueue.manualTap(v.video(),false)));
        var other=video(9);
        restarted.admit(generic,other);
        var otherAction=restarted.beginManualRetry(DriveSyncQueue.manualTap(other.video(),true));
        var otherSession=restarted.reconnectManual(otherAction,restarted.lookupOwned(other.video()),EMAIL,p);
        noRun(restarted,otherSession,v);
        denied(()->restarted.resume(otherSession,v));
        var again=restarted.beginManualRetry(DriveSyncQueue.manualTap(v.video(),true));
        var exact=restarted.reconnectManual(again,restarted.lookupOwned(v.video()),EMAIL,p);
        restarted.requireRunAdmission(exact,v);
        reads=p.reads;
        denied(()->restarted.runOnce(exact,v,new ByteArrayInputStream(DATA),()->null,(x,t)->{
            DriveSyncQueue.manualTap(other.video(),true);
            DriveVideoUpload.generateId(t);
            throw new AssertionError("Revoked guard returned");
        }));
        check(p.reads==reads,"Superseded affirmative tap reached provider");
        var v2=video(2);var f2=new DriveSyncQueue.FreshSelection(UUID.randomUUID(),v2);
        reserve(reopened,capture(reopened,f2),p);reopened.disconnectOwned(v2.video());
        denied(()->reopened.lookupOwned(v2.video()));
        opp.closed();denied(()->reopened.capturePending(opp.opened(v2.video(),true)));
        var rebound=reserve(reopened,capture(reopened,f2),p);
        check(reopened.selectedLease(rebound).equals(v2),"Exact explicit rebind failed");
        reopened.stopSelected(v2.video());denied(()->reopened.selectedLease(rebound));
        denied(()->reserve(reopened,capture(reopened,new DriveSyncQueue.FreshSelection(fresh.allocation(),video(3))),p));
        var root=Files.createTempDirectory("selected-drive-test").toFile();
        try{
            String key=hash(v.video().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var journal=new File(root,"drive-upload-"+key+".new");Files.write(journal.toPath(),DATA);
            denied(()->DriveSelectedStage.requireNoLegacy(root,key,false));Files.delete(journal.toPath());
            DriveSelectedStage.requireNoLegacy(root,key,false);
            denied(()->DriveSelectedStage.stage(root,key,v,()->new ByteArrayInputStream(new byte[DATA.length])));
            var stage=DriveSelectedStage.stage(root,key,v,()->new ByteArrayInputStream(DATA));
            check(Arrays.equals(DATA,Files.readAllBytes(stage.toPath())),"Exact stage wrong");
            denied(()->DriveSelectedStage.requireNoLegacy(root,key,false));
            DriveSelectedStage.requireNoLegacy(root,key,true);
            check(stage.equals(DriveSelectedStage.stage(root,key,v,()->{throw new AssertionError("Existing stage re-read source");})),"Exact stage recovery failed");
        }finally{for(File f:root.listFiles())Files.deleteIfExists(f.toPath());Files.delete(root.toPath());}
        System.out.println("DriveSelectedRecoveryTest: "+checks+" assertions passed");
    }
}
