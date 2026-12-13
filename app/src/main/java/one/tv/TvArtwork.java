package one.tv;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

final class TvArtwork {
    enum Icon { SEARCH, GEAR, BACK, MENU, TILES, TYPE, POWER, TV, SOURCES, CHEVRON, PLAY }

    static Drawable icon(Icon icon, int color, int size) {
        return new Drawing(size) {
            @Override void drawArt(Canvas canvas) {
                canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
                paint.setColor(color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.7f);
                switch (icon) {
                    case SEARCH:
                        canvas.drawCircle(10, 10, 6, paint);
                        line(canvas, 14.5f, 14.5f, 20, 20);
                        break;
                    case GEAR:
                        Path teeth = new Path();
                        for (int i = 0; i < 32; i++) {
                            double angle = i * Math.PI / 16;
                            int radius = i % 4 == 1 || i % 4 == 2 ? 10 : 8;
                            float x = 12 + radius * (float) Math.cos(angle);
                            float y = 12 + radius * (float) Math.sin(angle);
                            if (i == 0) teeth.moveTo(x, y); else teeth.lineTo(x, y);
                        }
                        teeth.close();
                        canvas.drawPath(teeth, paint);
                        canvas.drawCircle(12, 12, 3.5f, paint);
                        break;
                    case BACK:
                        line(canvas, 10, 5, 3, 12, 10, 19);
                        line(canvas, 3, 12, 21, 12);
                        break;
                    case MENU:
                        canvas.drawRoundRect(3, 4, 21, 20, 2, 2, paint);
                        line(canvas, 3, 9, 21, 9);
                        line(canvas, 9, 9, 9, 20);
                        break;
                    case TILES:
                        for (int x : new int[]{3, 14}) {
                            for (int y : new int[]{3, 14}) {
                                canvas.drawRoundRect(x, y, x + 7, y + 7, 1, 1, paint);
                            }
                        }
                        break;
                    case TYPE:
                        line(canvas, 3, 20, 9, 4, 11, 4, 17, 20);
                        line(canvas, 6, 14, 14, 14);
                        line(canvas, 17, 9, 21, 20);
                        break;
                    case POWER:
                        canvas.drawArc(3, 4, 21, 22, -58, 296, false, paint);
                        line(canvas, 12, 2, 12, 12);
                        break;
                    case TV:
                        canvas.drawRoundRect(2, 3, 22, 17, 2, 2, paint);
                        line(canvas, 12, 17, 12, 21);
                        line(canvas, 7, 21, 17, 21);
                        break;
                    case SOURCES:
                        canvas.drawRoundRect(3, 4, 21, 10, 2, 2, paint);
                        canvas.drawRoundRect(3, 14, 21, 20, 2, 2, paint);
                        line(canvas, 7, 7, 8, 7);
                        line(canvas, 7, 17, 8, 17);
                        break;
                    case CHEVRON:
                        line(canvas, 9, 5, 16, 12, 9, 19);
                        break;
                    case PLAY:
                        paint.setStyle(Paint.Style.FILL);
                        line(canvas, 6, 3, 21, 12, 6, 21, 6, 3);
                        break;
                }
            }
        };
    }

    static Drawable hero(int accent) {
        return new Drawing(0) {
            @Override void drawArt(Canvas canvas) {
                int width = getBounds().width();
                int height = getBounds().height();
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new LinearGradient(0, 0, width, height,
                        new int[]{0xff111722, 0xff172335, 0xff25465f}, null, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(0, 0, width, height, height * .075f, height * .075f, paint);
                paint.setShader(null);
                float unit = Math.min(height / 260f, width / 920f);
                canvas.translate(width * .86f - 154 * unit, height * .5f - 95 * unit);
                canvas.scale(unit, unit);
                screen(canvas, new RectF(44, 21, 295, 164), 0xff142638, 0xff4a6b84);
                screen(canvas, new RectF(23, 3, 274, 146), 0xff263c50, 0xff83bcdc);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.4f);
                paint.setColor(0xff466d87);
                for (int offset : new int[]{0, 11}) {
                    Path wave = new Path();
                    wave.moveTo(33, 116 + offset);
                    wave.cubicTo(95, 78 + offset, 125, 128 + offset, 170, 105 + offset);
                    wave.cubicTo(210, 83 + offset, 232, 80 + offset, 265, 87 + offset);
                    canvas.drawPath(wave, paint);
                }
                paint.setColor(accent);
                canvas.drawCircle(148, 74, 29, paint);
                paint.setStyle(Paint.Style.FILL);
                line(canvas, 141, 61, 161, 74, 141, 87, 141, 61);
                paint.setColor(0xff7492a9);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3);
                line(canvas, 169, 164, 169, 185);
                line(canvas, 126, 185, 212, 185);
            }

            private void screen(Canvas canvas, RectF bounds, int fill, int stroke) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(fill);
                canvas.drawRoundRect(bounds, 16, 16, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.4f);
                paint.setColor(stroke);
                canvas.drawRoundRect(bounds, 16, 16, paint);
            }
        };
    }

    private abstract static class Drawing extends Drawable {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        Drawing(int size) {
            this.size = size;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public final void draw(Canvas canvas) {
            int checkpoint = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            drawArt(canvas);
            canvas.restoreToCount(checkpoint);
        }

        abstract void drawArt(Canvas canvas);

        void line(Canvas canvas, float... coordinates) {
            Path path = new Path();
            path.moveTo(coordinates[0], coordinates[1]);
            for (int i = 2; i < coordinates.length; i += 2) {
                path.lineTo(coordinates[i], coordinates[i + 1]);
            }
            canvas.drawPath(path, paint);
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private TvArtwork() {}
}
