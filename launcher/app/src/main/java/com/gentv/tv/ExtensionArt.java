package com.gentv.tv;

import static com.gentv.tv.ExtensionArt.Group.*;

/** Cover art, editorial text and shelf order only. Presence, installability and trust always come from the catalogue or device. */
enum ExtensionArt {
    GEN_WEATHER("gen-weather", TOOLS, R.drawable.ext_cover_gen_weather,
            R.string.ext_gen_weather_headline, R.string.ext_gen_weather_intro),
    QISHUI_MUSIC_TV("qishui-music-tv", VIDEO, R.drawable.ext_cover_qishui_music_tv,
            R.string.ext_qishui_music_tv_headline, R.string.ext_qishui_music_tv_intro),
    YUN_GALLERY("yun-gallery", TOOLS, R.drawable.ext_cover_yun_gallery,
            R.string.ext_yun_gallery_headline, R.string.ext_yun_gallery_intro),
    BBLL("bbll", VIDEO, R.drawable.ext_cover_bbll,
            R.string.ext_bbll_headline, R.string.ext_bbll_intro),
    LOCALSEND("localsend", TOOLS, R.drawable.ext_cover_localsend,
            R.string.ext_localsend_headline, R.string.ext_localsend_intro),
    JELLYFIN("jellyfin", LIBRARY, R.drawable.ext_cover_jellyfin,
            R.string.ext_jellyfin_headline, R.string.ext_jellyfin_intro),
    SMARTTUBE("smarttube", VIDEO, R.drawable.ext_cover_smarttube,
            R.string.ext_smarttube_headline, R.string.ext_smarttube_intro),
    TVBOX("tvbox", VIDEO, R.drawable.ext_cover_tvbox,
            R.string.ext_tvbox_headline, R.string.ext_tvbox_intro),
    MATERIALFILES("materialfiles", TOOLS, R.drawable.ext_cover_materialfiles,
            R.string.ext_materialfiles_headline, R.string.ext_materialfiles_intro),
    XINGXUAN_TV("xingxuan-tv", TOOLS, R.drawable.ext_cover_xingxuan_tv,
            R.string.ext_xingxuan_tv_headline, R.string.ext_xingxuan_tv_intro),
    LANTERN_TV("lantern-tv", VIDEO, R.drawable.ext_cover_lantern_tv,
            R.string.ext_lantern_tv_headline, R.string.ext_lantern_tv_intro),
    HONGGUO_TV("hongguo-tv", VIDEO, R.drawable.ext_cover_hongguo_tv,
            R.string.ext_hongguo_tv_headline, R.string.ext_hongguo_tv_intro),
    TIVPLAY("tivplay", LIBRARY, R.drawable.ext_cover_tivplay,
            R.string.ext_tivplay_headline, R.string.ext_tivplay_intro),
    NEWPIPE("newpipe", VIDEO, R.drawable.ext_cover_newpipe,
            R.string.ext_newpipe_headline, R.string.ext_newpipe_intro),
    CLOUDSTREAM("cloudstream", VIDEO, R.drawable.ext_cover_cloudstream,
            R.string.ext_cloudstream_headline, R.string.ext_cloudstream_intro),
    NOVA("nova", LIBRARY, R.drawable.ext_cover_nova,
            R.string.ext_nova_headline, R.string.ext_nova_intro),
    STREAMYFIN("streamyfin", LIBRARY, R.drawable.ext_cover_streamyfin),
    MINIKART_TV("minikart-tv", VIDEO, 0),
    OTHER("", ALL, 0);

    enum Group {
        ALL(R.string.ext_all, R.drawable.ic_qs_extensions),
        VIDEO(R.string.ext_video, R.drawable.ic_qs_startup),
        LIBRARY(R.string.ext_library, R.drawable.ic_qs_home),
        TOOLS(R.string.ext_tools, R.drawable.ic_qs_sliders),
        UPDATES(R.string.ext_tab_updates, R.drawable.ic_qs_update),
        MINE(R.string.ext_tab_mine, R.drawable.ic_share_code_downloaded);

        final int label, icon;
        Group(int label, int icon) { this.label = label; this.icon = icon; }
    }

    final String id;
    final Group group;
    final int cover, headline, intro;

    ExtensionArt(String id, Group group, int cover) {
        this(id, group, cover, 0, 0);
    }

    ExtensionArt(String id, Group group, int cover, int headline, int intro) {
        this.headline = headline;
        this.intro = intro;
        this.id = id;
        this.group = group;
        this.cover = cover;
    }

    static ExtensionArt forId(String id) {
        for (ExtensionArt art : values()) if (art.id.equals(id)) return art;
        return OTHER;
    }
}
