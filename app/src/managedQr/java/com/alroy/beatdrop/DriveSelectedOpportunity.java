package com.alroy.beatdrop;

/** Coalesces exact visible-video foreground/network edges. No scheduler or polling. */
final class DriveSelectedOpportunity {
    private Ticket active;
    private String video;
    private boolean foreground,validated;
    private long generation;
    static final DriveSelectedOpportunity SCREEN=new DriveSelectedOpportunity();
    static final class Ticket {
        private final DriveSelectedOpportunity origin;
        private final String video;
        private final long generation;
        private boolean claimed;
        private Ticket(DriveSelectedOpportunity origin,String video,long generation){
            this.origin=origin;this.video=video;this.generation=generation;
        }
        String video(){return video;}
        boolean valid(){return origin.valid(this);}
        boolean claim(){return origin.claim(this);}
    }
    synchronized Ticket opened(String selected,boolean networkValidated){
        if(!VideoAttachment.isLocalVideo(selected)){closed();return null;}
        if(foreground&&selected.equals(video))return networkChanged(selected,networkValidated);
        closed();foreground=true;video=selected;validated=networkValidated;return offer();
    }
    synchronized Ticket networkChanged(String selected,boolean networkValidated){
        if(!foreground||!java.util.Objects.equals(video,selected)){closed();return null;}
        if(!networkValidated){if(validated){active=null;generation++;}validated=false;return null;}
        if(validated)return null;
        validated=true;return offer();
    }
    synchronized void finished(Ticket ticket){if(active==ticket)active=null;}
    synchronized void closed(){generation++;active=null;foreground=false;validated=false;video=null;}
    private Ticket offer(){if(!foreground||!validated||active!=null)return null;active=new Ticket(this,video,generation);return active;}
    private synchronized boolean valid(Ticket ticket){return ticket!=null&&ticket==active&&foreground&&validated&&ticket.generation==generation;}
    private synchronized boolean claim(Ticket ticket){if(!valid(ticket)||ticket.claimed)return false;ticket.claimed=true;return true;}
}
