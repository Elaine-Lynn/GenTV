package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Lightweight schematic preview, drawn without wallpaper decoding or extra allocations per frame. */
public final class SettingsPreview extends View {
    private final Paint paint = new Paint(3);
    private final RectF rect = new RectF();
    private int columns = 4, rows, opacity = 30, shape = TileStyle.BANNER, cornerDp = TileStyle.DEFAULT_CORNER_DP;
    private int spacing = TileStyle.MAX_SPACING;
    public SettingsPreview(Context context, AttributeSet attrs) { super(context, attrs); }
    void update(int columns, int rows, int opacity, int shape, int cornerDp, int spacing) {
        this.columns = columns; this.rows = rows; this.opacity = opacity; this.shape = shape; this.cornerDp = cornerDp;
        this.spacing = spacing;
        invalidate();
    }
    private void box(Canvas canvas, float x, float y, float w, float h, float radius, int color) {
        paint.setColor(color); rect.set(x, y, x+w, y+h); canvas.drawRoundRect(rect, radius, radius, paint);
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w=getWidth(), h=w*0.5625f, top=Math.max(0,(getHeight()-h)/2f);
        canvas.save(); canvas.translate(0,top);
        box(canvas,0,0,w,h,14,0xff304a62);
        box(canvas,w*.06f,h*.13f,w*.23f,h*.035f,3,0xffd8e8f5);
        box(canvas,w*.06f,h*.21f,w*.36f,h*.016f,2,0xff7e9db6);
        // Like Home: the dock row and the rows below it sit at the bottom, centred, with tiles sized to fill the
        // width for this column count and shrunk together when the rows would climb into the clock.
        int count=Math.max(1,columns), lines=rows+1;
        // Lay the row out as Home does on a 1080p TV (AppAdapter.tileWidthPx at 240 dpi), scaled to this preview.
        float homeInner=1722f, homeCell=homeInner/count, homeTile=Math.min(270f,(homeCell-18f)/AppAdapter.FOCUS_SCALE);
        float k=w*.86f/homeInner;
        float tileW=homeTile*k, cell=homeCell*k, pad=w*.012f, rowGap=h*.045f;
        // A square or circle tile is narrower than its column (TileStyle.ICON_SIDE), as on Home.
        float tileH=tileW*TileStyle.heightRatio(shape);
        float bottom=h*.93f, room=bottom-h*.30f;
        float stack=lines*tileH+(lines-1)*rowGap+pad;
        if(stack>room){ float f=room/stack; tileW*=f; tileH*=f; cell*=f; rowGap*=f; pad*=f; }
        float cardW=shape==TileStyle.BANNER?tileW:tileH;
        // Tile spacing (TileStyle.gapPx): the same cards, closer together, the row centred.
        float full=cell-cardW, closest=Math.min(full,cardW*TileStyle.CLOSEST_GAP);
        float gap=spacing>=TileStyle.MAX_SPACING?full
                :closest+(full-closest)*(spacing-TileStyle.MIN_SPACING)/(TileStyle.MAX_SPACING-TileStyle.MIN_SPACING);
        float rowW=count*cardW+(count-1)*gap, x0=(w-rowW)/2f;
        float radius=shape==TileStyle.CIRCLE?cardW/2f:cornerDp*cardW/TileStyle.designCardWidthDp(shape);
        float band=Math.min(gap,pad*2.5f);
        float dockY=bottom-lines*tileH-(lines-1)*rowGap;
        box(canvas,x0-band,dockY-band,rowW+2*band,tileH+2*band,radius+band,Color.argb(opacity*255/100,12,22,35));
        for(int row=0;row<lines;row++) for(int col=0;col<count;col++) {
            box(canvas,x0+col*(cardW+gap),dockY+row*(tileH+rowGap),cardW,tileH,radius,row==0?0xff8bb7d8:0xff607e99);
        }
        canvas.restore();
    }
}
