package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.net.URI;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONObject;
import org.json.JSONException;

/** Private per-video owner capabilities; the public token never authorizes a write. */
final class ResolverStore {
    record Entry(String video,String origin,String token,String secret,boolean reserved,boolean revoked,
                 boolean published,int registrations,Set<String> processed) {
        String url() { return origin+"/v/"+token; }
        Entry state(boolean r,boolean x,boolean p,int count,Set<String> seen) {
            return new Entry(video,origin,token,secret,r,x,p,count,Set.copyOf(seen));
        }
    }
    private final SharedPreferences prefs;
    ResolverStore(Context c) { prefs=c.getSharedPreferences("qr_resolver",Context.MODE_PRIVATE); }
    String origin() { return prefs.getString("origin",""); }
    String createKey() { return prefs.getString("create_key",""); }
    static String validOrigin(String raw) {
        URI uri=URI.create(raw.trim());
        if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getRawUserInfo()!=null
                ||uri.getRawQuery()!=null||uri.getRawFragment()!=null||uri.getPort()!=-1
                ||!(uri.getRawPath().isEmpty()||"/".equals(uri.getRawPath())))
            throw new IllegalArgumentException("Use an HTTPS origin");
        return "https://"+uri.getHost();
    }
    void configure(String origin,String key) {
        String value=validOrigin(origin);
        if(key.length()<32||key.length()>256||!key.matches("[A-Za-z0-9_-]+"))
            throw new IllegalArgumentException("Invalid creation key");
        if(!prefs.edit().putString("origin",value).putString("create_key",key).commit())
            throw new IllegalStateException("Cannot save configuration");
    }
    boolean configured() { return !origin().isEmpty()&&!createKey().isEmpty(); }
    private static String randomToken() {
        byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes);
        return Base64.encodeToString(bytes,Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);
    }
    Entry get(String video) {
        String raw=prefs.getString("entry:"+video,null);
        if(raw==null)return null;
        try {
            JSONObject j=new JSONObject(raw);
            Set<String> processed=new HashSet<>();
            var a=j.optJSONArray("processed");
            if(a!=null)for(int i=0;i<a.length();i++)processed.add(a.getString(i));
            return new Entry(video,j.getString("origin"),j.getString("token"),j.getString("secret"),
                    j.optBoolean("reserved"),j.optBoolean("revoked"),j.optBoolean("published"),
                    j.optInt("registrations"),Set.copyOf(processed));
        } catch(JSONException e){throw new IllegalStateException("Invalid QR record",e);}
    }
    List<Entry> entries() {
        List<Entry> out=new ArrayList<>();
        for(String key:prefs.getAll().keySet())if(key.startsWith("entry:")) {
            Entry e=get(key.substring(6));if(e!=null&&!e.revoked())out.add(e);
        }
        return out;
    }
    Entry create(String video) {
        if(!VideoAttachment.isLocalVideo(video)||!configured())throw new IllegalArgumentException("QR configuration missing");
        synchronized(ResolverStore.class) {
            Entry prior=get(video);
            if(prior!=null&&!prior.revoked())return prior;
            Entry e=new Entry(video,origin(),randomToken(),randomToken(),false,false,false,0,Set.of());
            save(e);return e;
        }
    }
    void save(Entry e) {
        try {
            JSONObject j=new JSONObject();
            j.put("origin",e.origin()).put("token",e.token()).put("secret",e.secret())
                    .put("reserved",e.reserved()).put("revoked",e.revoked()).put("published",e.published())
                    .put("registrations",e.registrations()).put("processed",new org.json.JSONArray(e.processed()));
            if(!prefs.edit().putString("entry:"+e.video(),j.toString()).commit())
                throw new IllegalStateException("Cannot persist QR");
        }catch(JSONException ex){throw new IllegalStateException("Cannot encode QR",ex);}
    }
}
