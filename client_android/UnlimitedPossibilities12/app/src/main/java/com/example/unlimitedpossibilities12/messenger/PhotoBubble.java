package com.example.unlimitedpossibilities12.messenger;

import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import com.example.unlimitedpossibilities12.R;

/**
 * Снимок в пузыре переписки.
 *
 * Разметка тут бессильна: рисунок приходит разными путями — из сети, из
 * расшифрованного файла, из временной копии ещё не отправленного — и в
 * половине случаев ложился в середину вида в натуральную величину. По краям
 * оставалась полоса пузыря, будто фотографию вставили в рамку. Поэтому размер
 * задаём сами, как только рисунок известен: ширина у всех снимков одна, высота
 * — по пропорциям, с потолком, за которым вертикальная фотография обрезается,
 * а не растягивает переписку на весь экран.
 */
public final class PhotoBubble {

    private static final int WIDTH_DP = 252;
    private static final int MAX_HEIGHT_DP = 440;
    private static final int MIN_WIDTH_DP = 150;
    private static final int CORNER_DP = 12;

    /** Какой угол снимка оставить прямым — под стать пузырю. */
    public static final int SQUARE_NONE = 0;
    public static final int SQUARE_TOP_LEFT = 1;
    public static final int SQUARE_TOP_RIGHT = 2;
    public static final int SQUARE_BOTTOM_LEFT = 3;
    public static final int SQUARE_BOTTOM_RIGHT = 4;
    /** Оба верхних угла прямые: над снимком в пузыре что-то есть (имя в группе). */
    public static final int SQUARE_TOP = 5;

    private PhotoBubble() {
    }

    /** Один раз на держателя строки: дальше вид сам держит себя в размере. */
    public static void keepInShape(final ImageView view) {
        if (view == null || view.getTag(R.id.image_preview) != null) return;
        view.setTag(R.id.image_preview, Boolean.TRUE);
        // Подгонка, а не обрезка: при обрезке Glide резал сам рисунок под
        // размер вида — у снимка пропадали верх и низ. Размер вида мы и так
        // считаем по пропорциям снимка, так что полей от подгонки не будет.
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setAdjustViewBounds(false);
        matchBubbleCorner(view, SQUARE_NONE);
        view.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                return applySize(view);
            }
        });
    }

    /**
     * Размер вида под снимок, который ещё не загружен.
     *
     * Без этого вид до загрузки держит размер из разметки, а настоящий
     * получает уже на экране — строка подрастает под курсором, и лента при
     * прокрутке дёргается, особенно на снимках. Пропорции берём из заголовка
     * файла: это чтение нескольких килобайт, и только раз на снимок — дальше
     * из памяти.
     */
    public static int[] sizeFor(final ImageView view, final android.net.Uri снимок) {
        if (view == null || снимок == null) return null;
        int[] пропорции = ПРОПОРЦИИ.get(снимок.toString());
        if (пропорции == null) {
            /* В кадре не читаем ничего: заголовок файла — это обращение к диску,
               и на первом проходе по переписке оно сбивало прокрутку. Меряем в
               стороне, а размер ставим, когда ответ придёт. */
            final String ключ = снимок.toString();
            view.setTag(R.id.image_preview_size, ключ);
            измерительная.execute(() -> {
                int[] своё = измерить(view.getContext().getApplicationContext(), снимок);
                if (своё == null) return;
                ПРОПОРЦИИ.put(ключ, своё);
                final int[] готово = своё;
                view.post(() -> {
                    if (ключ.equals(view.getTag(R.id.image_preview_size))) {
                        применить(view, готово[0], готово[1]);
                    }
                });
            });
            return null;
        }
        view.setTag(R.id.image_preview_size, снимок.toString());
        применить(view, пропорции[0], пропорции[1]);
        ViewGroup.LayoutParams где = view.getLayoutParams();
        return где == null ? null : new int[]{где.width, где.height};
    }

    /** Один поток на все обмеры: создавать его на каждую строку — тоже работа. */
    private static final java.util.concurrent.ExecutorService измерительная =
            java.util.concurrent.Executors.newSingleThreadExecutor(задача -> {
                Thread поток = new Thread(задача, "photo-bounds");
                поток.setPriority(Thread.MIN_PRIORITY);
                return поток;
            });

    /**
     * Измерить снимки переписки заранее, в стороне от главного потока.
     *
     * Иначе первый показ каждого снимка упирается в чтение заголовка прямо в
     * кадре. Читаем всё разом при открытии переписки — к прокрутке пропорции
     * уже в памяти.
     */
    public static void предизмерить(final android.content.Context где,
                                    final java.util.List<android.net.Uri> снимки,
                                    final Runnable когдаГотово) {
        if (где == null || снимки == null || снимки.isEmpty()) {
            if (когдаГотово != null) когдаГотово.run();
            return;
        }
        final android.content.Context приложение = где.getApplicationContext();
        final java.util.List<android.net.Uri> копия = new java.util.ArrayList<>(снимки);
        измерительная.execute(() -> {
            for (android.net.Uri снимок : копия) {
                if (снимок == null || ПРОПОРЦИИ.containsKey(снимок.toString())) continue;
                int[] своё = измерить(приложение, снимок);
                if (своё != null) ПРОПОРЦИИ.put(снимок.toString(), своё);
            }
            if (когдаГотово != null) когдаГотово.run();
        });
    }

    private static final java.util.Map<String, int[]> ПРОПОРЦИИ =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, int[]>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, int[]> самый) {
                    return size() > 300;   // переписка длинная, память не резиновая
                }
            });

    /** Только заголовок файла: ширина и высота без распаковки самого рисунка. */
    private static int[] измерить(android.content.Context где, android.net.Uri снимок) {
        android.graphics.BitmapFactory.Options только = new android.graphics.BitmapFactory.Options();
        только.inJustDecodeBounds = true;
        try (java.io.InputStream поток = где.getContentResolver().openInputStream(снимок)) {
            android.graphics.BitmapFactory.decodeStream(поток, null, только);
        } catch (Exception e) {
            return null;
        }
        if (только.outWidth <= 0 || только.outHeight <= 0) return null;
        /* В заголовке снимка ширина и высота записаны до поворота, а на экране
           он уже повёрнут: у снятых боком фотографий стороны менялись местами,
           и строка всё равно прыгала — размер приходилось править после показа. */
        boolean боком = false;
        try (java.io.InputStream поток = где.getContentResolver().openInputStream(снимок)) {
            if (поток != null) {
                int поворот = new android.media.ExifInterface(поток).getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL);
                боком = поворот == android.media.ExifInterface.ORIENTATION_ROTATE_90
                        || поворот == android.media.ExifInterface.ORIENTATION_ROTATE_270
                        || поворот == android.media.ExifInterface.ORIENTATION_TRANSPOSE
                        || поворот == android.media.ExifInterface.ORIENTATION_TRANSVERSE;
            }
        } catch (Exception ignored) {
        }
        return боком
                ? new int[]{только.outHeight, только.outWidth}
                : new int[]{только.outWidth, только.outHeight};
    }

    /** @return false — размер изменился, кадр нужно пересобрать. */
    private static boolean applySize(ImageView view) {
        if (view.getVisibility() != View.VISIBLE) return true;
        Drawable drawable = view.getDrawable();
        if (drawable == null || drawable.getIntrinsicWidth() <= 0 || drawable.getIntrinsicHeight() <= 0) {
            return true;
        }
        return применить(view, drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight());
    }

    /** Ширина у всех снимков одна, высота — по пропорциям, с потолком. */
    private static boolean применить(ImageView view, int своиШирина, int свояВысота) {
        float density = view.getResources().getDisplayMetrics().density;
        int width = Math.round(WIDTH_DP * density);
        int maxHeight = Math.round(MAX_HEIGHT_DP * density);
        int height = Math.round(width * свояВысота / (float) своиШирина);
        // Высокую фотографию не обрезаем, а сужаем: обрезка съедала у
        // вертикальных снимков верх и низ, и было не понять, что на них.
        if (height > maxHeight) {
            height = maxHeight;
            width = Math.max(Math.round(MIN_WIDTH_DP * density),
                    Math.round(height * своиШирина / (float) свояВысота));
        }

        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null || (params.width == width && params.height == height)) return true;
        params.width = width;
        params.height = height;
        view.setLayoutParams(params);
        return false;
    }

    /**
     * Снимок во всю ширину пузыря. Поля пузыря (12 точек по кругу) обрезали
     * фотографию с боков и сверху — выходила рамка, которой в переписке не
     * место. У сообщения со снимком поля снимаем, а подписи отдаём их сами,
     * чтобы текст не прилипал к краю.
     */
    public static void flushToEdges(View column, boolean hasPhoto, boolean keepTop, int padding,
                             android.widget.TextView... texts) {
        if (column == null) return;
        int side = hasPhoto ? 0 : padding;
        // Сверху поле оставляем, когда над снимком стоит имя отправителя:
        // в группе оно иначе прилипло бы к самому краю пузыря.
        int top = hasPhoto && !keepTop ? 0 : padding;
        if (column.getPaddingLeft() != side || column.getPaddingTop() != top) {
            column.setPadding(side, top, side, column.getPaddingBottom());
        }
        int textSide = hasPhoto ? padding : 0;
        for (android.widget.TextView text : texts) {
            if (text == null) continue;
            if (text.getPaddingLeft() != textSide) {
                text.setPadding(textSide, text.getPaddingTop(), textSide, text.getPaddingBottom());
            }
        }
    }

    /**
     * Угол пузыря и угол снимка должны совпадать — но только сверху: снимок
     * лежит у верхнего края, а под ним остаётся подпись и время, так что
     * низ снимка приходится на середину пузыря.
     *
     * Прежде снимку задавали скругление по всем углам, кроме того, который
     * срезан у пузыря, — а срезан у пузыря как раз нижний. Выходило криво:
     * с одной стороны снимок переходил в пузырь прямым углом, а с другой
     * из-под скругления выглядывал клин цвета пузыря (у своих слева снизу,
     * у чужих справа снизу). Теперь низ снимка прямой всегда.
     *
     * Верх скруглён, когда снимок и вправду лежит у края пузыря. В группе над
     * чужим снимком стоит имя отправителя — там просят SQUARE_TOP, и верх тоже
     * прямой: скругление посреди пузыря выглядело бы так же случайно.
     */
    public static void matchBubbleCorner(ImageView view, int square) {
        if (!(view instanceof com.google.android.material.imageview.ShapeableImageView)) return;
        Object was = view.getTag(R.id.image_card);
        if (was instanceof Integer && (Integer) was == square) return;
        view.setTag(R.id.image_card, square);

        float radius = CORNER_DP * view.getResources().getDisplayMetrics().density;
        com.google.android.material.shape.ShapeAppearanceModel shape =
                new com.google.android.material.shape.ShapeAppearanceModel().toBuilder()
                        .setTopLeftCorner(com.google.android.material.shape.CornerFamily.ROUNDED,
                                square == SQUARE_TOP_LEFT || square == SQUARE_TOP ? 0f : radius)
                        .setTopRightCorner(com.google.android.material.shape.CornerFamily.ROUNDED,
                                square == SQUARE_TOP_RIGHT || square == SQUARE_TOP ? 0f : radius)
                        /* Низ снимка — всегда прямой: там не край пузыря,
                           а переход к подписи и времени. */
                        .setBottomLeftCorner(com.google.android.material.shape.CornerFamily.ROUNDED, 0f)
                        .setBottomRightCorner(com.google.android.material.shape.CornerFamily.ROUNDED, 0f)
                        .build();
        ((com.google.android.material.imageview.ShapeableImageView) view).setShapeAppearanceModel(shape);
    }
}
