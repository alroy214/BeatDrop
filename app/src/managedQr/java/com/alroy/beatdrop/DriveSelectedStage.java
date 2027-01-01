package com.alroy.beatdrop;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Exact private stage under Activity and shared ownership locks. No media enumeration. */
final class DriveSelectedStage {
    @FunctionalInterface interface Source {InputStream open()throws IOException;}
    private static File target(File root,String key)throws IOException{
        if(key==null||!key.matches("[0-9a-f]{64}"))throw new IOException("Invalid exact stage key");
        return new File(root,"drive-video-"+key);
    }
    static void requireNoLegacy(File root,String key,boolean exactLease)throws IOException{
        File stage=target(root,key),journal=new File(root,"drive-upload-"+key);
        if(journal.exists()||new File(journal+".bak").exists()||new File(journal+".new").exists()
                ||(!exactLease&&(stage.exists()||new File(stage+".tmp").exists())))
            throw new IOException("Existing recovery is not pristine; review required");
    }
    static File stage(File root,String key,DriveSyncQueue.Selection exact,Source source)throws IOException{
        File stage=target(root,key),tmp=new File(stage+".tmp");
        if(stage.exists()){verify(stage,exact);return stage;}
        if(tmp.exists()){
            // Only a previously established exact lease can reach this method.
            boolean complete=false;try{verify(tmp,exact);complete=true;}catch(IOException incomplete){if(Thread.currentThread().isInterrupted())throw incomplete;}
            if(complete){publish(tmp,stage);return stage;}
            if(!tmp.delete())throw new IOException("Interrupted exact stage needs review");
        }
        File[] files=root.listFiles((dir,name)->name.startsWith("drive-video-"));
        if(files==null)throw new IOException("Private staging capacity unavailable");
        long occupied=0,total=DriveSyncQueue.MAX_VIDEO_BYTES*2;
        for(File f:files){
            if(!f.isFile()||f.length()>total-occupied)throw new IOException("Private staging capacity exceeded");
            occupied+=f.length();
        }
        if(exact.size()>total-occupied)throw new IOException("Private staging capacity exceeded");
        boolean complete=false;
        try(InputStream in=source.open();FileOutputStream out=new FileOutputStream(tmp)){
            if(in==null)throw new IOException("Exact selected source unavailable");
            transfer(in,out,exact);out.getFD().sync();complete=true;
        }finally{if(!complete)tmp.delete();}
        publish(tmp,stage);return stage;
    }
    private static void verify(File f,DriveSyncQueue.Selection expected)throws IOException{
        if(!f.isFile()||f.length()!=expected.size())throw new IOException("Exact selected stage unavailable");
        try(InputStream in=new FileInputStream(f)){transfer(in,null,expected);}
    }
    private static void transfer(InputStream in,FileOutputStream out,DriveSyncQueue.Selection expected)throws IOException{
        MessageDigest digest;
        try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IOException(e);}
        long total=0;byte[] buffer=new byte[65536];
        for(int n;(n=in.read(buffer))!=-1;){
            if(Thread.currentThread().isInterrupted()||n==0)throw new IOException("Selected stage interrupted");
            total+=n;if(total>expected.size())throw new IOException("Selected file changed");
            digest.update(buffer,0,n);if(out!=null)out.write(buffer,0,n);
        }
        StringBuilder hex=new StringBuilder(64);
        for(byte b:digest.digest())hex.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        if(total!=expected.size()||!expected.digest().equals(hex.toString()))throw new IOException("Selected file fingerprint changed");
    }
    private static void publish(File tmp,File stage)throws IOException{
        if(stage.exists()||!tmp.setReadOnly()||!tmp.renameTo(stage))throw new IOException("Cannot publish exact stage");
    }
}
