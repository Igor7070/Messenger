package com.example.unlimitedpossibilities12.messenger;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class LetterAvatarDrawable extends Drawable {
    private final String letter;
    private final Paint paint;

    public LetterAvatarDrawable(String letter) {
        this.letter = letter;
        this.paint = new Paint();
        paint.setColor(Color.parseColor("#B0BEC5"));
        paint.setTextSize(48f);
        paint.setAntiAlias(true);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    /*
     * Цвет назначаем на каждой отрисовке, а размер буквы считаем от
     * кружка. Прежде после первой отрисовки в краске оставался белый,
     * и на второй круг заглушка выходила белым пятном с белой буквой;
     * а буква в 48 точек на крупном кружке терялась.
     */
    @Override
    public void draw(@NonNull Canvas canvas) {
        int width = getBounds().width();
        int height = getBounds().height();
        float сторона = Math.min(width, height);
        paint.setColor(Color.parseColor("#334155"));
        canvas.drawCircle(width / 2f, height / 2f, сторона / 2f, paint);
        paint.setColor(Color.WHITE);
        paint.setTextSize(сторона * 0.42f);
        Paint.FontMetrics мерка = paint.getFontMetrics();
        float основание = height / 2f - (мерка.ascent + мерка.descent) / 2f;
        canvas.drawText(letter, width / 2f, основание, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
