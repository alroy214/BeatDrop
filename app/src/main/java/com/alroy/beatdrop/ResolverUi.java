package com.alroy.beatdrop;

import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

final class ResolverUi {
    private ResolverUi() {}
    static void settings(AppCompatActivity a){
        ResolverStore store=new ResolverStore(a);
        LinearLayout content=MaterialUi.column(a);
        EditText origin=new EditText(a);origin.setSingleLine(true);origin.setHint("https://your-resolver.example");
        origin.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);origin.setText(store.origin());
        EditText key=new EditText(a);key.setSingleLine(true);key.setHint(R.string.resolver_key);
        key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);key.setText(store.createKey());
        content.addView(origin);content.addView(key);
        var dialog=new MaterialAlertDialogBuilder(a).setTitle(R.string.resolver_settings)
                .setMessage(R.string.resolver_settings_help).setView(content)
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(d->dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v->{try{store.configure(origin.getText().toString(),key.getText().toString());
                    dialog.dismiss();ResolverSync.schedule(a);}catch(RuntimeException e){origin.setError(a.getString(R.string.resolver_invalid));}}));
        dialog.show();
    }
    static void manage(AppCompatActivity a,String video){
        ResolverStore store=new ResolverStore(a);
        ResolverStore.Entry e=store.get(video);
        if(e==null||e.revoked()){
            if(!store.configured()){
                new MaterialAlertDialogBuilder(a).setTitle(R.string.qr_dynamic)
                        .setMessage(R.string.resolver_not_configured).setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(R.string.resolver_settings,(d,w)->settings(a)).show();return;
            }
            new MaterialAlertDialogBuilder(a).setTitle(R.string.qr_dynamic)
                    .setMessage(R.string.resolver_create_help).setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.resolver_create,(d,w)->run(a,()->{
                        ResolverSync.reserve(a.getApplicationContext(),video);
                        ResolverSync.sync(a.getApplicationContext(),video);ResolverSync.schedule(a);
                    },()->manage(a,video))).show();return;
        }
        if(!e.reserved()){
            run(a,()->{ResolverSync.reserve(a.getApplicationContext(),video);
                ResolverSync.sync(a.getApplicationContext(),video);ResolverSync.schedule(a);},()->manage(a,video));return;
        }
        new MaterialAlertDialogBuilder(a).setTitle(R.string.qr_dynamic)
                .setMessage(a.getString(R.string.resolver_status,e.registrations(),
                        a.getString(e.published()?R.string.resolver_ready:R.string.resolver_pending)))
                .setNegativeButton(R.string.resolver_revoke,(d,w)->new MaterialAlertDialogBuilder(a)
                        .setTitle(R.string.resolver_revoke).setMessage(R.string.resolver_revoke_help)
                        .setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(R.string.resolver_revoke,(dd,ww)->run(a,()->ResolverSync.revoke(a.getApplicationContext(),video),()->{})).show())
                .setNeutralButton(R.string.resolver_sync,(d,w)->run(a,()->ResolverSync.sync(a.getApplicationContext(),video),()->manage(a,video)))
                .setPositiveButton(R.string.qr_dynamic,(d,w)->run(a,()->ResolverSync.sync(a.getApplicationContext(),video),()->{
                    ResolverStore.Entry fresh=new ResolverStore(a).get(video);
                    if(fresh!=null&&fresh.reserved()&&!fresh.revoked())QrPreview.showDynamic(a,fresh.url());
                })).show();
    }
    private interface Job{void run()throws Exception;}
    private static void run(AppCompatActivity a,Job job,Runnable done){
        Toast.makeText(a,R.string.resolver_sync,Toast.LENGTH_SHORT).show();
        new Thread(()->{try{job.run();a.runOnUiThread(()->{if(!a.isFinishing()&&!a.isDestroyed())done.run();});}
            catch(Exception e){a.runOnUiThread(()->{if(!a.isFinishing())Toast.makeText(a,R.string.resolver_failed,Toast.LENGTH_LONG).show();});}},"beatdrop-qr").start();
    }
}
