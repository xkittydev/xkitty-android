package com.xkitty.vpn;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import java.io.*;

final class SkyTypeface {
    private static Typeface display;
    static synchronized Typeface display(Context ctx) {
        if (display != null) return display;
        try {
            if (Build.VERSION.SDK_INT >= 26) display = ctx.getResources().getFont(R.raw.skyfont);
            else {
                File font = new File(ctx.getCacheDir(), "oswald-bold-1.1.ttf");
                try(InputStream input = ctx.getResources().openRawResource(R.raw.skyfont);
                    OutputStream output = new FileOutputStream(font)) {
                    byte[] buf = new byte[8192];
                    for(int n; (n=input.read(buf))!=-1;) output.write(buf,0,n);
                }
                display = Typeface.createFromFile(font);
            }
        } catch (IOException | RuntimeException e) {
            display = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        }
        return display;
    }
}
