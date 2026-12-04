package com.example.unlimitedpossibilities12.messenger;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * Приблизить чужую картинку щипком — как в телеграме.
 *
 * Экран компьютера на телефоне ужимается в несколько раз, и мелкий текст
 * не прочесть: раньше оставалось только просить собеседника увеличить у
 * себя. Теперь щипок двумя пальцами приближает то место, где держат
 * пальцы, одним пальцем картинку можно повести, а по отпусканию она сама
 * возвращается на место.
 *
 * Увеличиваем уже пришедший кадр, в передаче ничего не меняется: при
 * сильном приближении видна зернистость — так же, как в телеграме.
 */
public final class ЩипокПоВидео {

    /** Больше четырёх раз увеличивать незачем: дальше одна крупа. */
    private static final float ПРЕДЕЛ = 4f;

    private ЩипокПоВидео() {
    }

    /** Повесить щипок на вьюху с чужой картинкой. */
    @SuppressLint("ClickableViewAccessibility")
    public static void повесить(final View вьюха) {
        повесить(вьюха, null);
    }

    /**
     * То же, но с делом на простое касание.
     *
     * Касание приходится забирать себе целиком: если на первое касание
     * ответить «не моё», остальные события до картинки не дойдут и щипок
     * не начнётся вовсе. Поэтому берём жест на себя, а простое касание
     * (без движения и без щипка) передаём тому, кто его ждёт — в
     * видеозвонке по нему показываются и прячутся панели.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void повесить(final View вьюха, final Runnable наКасание) {
        if (вьюха == null) return;
        final long[] началоКасания = {0L};
        final float[] точкаКасания = {0f, 0f};
        final boolean[] двигали = {false};
        final float[] увеличение = {1f};
        final float[] сдвиг = {0f, 0f};
        final float[] палец = {0f, 0f};
        final boolean[] щипок = {false};

        final ScaleGestureDetector распознаватель = new ScaleGestureDetector(вьюха.getContext(),
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(ScaleGestureDetector жест) {
                        щипок[0] = true;
                        return true;
                    }

                    @Override
                    public boolean onScale(ScaleGestureDetector жест) {
                        увеличение[0] = Math.max(1f, Math.min(ПРЕДЕЛ, увеличение[0] * жест.getScaleFactor()));
                        // Держим под пальцами то самое место, за которое взялись
                        float серединаX = вьюха.getWidth() / 2f;
                        float серединаY = вьюха.getHeight() / 2f;
                        сдвиг[0] = (1 - увеличение[0]) * (жест.getFocusX() - серединаX);
                        сдвиг[1] = (1 - увеличение[0]) * (жест.getFocusY() - серединаY);
                        применить(вьюха, увеличение[0], сдвиг);
                        return true;
                    }

                    @Override
                    public void onScaleEnd(ScaleGestureDetector жест) {
                        щипок[0] = false;
                    }
                });

        вьюха.setOnTouchListener((кто, событие) -> {
            распознаватель.onTouchEvent(событие);
            switch (событие.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    палец[0] = событие.getRawX();
                    палец[1] = событие.getRawY();
                    точкаКасания[0] = событие.getRawX();
                    точкаКасания[1] = событие.getRawY();
                    началоКасания[0] = System.currentTimeMillis();
                    двигали[0] = false;
                    // Берём жест себе: иначе продолжения не увидим
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(событие.getRawX() - точкаКасания[0],
                            событие.getRawY() - точкаКасания[1]) > 20) {
                        двигали[0] = true;
                    }
                    // Одним пальцем водим картинку, но только когда она увеличена
                    if (!щипок[0] && увеличение[0] > 1f && событие.getPointerCount() == 1) {
                        сдвиг[0] += событие.getRawX() - палец[0];
                        сдвиг[1] += событие.getRawY() - палец[1];
                        палец[0] = событие.getRawX();
                        палец[1] = событие.getRawY();
                        применить(вьюха, увеличение[0], сдвиг);
                        return true;
                    }
                    break;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    boolean приближали = увеличение[0] > 1f;
                    if (приближали) {
                        // Отпустили — картинка возвращается на место
                        увеличение[0] = 1f;
                        сдвиг[0] = 0f;
                        сдвиг[1] = 0f;
                        вьюха.animate().scaleX(1f).scaleY(1f)
                                .translationX(0f).translationY(0f)
                                .setDuration(180).start();
                    }
                    boolean простоеКасание = !приближали && !двигали[0]
                            && System.currentTimeMillis() - началоКасания[0] < 300;
                    if (простоеКасание && наКасание != null) наКасание.run();
                    return true;

                default:
                    break;
            }
            return true;
        });
    }

    /** Применить увеличение и сдвиг, не выпуская картинку за края. */
    private static void применить(View вьюха, float увеличение, float[] сдвиг) {
        float пределX = Math.max(0f, (увеличение - 1f) * вьюха.getWidth() / 2f);
        float пределY = Math.max(0f, (увеличение - 1f) * вьюха.getHeight() / 2f);
        сдвиг[0] = Math.max(-пределX, Math.min(пределX, сдвиг[0]));
        сдвиг[1] = Math.max(-пределY, Math.min(пределY, сдвиг[1]));
        вьюха.setPivotX(вьюха.getWidth() / 2f);
        вьюха.setPivotY(вьюха.getHeight() / 2f);
        вьюха.setScaleX(увеличение);
        вьюха.setScaleY(увеличение);
        вьюха.setTranslationX(сдвиг[0]);
        вьюха.setTranslationY(сдвиг[1]);
    }
}
