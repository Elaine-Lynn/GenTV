package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Bounded GHCP 1 JSON. No Android views, intents or app-defined Parcelables cross this boundary. */
final class HomeContentModel {
    static final String CHANNEL_PREVIEW = "channel_preview";
    /** Optional (capability {@code castPreview}): device header, up to three action rows and a phone frame with a live mirror. */
    static final String CAST_PREVIEW = "cast_preview";
    static final String MUSIC_PLAYER = "music_player";
    /** Optional (capability {@code mediaGrid}): a lead card, two stacked cards and up to two titled lists of three. */
    static final String MEDIA_GRID = "media_grid";
    /** Optional (capability {@code layout}): the provider arranges host-drawn primitives itself. */
    static final String LAYOUT = "layout";
    /** JSON nesting accepted before parsing; a layout tree of {@link HomeLayoutModel#MAX_DEPTH} levels fits. */
    static final int MAX_NESTING = 24;
    static final int MAX_BYTES = 65536;
    static final int MAX_ITEMS = 6;
    static final int MAX_GRID_ITEMS = 9;
    static final int MAX_TTL_SECONDS = 300;
    final String id, template, title, subtitle, privacy, background;
    final int ttlSeconds;
    final List<Item> items;
    final HomeMusicPanel.Labels musicLabels;
    /** Only for {@link #CAST_PREVIEW}: header badges, state line and the phone frame's content. */
    final CastPreview cast;
    /** Only for {@link #LAYOUT}: the validated node tree. Its actions replace {@link #items}, which stay empty. */
    final HomeLayoutModel layout;
    /** Nothing to show: no items, or a layout that draws nothing. */
    boolean empty() { return layout != null ? layout.isEmpty() : items.isEmpty(); }
    static final class CastPreview {
        final boolean live;
        final String status, idleTitle, idleHint, hint, overline;
        final String idleHeader, idleFooter, idleCastTitle, idleCastDesc, idleAirplayTitle, idleAirplayDesc;
        final String sourceType, sourceLabel;
        final List<String> badges;
        /** Size of the mirrored screen; 0 when unknown (the host then assumes a portrait phone). */
        final int screenWidth, screenHeight;
        CastPreview(JSONObject root, boolean live, List<String> badges, int screenWidth, int screenHeight)
                throws JSONException {
            this.live=live;
            status=text(root,"status",40,true);
            idleTitle=text(root,"idleTitle",40,false);
            idleHint=text(root,"idleHint",80,false);
            hint=text(root,"hint",80,false);
            overline=text(root,"overline",24,false);
            idleHeader=text(root,"idleHeader",40,false);
            idleFooter=text(root,"idleFooter",60,false);
            idleCastTitle=text(root,"idleCastTitle",24,false);
            idleCastDesc=text(root,"idleCastDesc",48,false);
            idleAirplayTitle=text(root,"idleAirplayTitle",24,false);
            idleAirplayDesc=text(root,"idleAirplayDesc",48,false);
            sourceType=castSourceType(root);
            sourceLabel=text(root,"sourceLabel",24,false);
            this.badges=Collections.unmodifiableList(badges);
            this.screenWidth=screenWidth; this.screenHeight=screenHeight;
        }
    }
    /** State pushes can arrive before the snapshot is ready. Keep the validated values until it is shown. */
    static final class CastState {
        final boolean live, frameReady;
        final String status, hint, rowSub, sourceType, sourceLabel;
        final int screenWidth, screenHeight;

        CastState(CastPreview cast) {
            this(cast.live, false, cast.status, cast.hint, "", cast.sourceType, cast.sourceLabel,
                    cast.screenWidth, cast.screenHeight);
        }

        private CastState(boolean live, boolean frameReady, String status, String hint, String rowSub,
                          String sourceType, String sourceLabel, int width, int height) {
            this.live = live;
            this.frameReady = frameReady;
            this.status = status;
            this.hint = hint;
            this.rowSub = rowSub;
            this.sourceType = sourceType;
            this.sourceLabel = sourceLabel;
            screenWidth = width;
            screenHeight = height;
        }

        static CastState parse(String json) throws JSONException {
            if (json == null || json.length() > 2048) throw new JSONException("cast state size");
            checkStructure(json);
            JSONTokener tokens = new JSONTokener(json);
            Object value = tokens.nextValue();
            if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw new JSONException("cast state");
            JSONObject root = (JSONObject) value;
            Object live = root.opt("live");
            if (!(live instanceof Boolean)) throw new JSONException("live");
            Object frameReady = root.opt("frameReady");
            if (frameReady != null && !(frameReady instanceof Boolean)) throw new JSONException("frameReady");
            int width = 0, height = 0;
            if (root.has("screenWidth") && root.has("screenHeight")) {
                width = root.optInt("screenWidth", 0);
                height = root.optInt("screenHeight", 0);
                if (width < 1 || width > 8192 || height < 1 || height > 8192) width = height = 0;
            }
            return new CastState((Boolean) live, Boolean.TRUE.equals(frameReady), text(root,"status",40,true),
                    text(root,"hint",80,false), text(root,"rowSub",80,false), castSourceType(root),
                    text(root,"sourceLabel",24,false), width, height);
        }
    }
    static final class Item {
        /** {@code icon}: optional monochrome glyph (capability {@code itemIcon}); empty when absent. */
        final String id, title, subtitle, image, icon, activity, actionId, video;
        /** {@code group}: heading of the media-grid list this row belongs to; empty when absent. */
        final String group;
        final double progress;
        final boolean showCaption, imageAsBackground;
        Item(String id, String title, String subtitle, String image, String icon, String activity, String actionId, double progress, String video, String group, boolean showCaption, boolean imageAsBackground) {
            this.id=id; this.title=title; this.subtitle=subtitle; this.image=image; this.icon=icon;
            this.activity=activity; this.actionId=actionId; this.progress=progress; this.video=video; this.group=group;
            this.showCaption=showCaption;
            this.imageAsBackground=imageAsBackground;
        }
    }
    private HomeContentModel(String id, String template, String title, String subtitle, String privacy,
                             String background, int ttl, List<Item> items, HomeMusicPanel.Labels musicLabels,
                             CastPreview cast, HomeLayoutModel layout) {
        this.id=id; this.template=template; this.title=title; this.subtitle=subtitle;
        this.privacy=privacy; this.background=background; this.ttlSeconds=ttl;
        this.items=Collections.unmodifiableList(items);
        this.musicLabels = musicLabels;
        this.cast=cast;
        this.layout=layout;
    }
    static HomeContentModel parse(String json) throws JSONException {
        if (json == null || json.length()>MAX_BYTES || json.getBytes(java.nio.charset.Charset.forName("UTF-8")).length>MAX_BYTES)
            throw new JSONException("snapshot size");
        checkStructure(json);
        JSONTokener tokens=new JSONTokener(json);
        Object value=tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean()!=0) throw new JSONException("snapshot object");
        JSONObject root=(JSONObject)value;
        if (integer(root,"protocolMajor",1,1)!=1) throw new JSONException("major");
        String id=text(root,"snapshotId",80,true), template=text(root,"template",20,true);
        if (!template.equals("media_row")&&!template.equals("summary")&&!template.equals("feature")&&!template.equals(CHANNEL_PREVIEW)&&!template.equals(CAST_PREVIEW)&&!template.equals(MEDIA_GRID)&&!template.equals(MUSIC_PLAYER)&&!template.equals(LAYOUT)) throw new JSONException("template");
        String privacy=text(root,"privacy",12,true);
        if (!privacy.equals("public")&&!privacy.equals("personal")) throw new JSONException("privacy");
        int ttl=integer(root,"ttlSeconds",1,MAX_TTL_SECONDS);
        String title=text(root,"title",80,true), subtitle=text(root,"subtitle",160,false);
        String background=image(root,"background");
        Object raw=root.opt("items");
        if (!(raw instanceof JSONArray)) throw new JSONException("items");
        JSONArray array=(JSONArray)raw;
        boolean channels=template.equals(CHANNEL_PREVIEW);
        int max=template.equals(LAYOUT)?0:template.equals(MEDIA_GRID)?MAX_GRID_ITEMS:template.equals("media_row")?6:template.equals("summary")||channels||template.equals(CAST_PREVIEW)?3:1;
        if (channels && (!privacy.equals("public") || !background.isEmpty())) throw new JSONException("channel preview scope");
        if (array.length()>max || (CAST_PREVIEW.equals(template) && array.length()==0)) throw new JSONException("item count");
        List<Item> items=new ArrayList<>(); Set<String> ids=new HashSet<>();
        for (int i=0;i<array.length();i++) {
            JSONObject item=array.getJSONObject(i);
            String itemId=text(item,"id",80,true);
            if (!ids.add(itemId)) throw new JSONException("duplicate item");
            String activity=text(item,"activity",240,false), action=text(item,"actionId",80,false);
            if (!action.isEmpty()&&activity.isEmpty()) throw new JSONException("action without activity");
            double progress=-1;
            if (item.has("progress")) {
                Object p=item.get("progress");
                if (!(p instanceof Number)) throw new JSONException("progress");
                progress=((Number)p).doubleValue();
                if (Double.isNaN(progress)||Double.isInfinite(progress)||progress<0||progress>1) throw new JSONException("progress");
            }
            String video=channels?text(item,"video",1024,true):"";
            if (channels && (!video.matches("android\\.resource://[A-Za-z0-9_.]+/[1-9][0-9]{0,9}")
                    || !activity.isEmpty())) throw new JSONException("channel preview item");
            Object caption=item.has("showCaption")?item.get("showCaption"):Boolean.FALSE;
            if (!(caption instanceof Boolean)) throw new JSONException("showCaption");
            Object rowBackground=item.opt("imageAsBackground");
            if (item.has("imageAsBackground") && !(rowBackground instanceof Boolean)) {
                throw new JSONException("imageAsBackground");
            }
            items.add(new Item(itemId,text(item,"title",80,true),text(item,"subtitle",160,false),
                    image(item,"image"),channels?"":image(item,"icon"),activity,action,progress,video,text(item,"group",24,false), Boolean.TRUE.equals(caption),
                    MEDIA_GRID.equals(template) && Boolean.TRUE.equals(rowBackground)));
        }
        HomeMusicPanel.Labels musicLabels = MUSIC_PLAYER.equals(template)
                ? new HomeMusicPanel.Labels(root.getJSONObject("musicLabels")) : null;
        CastPreview cast=null;
        if (CAST_PREVIEW.equals(template)) {
            Object liveRaw=root.opt("live");
            if (!(liveRaw instanceof Boolean)) throw new JSONException("live");
            List<String> badges=new ArrayList<>();
            Object badgeRaw=root.opt("badges");
            if (badgeRaw!=null) {
                if (!(badgeRaw instanceof JSONArray)||((JSONArray)badgeRaw).length()>3) throw new JSONException("badges");
                JSONArray list=(JSONArray)badgeRaw;
                for (int i=0;i<list.length();i++) {
                    Object badge=list.get(i);
                    if (!(badge instanceof String)) throw new JSONException("badges");
                    JSONObject holder=new JSONObject(); holder.put("b",badge);
                    String badgeText=text(holder,"b",24,true);
                    badges.add(badgeText);
                }
            }
            int screenWidth=0, screenHeight=0;
            if (root.has("screenWidth")||root.has("screenHeight")) {
                screenWidth=integer(root,"screenWidth",1,8192);
                screenHeight=integer(root,"screenHeight",1,8192);
            }
            cast=new CastPreview(root,(Boolean)liveRaw,badges,screenWidth,screenHeight);
        }
        HomeLayoutModel layout=null;
        if (LAYOUT.equals(template)) {
            Object rawLayout=root.opt("layout");
            if (!(rawLayout instanceof JSONObject)) throw new JSONException("layout");
            layout=HomeLayoutModel.parse((JSONObject)rawLayout);
        }
        return new HomeContentModel(id,template,title,subtitle,privacy,background,ttl,items,musicLabels,cast,layout);
    }
    static void checkStructure(String json) throws JSONException {
        // Reject deep trees before Android's recursive parser touches them, and reject duplicate keys.
        List<Set<String>> objects=new ArrayList<>(); int depth=0;
        for(int i=0;i<json.length();i++) {
            char c=json.charAt(i);
            if(c=='{'||c=='[') {if(++depth>MAX_NESTING)throw new JSONException("depth");objects.add(c=='{'?new HashSet<>():null);}
            else if(c=='}'||c==']') {if(--depth<0||objects.isEmpty())throw new JSONException("depth");objects.remove(objects.size()-1);}
            else if(c=='"') {
                int start=i;boolean escaped=false;
                while(++i<json.length()) {char next=json.charAt(i);if(next=='"'&&!escaped)break;if(next=='\\'&&!escaped)escaped=true;else escaped=false;}
                if(i>=json.length())throw new JSONException("string");
                int next=i+1;while(next<json.length()&&Character.isWhitespace(json.charAt(next)))next++;
                if(next<json.length()&&json.charAt(next)==':'&&!objects.isEmpty()) {
                    Set<String> keys=objects.get(objects.size()-1);
                    Object key=new JSONTokener(json.substring(start,i+1)).nextValue();
                    if(keys==null||!(key instanceof String)||!keys.add((String)key))throw new JSONException("duplicate key");
                }
            }
            else if(c=='\''||c=='/'||c=='#') throw new JSONException("non JSON syntax");
        }
        if(depth!=0)throw new JSONException("depth");
    }
    static int integer(JSONObject object,String key,int min,int max) throws JSONException {
        Object raw=object.get(key);
        if (!(raw instanceof Integer)&&!(raw instanceof Long)) throw new JSONException(key);
        long n=((Number)raw).longValue();
        if(n<min||n>max)throw new JSONException(key);
        return (int)n;
    }
    static String text(JSONObject object,String key,int max,boolean required) throws JSONException {
        if (!object.has(key)) { if(required)throw new JSONException(key); return ""; }
        Object raw=object.get(key);
        if (!(raw instanceof String)) throw new JSONException(key);
        String s=(String)raw;
        if(s.length()>max||(required&&s.trim().isEmpty()))throw new JSONException(key);
        for(int i=0;i<s.length();i++) {
            char c=s.charAt(i);
            if(Character.isISOControl(c)||c=='\u202a'||c=='\u202b'||c=='\u202d'||c=='\u202e'||c=='\u202c'
                    ||c>='\u2066'&&c<='\u2069')throw new JSONException(key);
        }
        return s;
    }
    static String castSourceType(JSONObject object) throws JSONException {
        String type=text(object,"sourceType",16,false);
        if(!type.isEmpty()&&!"omnicast".equals(type)&&!"airplay".equals(type))throw new JSONException("sourceType");
        return type;
    }
    static String image(JSONObject object,String key) throws JSONException {
        if (!object.has(key)||object.isNull(key)) return "";
        String s=text(object,key,1024,false);
        if (!s.isEmpty()&&!s.startsWith("content://")&&!s.startsWith("android.resource://"))throw new JSONException(key);
        return s;
    }
}
