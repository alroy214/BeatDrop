package com.alroy.beatdrop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URL;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.json.JSONException;

final class ResolverClient {
    private ResolverClient() {}
    static JSONObject call(ResolverStore.Entry entry,String action,String createKey,String link)
            throws IOException,JSONException {
        String origin=ResolverStore.validOrigin(entry.origin());
        if(!entry.token().matches("[A-Za-z0-9_-]{43}"))throw new IOException("Invalid token");
        HttpURLConnection conn=(HttpURLConnection)new URL(origin+"/api/"+action+"/"+entry.token()).openConnection();
        conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(8000);conn.setReadTimeout(8000);
        conn.setRequestProperty("X-BeatDrop-Owner",entry.secret());
        try {
            if(!"owner".equals(action)) {
                conn.setRequestMethod("POST");conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type","application/json");
                if("reserve".equals(action))conn.setRequestProperty("X-BeatDrop-Create",createKey);
                JSONObject data=new JSONObject();
                if("publish".equals(action))data.put("link",VideoDeliveryLink.validate(link));
                byte[] payload=data.toString().getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(payload.length);
                try(var out=conn.getOutputStream()){out.write(payload);}
            }
            int status=conn.getResponseCode();
            if(status!=200)throw new IOException("Resolver response "+status);
            try(var in=conn.getInputStream();var out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];int n;
                while((n=in.read(buffer))!=-1){if(out.size()+n>65536)throw new IOException("Response too large");out.write(buffer,0,n);}
                return new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
            }
        }finally{conn.disconnect();}
    }
}
