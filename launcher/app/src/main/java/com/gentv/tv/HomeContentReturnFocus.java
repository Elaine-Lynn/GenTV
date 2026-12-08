package com.gentv.tv;

/** Keeps a pending selection only while returning from the action that opened it. */
final class HomeContentReturnFocus {
    static final class Selection {
        final String id,activity,action;
        Selection(String id,String activity,String action){this.id=id;this.activity=activity;this.action=action;}
    }
    private String source, identity;
    private Selection item;
    private boolean left;
    private long deadline;

    void prepare(String source,String identity,String item,String activity,String action) {
        this.source=source;this.identity=identity;this.item=new Selection(item,activity,action);left=false;deadline=0;
    }
    void leftWindow(){if(source!=null)left=true;}
    void sourceChanged(String next){if(source!=null&&!source.equals(next))clear();}
    Selection candidate(String source,String identity,boolean onSourceTile,long now) {
        if(!left)return null;
        if(!onSourceTile||this.source==null||!this.source.equals(source)
                ||this.identity==null||!this.identity.equals(identity)){clear();return null;}
        if(deadline==0)deadline=now+30_000;
        if(now>=deadline){clear();return null;}
        return item;
    }
    void clear(){source=null;identity=null;item=null;left=false;deadline=0;}
}
