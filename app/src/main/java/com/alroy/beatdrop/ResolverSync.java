package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import java.util.HashSet;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** The owner app publishes and ingests registrations; remote service never sends WhatsApp. */
public final class ResolverSync extends Worker {
    private static final Object LOCK=new Object();
    public ResolverSync(Context context,WorkerParameters params){super(context,params);}
    static void schedule(Context context) {
        if(new ResolverStore(context).entries().isEmpty())return;
        Constraints online=new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        WorkManager work=WorkManager.getInstance(context);
        work.enqueueUniquePeriodicWork("beatdrop-qr-poll",ExistingPeriodicWorkPolicy.KEEP,
                new PeriodicWorkRequest.Builder(ResolverSync.class,15,TimeUnit.MINUTES).setConstraints(online).build());
        work.enqueueUniqueWork("beatdrop-qr-now",ExistingWorkPolicy.KEEP,
                new OneTimeWorkRequest.Builder(ResolverSync.class).setConstraints(online).build());
    }
    @Override public Result doWork() {
        boolean failed=false;
        try{
            for(ResolverStore.Entry entry:new ResolverStore(getApplicationContext()).entries()){
                if(isStopped())return Result.retry();
                try{sync(getApplicationContext(),entry.video());}catch(Exception e){failed=true;}
            }
            return failed?Result.retry():Result.success();
        }catch(RuntimeException e){return Result.retry();}
    }
    static ResolverStore.Entry reserve(Context context,String video)throws Exception{
        synchronized(LOCK){
            ResolverStore store=new ResolverStore(context);
            ResolverStore.Entry e=store.create(video);
            if(!e.reserved()){
                if(!store.origin().equals(e.origin()))throw new IllegalStateException("Resolver origin changed");
                ResolverClient.call(e,"reserve",store.createKey(),null);
                e=e.state(true,false,false,0,e.processed());store.save(e);
            }
            return e;
        }
    }
    private static SharedPreferences driveLinks(Context context) {
        return context.getSharedPreferences("drive_qr_links", Context.MODE_PRIVATE);
    }
    static boolean attachDriveToPendingQr(Context context,String video,String link) {
        String accepted=VideoDeliveryLink.requireDrive(link);
        synchronized(LOCK){
            ResolverStore.Entry e=new ResolverStore(context).get(video);
            if(e==null||e.revoked()||!e.reserved()||e.published())return false;
            if(!new PhotosLinkStore(context).get(video).isEmpty())return false;
            SharedPreferences links=driveLinks(context);
            String previous=links.getString(e.token(),null);
            if(previous!=null&&!previous.equals(accepted))return false;
            if(!links.edit().putString(e.token(),accepted).commit())return false;
        }
        schedule(context);
        return true;
    }
    static ResolverStore.Entry sync(Context context,String video)throws Exception{
        synchronized(LOCK){
            ResolverStore store=new ResolverStore(context);ResolverStore.Entry e=store.get(video);
            if(e==null||e.revoked()||!e.reserved())return e;
            String link=driveLinks(context).getString(e.token(),"");
            if(link.isEmpty())link=new PhotosLinkStore(context).get(video);
            JSONObject state=link.isEmpty()
                    ?ResolverClient.call(e,"owner","",null):ResolverClient.call(e,"publish","",link);
            JSONArray numbers=state.optJSONArray("recipients");
            if(numbers==null||numbers.length()>50)throw new IllegalStateException("Invalid registrations");
            var processed=new HashSet<>(e.processed());
            if(!link.isEmpty()){
                for(int i=0;i<numbers.length();i++){
                    String phone="+"+WhatsAppRecipient.digits(numbers.getString(i));
                    if(processed.contains(phone))continue;
                    String message=new MessageStore(context).render(video,link);
                    new DeliveryStore(context).add(new Delivery.Item(video,phone,link,message,Delivery.State.READY));
                    // Record each completed handoff durably before processing the next.
                    processed.add(phone);
                    e=e.state(true,false,true,numbers.length(),processed);store.save(e);
                }
            }
            e=e.state(true,false,state.optBoolean("ready"),numbers.length(),processed);store.save(e);
            return e;
        }
    }
    static void revoke(Context context,String video)throws Exception{
        synchronized(LOCK){
            ResolverStore store=new ResolverStore(context);ResolverStore.Entry e=store.get(video);
            if(e==null||e.revoked())return;
            if(e.reserved())ResolverClient.call(e,"revoke","",null);
            store.save(e.state(e.reserved(),true,false,0,e.processed()));
            driveLinks(context).edit().remove(e.token()).apply();
        }
    }
}
