package dev.juanmber.faro;

import android.content.Context;
import android.graphics.*;
import android.view.View;

final class CoastView extends View {
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final int[][] STARS = new int[][]{{26,31},{121,45},{154,20},{294,29},{315,96},{108,95},{48,100}};
    private final Path clip = new Path(), wave = new Path(), path = new Path();

    CoastView(Context context) { super(context); }

    private void shape(Canvas c, int color, float... points) {
        brush.setColor(color);
        path.rewind();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i+1]);
        path.close();
        c.drawPath(path, brush);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = h * .14f;
        clip.rewind();
        clip.addRoundRect(0, 0, w, h, r, r, Path.Direction.CW);
        c.clipPath(clip);
        c.drawColor(0xff103e44);
        float scale = Math.min(w/340, h/174);
        c.translate(w/2, h/2);
        c.scale(scale, scale);
        c.translate(-170, -87);
        brush.setColor(0xff236260);
        c.drawCircle(229, 91, 73, brush);
        brush.setColor(0xffffd477);
        c.drawCircle(70, 64, 21, brush);
        shape(c,0x52ffdf94,211,53,101,17,101,89,211,58);
        shape(c,0x52ffdf94,247,53,500,-15,500,130,247,58);
        brush.setColor(0xff92dbc6);
        for (int[] xy : STARS)
            c.drawCircle(xy[0],xy[1],1.6f,brush);
        shape(c,0xff327775,-500,170,0,124,39,112,65,123,107,105,155,130,500,111,500,300,-500,300);
        shape(c,Color.WHITE,209,46,229,30,249,46);
        shape(c,0xffffd477,220,49,238,49,238,62,220,62);
        shape(c,Color.WHITE,208,65,250,65,250,71,242,71,250,133,208,133,216,71,208,71);
        shape(c,0xff039a84,215,83,242,73,244,87,213,98);
        shape(c,0xff039a84,211,110,246,97,248,112,209,126);
        shape(c,0xff163d44,134,173,195,126,262,124,344,154,345,200);
        brush.setColor(0xff82ddc3);
        wave.rewind();
        wave.moveTo(-500,149);
        wave.lineTo(0,130);
        wave.cubicTo(98,102,120,176,223,142);
        wave.cubicTo(285,117,320,159,500,97);
        wave.lineTo(500,300);
        wave.lineTo(-500,300);
        c.drawPath(wave, brush);
        wave.offset(-76,19);
        brush.setColor(0xff008776);
        c.drawPath(wave, brush);
    }
}
