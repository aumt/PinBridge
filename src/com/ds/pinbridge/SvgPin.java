package com.ds.pinbridge;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders pushpin-line.svg (viewBox 0 0 1024 1024) to a white monochrome bitmap.
 */
public final class SvgPin {
    private static final String PATH_DATA =
        "M589.952 72.106667l362.069333 362.026666-60.373333 60.373334-30.165333-30.208"
        + "-180.992 181.034666-30.165334 150.869334-60.373333 60.330666-180.992-181.034666"
        + "-211.2 211.2-60.330667-60.330667 211.2-211.2-181.034666-181.034667"
        + " 60.330666-60.330666 150.869334-30.165334 180.992-181.034666-30.165334-30.165334"
        + " 60.330667-60.330666z"
        + " m30.165333 150.869333l-199.253333 199.253333-120.405333 24.106667"
        + " 277.333333 277.333333 24.064-120.405333 199.296-199.253333-181.034667-181.034667z";

    private static Bitmap cache;

    private SvgPin() {}

    public static synchronized Bitmap bitmap(int size) {
        if (cache != null && cache.getWidth() == size) return cache;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        float scale = size / 1024f;
        canvas.scale(scale, scale);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.FILL);
        canvas.drawPath(parsePath(PATH_DATA), p);
        cache = bmp;
        return bmp;
    }

    private static Path parsePath(String d) {
        Path path = new Path();
        path.setFillType(Path.FillType.EVEN_ODD);
        List<String> tokens = tokenize(d);
        int i = 0;
        char cmd = 0;
        float x = 0, y = 0;
        float sx = 0, sy = 0;
        while (i < tokens.size()) {
            String t = tokens.get(i);
            if (t.length() == 1 && Character.isLetter(t.charAt(0))) {
                cmd = t.charAt(0);
                i++;
                if (cmd == 'z' || cmd == 'Z') {
                    path.close();
                    x = sx; y = sy;
                    continue;
                }
            }
            if (cmd == 'M' || cmd == 'm') {
                x = Float.parseFloat(tokens.get(i++));
                y = Float.parseFloat(tokens.get(i++));
                if (cmd == 'm') { x += sx; y += sy; }
                path.moveTo(x, y);
                sx = x; sy = y;
                // subsequent pairs are implicit lineto
                cmd = (cmd == 'M') ? 'L' : 'l';
            } else if (cmd == 'L' || cmd == 'l') {
                float nx = Float.parseFloat(tokens.get(i++));
                float ny = Float.parseFloat(tokens.get(i++));
                if (cmd == 'l') { nx += x; ny += y; }
                path.lineTo(nx, ny);
                x = nx; y = ny;
            } else if (cmd == 'H' || cmd == 'h') {
                float nx = Float.parseFloat(tokens.get(i++));
                if (cmd == 'h') nx += x;
                path.lineTo(nx, y);
                x = nx;
            } else if (cmd == 'V' || cmd == 'v') {
                float ny = Float.parseFloat(tokens.get(i++));
                if (cmd == 'v') ny += y;
                path.lineTo(x, ny);
                y = ny;
            } else if (cmd == 'z' || cmd == 'Z') {
                path.close();
                x = sx; y = sy;
            } else {
                // unsupported command; skip token
                i++;
            }
        }
        return path;
    }

    private static List<String> tokenize(String d) {
        List<String> out = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (Character.isLetter(c)) {
                if (sb.length() > 0) { out.add(sb.toString()); sb.setLength(0); }
                out.add(String.valueOf(c));
            } else if (c == ' ' || c == ',' || c == '\n' || c == '\r' || c == '\t') {
                if (sb.length() > 0) { out.add(sb.toString()); sb.setLength(0); }
            } else if (c == '-' && sb.length() > 0 && sb.charAt(sb.length() - 1) != 'e' && sb.charAt(sb.length() - 1) != 'E') {
                out.add(sb.toString()); sb.setLength(0);
                sb.append(c);
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) out.add(sb.toString());
        return out;
    }
}
