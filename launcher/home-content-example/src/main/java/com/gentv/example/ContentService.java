package com.gentv.example;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import org.json.JSONArray;
import org.json.JSONObject;

/** GHCP 1 public offline sample. NEVER expose personal data using this sample's public-data policy. */
public final class ContentService extends Service {
    private HandlerThread thread;
    private Messenger messenger;
    private Handler incoming;
    private Messenger callback;
    private int requestToken;
    /**
     * Requests answered since the mode last changed: LayoutGallery's refreshing page draws from it. Kept in
     * preferences, because a host binds anew for every request and this service does not live from one to the next.
     */
    private int tick(){
        android.content.SharedPreferences prefs=getSharedPreferences("example",MODE_PRIVATE);
        int tick=prefs.getInt("ticks",0);prefs.edit().putInt("ticks",tick+1).apply();return tick;
    }
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener changed=(prefs,key)->{
        if("mode".equals(key)&&incoming!=null)incoming.post(this::invalidate);
    };
    private void invalidate(){
        if(callback==null)return;
        try{Message invalidate=Message.obtain(null,3);invalidate.arg1=requestToken;callback.send(invalidate);}catch(Exception ignored){}
    }
    @Override public void onCreate(){super.onCreate();thread=new HandlerThread("example-content");thread.start();
        incoming=new Handler(thread.getLooper(),request->{
            if(request.what!=1||request.replyTo==null)return true;
            String callerPackage = HomeHostTrust.resolveTrustedHostPackage(this, request.sendingUid);
            if (callerPackage == null) return true;
            try {
                if(request.getData().getInt("protocolMajor")!=1)return true;
                // This sample uses android.resource URIs. For a public image from your provider,
                // grantUriPermission(callerPackage, imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                // Revoke the grant when no longer needed. Private images require separate authorization.
                callback=request.replyTo;requestToken=request.arg1;
                String mode=getSharedPreferences("example",MODE_PRIVATE).getString("mode","summary");
                if(mode.equals("timeout"))return true;
                // Optional capability: only a host that sends layout >= 1 draws a layout. Older hosts get the media row.
                boolean wantsLayout=mode.equals("layout")||mode.equals("layout_shelf")||LayoutGallery.has(mode);
                boolean layout=wantsLayout&&request.getData().getInt("layout",0)>=1;
                if(wantsLayout&&!layout)mode="media_row";
                JSONObject snapshot=new JSONObject().put("protocolMajor",1).put("snapshotId",mode+"-1")
                        .put("template",mode.equals("media_row")?"media_row":mode.equals("feature")?"feature":"summary")
                        .put("privacy","public").put("ttlSeconds",30).put("title","今天，也有好心情")
                        .put("subtitle","离线协议示例 · 此处不读取任何个人信息");
                JSONArray items=new JSONArray();
                String target=getPackageName()+"/com.gentv.example.ExampleActivity";
                if(layout){
                    // The actions are on the layout's nodes, so "items" stays empty.
                    Bundle canvas=request.getData();
                    int tick=LayoutGallery.has(mode)?tick():0;
                    snapshot.put("template","layout").put("title","自定义布局示例")
                            .put("layout",LayoutGallery.has(mode)?LayoutGallery.build(mode,getPackageName(),canvas.getInt("layoutWidthDp",0),canvas.getInt("layoutHeightDp",0),tick)
                            :mode.equals("layout_shelf")?shelf(target,canvas.getInt("layoutHeightDp",0))
                            :layout(target,canvas.getInt("layoutHeightDp",0)));
                    // A page that changes on every request: a short lifetime makes the host ask again while it is shown.
                    if(mode.equals("layout_live"))snapshot.put("snapshotId","layout_live-"+tick).put("ttlSeconds",3);
                }else if(mode.equals("media_row")){
                    snapshot.put("title","接着看 · 六张示例卡片");
                    for(int i=0;i<6;i++)items.put(new JSONObject().put("id","film-"+i).put("title","山与海 · "+(i+1)).put("subtitle","第 "+(i+1)+" 集 · 离线示例")
                            .put("image",resource()).put("progress",(i+1)/7.0).put("activity",target).put("actionId","episode-"+i));
                }else if(mode.equals("feature")){
                    snapshot.put("title","留住这一刻").put("subtitle","原创几何画 · 可选背景异步显示").put("background",resource());
                    items.put(new JSONObject().put("id","photo").put("title","山川之间").put("image",resource()).put("activity",target).put("actionId","album"));
                }else if(!mode.equals("empty")){
                    // Glanceable summary: display-only, so it never takes focus (GHCP 1, development guide 9.1).
                    items.put(new JSONObject().put("id","temperature").put("title","18°").put("subtitle","多云 · 演示数据"));
                    items.put(new JSONObject().put("id","air").put("title","优良").put("subtitle","空气质量 · 演示数据"));
                    items.put(new JSONObject().put("id","wind").put("title","12 km/h").put("subtitle","风速 · 演示数据"));
                    if(mode.equals("background_failure"))snapshot.put("background","android.resource://"+getPackageName()+"/0");
                }
                snapshot.put("items",items);
                if(mode.equals("expiry"))snapshot.put("ttlSeconds",1);
                if(mode.equals("refresh"))snapshot.put("ttlSeconds",3);
                if(mode.equals("foreign_action"))items.getJSONObject(0).put("activity","com.android.settings/.Settings");
                Message response=Message.obtain(null,2);response.arg1=request.arg1;
                Bundle data=new Bundle();data.putString("snapshot",mode.equals("invalid")?"{ invalid":snapshot.toString());response.setData(data);
                request.replyTo.send(response);
            }catch(Exception ignored){/* Host times out safely. */}
            return true;
        });
        messenger=new Messenger(incoming);
        getSharedPreferences("example",MODE_PRIVATE).registerOnSharedPreferenceChangeListener(changed);
    }
    private static JSONObject node(String type) throws org.json.JSONException {return new JSONObject().put("type",type);}
    private static JSONObject text(String value,int size) throws org.json.JSONException {return node("text").put("text",value).put("size",size);}
    private static JSONArray edges(int start,int top,int end,int bottom){return new JSONArray().put(start).put(top).put(end).put(bottom);}
    /**
     * A provider-defined arrangement (level 1): a display-only panel beside two cards that open an episode. The root
     * always fills the canvas the host reports, so the row inside it picks its own height from layoutHeightDp.
     */
    /** A fixed panel beside a shelf of twelve posters: more pictures than fit, scrolled by moving focus. */
    private JSONObject shelf(String target,int canvasHeightDp) throws org.json.JSONException {
        JSONObject panel=node("column").put("width",200).put("height","fill").put("padding",edges(20,18,20,18))
                .put("background","@surface").put("radius",20).put("justify","center").put("children",new JSONArray()
                        .put(text("片单",13).put("color","@textSecondary"))
                        .put(text("十二部",34).put("fontWeight","light").put("margin",edges(0,4,0,0)))
                        .put(text("向右移动焦点即可滚动",12).put("color","@textMuted").put("maxLines",2).put("margin",edges(0,8,0,0))));
        JSONArray posters=new JSONArray();
        for(int i=0;i<12;i++){
            posters.put(node("column").put("id","film-"+i).put("label","山与海 · "+(i+1)).put("width",220)
                    .put("radius",16).put("background","@surfaceMedia")
                    .put("action",new JSONObject().put("activity",target).put("actionId","episode-"+i))
                    .put("children",new JSONArray()
                            // The width comes from the card and the height from the ratio, so the picture's size is known early.
                            .put(node("image").put("src",resource()).put("width","fill").put("aspect",1.78))
                            .put(text("山与海 · "+(i+1),15).put("fontWeight","medium").put("margin",edges(12,10,12,0)))
                            .put(text("第 "+(i+1)+" 集",12).put("color","@textSecondary").put("margin",edges(12,2,12,12)))));
        }
        // The shelf cuts what scrolls past its edges; its padding is the room a focused poster's ring needs.
        JSONObject shelf=node("scroll").put("weight",1).put("height","fill").put("padding",edges(10,10,10,10))
                .put("children",new JSONArray().put(node("row").put("gap",16).put("height","fill").put("children",posters)));
        JSONObject row=node("row").put("width","fill").put("height",Math.min(240,Math.max(120,canvasHeightDp)))
                .put("alignY","center").put("gap",8).put("children",new JSONArray().put(panel).put(shelf));
        return new JSONObject().put("level",1).put("initialFocus","film-0")
                .put("root",node("box").put("children",new JSONArray().put(row)));
    }
    private JSONObject layout(String target,int canvasHeightDp) throws org.json.JSONException {
        JSONObject panel=node("column").put("width",240).put("height","fill").put("padding",edges(24,20,24,20))
                .put("background","@surface").put("radius",20).put("children",new JSONArray()
                        .put(text("离线示例",13).put("color","@textSecondary"))
                        .put(text("18°",56).put("fontWeight","light").put("margin",edges(0,6,0,0)))
                        .put(text("多云 · 演示数据",14).put("color","@textSecondary")));
        JSONArray cards=new JSONArray().put(panel);
        for(int i=0;i<2;i++){
            JSONObject caption=node("column").put("width","fill").put("alignY","bottom").put("padding",edges(14,24,14,12))
                    .put("background",new JSONObject().put("colors",new JSONArray().put("#00060910").put("#D9060910")).put("angle",270))
                    .put("children",new JSONArray()
                            .put(text("山与海 · "+(i+1),18).put("fontWeight","medium"))
                            .put(text("第 "+(i+1)+" 集 · 离线示例",12).put("color","@textSecondary"))
                            .put(node("progress").put("value",(i+1)/3.0).put("width","fill").put("margin",edges(0,8,0,0))));
            cards.put(node("box").put("id","film-"+i).put("label","山与海 · "+(i+1)).put("weight",1).put("height","fill")
                    .put("radius",20).put("background","@surfaceMedia")
                    .put("action",new JSONObject().put("activity",target).put("actionId","episode-"+i))
                    .put("children",new JSONArray()
                            .put(node("image").put("src",resource()).put("width","fill").put("height","fill"))
                            .put(caption)));
        }
        JSONObject row=node("row").put("width","fill").put("height",Math.min(260,Math.max(120,canvasHeightDp)))
                .put("alignY","center").put("gap",18).put("children",cards);
        return new JSONObject().put("level",1).put("initialFocus","film-0")
                .put("root",node("box").put("children",new JSONArray().put(row)));
    }
    private String resource(){return "android.resource://"+getPackageName()+"/"+R.raw.landscape;}
    @Override public IBinder onBind(Intent intent){return messenger.getBinder();}
    @Override public void onDestroy(){getSharedPreferences("example",MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(changed);callback=null;thread.quitSafely();super.onDestroy();}
}
