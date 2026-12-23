package com.example.unlimitedpossibilities12.messenger.video;

import android.util.Log;

import java.io.RandomAccessFile;

/**
 * Починка времени в снятом ролике.
 *
 * У задней камеры этого телефона первый кадр приходит с отметкой из другого
 * отсчёта времени: в таблице длительностей он «длится» часы, а остальные кадры
 * идут как положено. Проигрыватель верит таблице — ролик на пять секунд
 * объявляет себя тринадцатичасовым, ползунок стоит у начала, заставка выходит
 * чёрной. Железо это чинить не умеет, CameraX про этот телефон не знает,
 * поэтому правим сами, сразу после записи.
 *
 * Правка точечная: нелепую первую длительность заменяем обычной и
 * пересчитываем три числа — длительность дорожки, её же в шкале фильма и
 * длительность самого фильма. Размеры коробок не меняются, значит и смещения
 * в файле остаются прежними.
 */
final class ВремяРолика {

    private static final String TAG = "ВремяРолика";

    private ВремяРолика() {
    }

    /** @return true, если файл пришлось править. */
    static boolean починить(java.io.File файл) {
        try (RandomAccessFile поток = new RandomAccessFile(файл, "rw")) {
            long[] место = найтиВерхнюю(поток, 0, поток.length(), "moov");
            if (место == null) return false;

            byte[] moov = new byte[(int) место[1]];
            поток.seek(место[0]);
            поток.readFully(moov);

            if (!поправить(moov)) return false;

            поток.seek(место[0]);
            поток.write(moov);
            Log.d(TAG, "Время в ролике выправлено: " + файл.getName());
            return true;
        } catch (Exception е) {
            Log.e(TAG, "Не вышло выправить время в ролике", е);
            return false;
        }
    }

    /** Ищем коробку верхнего уровня: её смещение и размер. */
    private static long[] найтиВерхнюю(RandomAccessFile поток, long с, long до, String имя)
            throws Exception {
        long i = с;
        byte[] голова = new byte[8];
        while (i + 8 <= до) {
            поток.seek(i);
            поток.readFully(голова);
            long размер = число32(голова, 0);
            String тип = new String(голова, 4, 4, "ISO-8859-1");
            if (размер == 1) {
                byte[] большой = new byte[8];
                поток.readFully(большой);
                размер = число64(большой, 0);
            } else if (размер == 0) {
                размер = до - i;
            }
            if (размер < 8) return null;
            if (имя.equals(тип)) return new long[]{i, размер};
            i += размер;
        }
        return null;
    }

    // ---------- разбор moov в памяти ----------

    private static boolean поправить(byte[] moov) {
        int mvhd = найти(moov, 8, moov.length, "mvhd");
        if (mvhd < 0) return false;
        int шкалаФильма = (int) шкалаИзГоловы(moov, mvhd, true);
        if (шкалаФильма <= 0) return false;

        boolean чинили = false;
        long самаяДлинная = 0;

        int i = 8;
        while (i + 8 <= moov.length) {
            long размер = число32(moov, i);
            String тип = тип(moov, i);
            if (размер < 8) break;
            if ("trak".equals(тип)) {
                long длитДорожки = дорожка(moov, i, (int) (i + размер), шкалаФильма);
                if (длитДорожки < 0) {
                    чинили = true;
                    длитДорожки = -длитДорожки - 1;
                }
                самаяДлинная = Math.max(самаяДлинная, длитДорожки);
            }
            i += размер;
        }

        if (!чинили) return false;
        if (самаяДлинная > 0) записать(moov, mvhd + (версия(moov, mvhd) == 1 ? 32 : 24),
                самаяДлинная, версия(moov, mvhd) == 1);
        return true;
    }

    /**
     * Разбор одной дорожки.
     *
     * @return её длительность в шкале фильма; со знаком минус и смещением на
     * единицу, если дорожку пришлось править (иначе ноль не отличить).
     */
    private static long дорожка(byte[] moov, int с, int до, int шкалаФильма) {
        int tkhd = найти(moov, с + 8, до, "tkhd");
        int mdia = найти(moov, с + 8, до, "mdia");
        if (mdia < 0) return 0;
        int концаMdia = (int) (mdia + число32(moov, mdia));
        int hdlr = найти(moov, mdia + 8, концаMdia, "hdlr");
        int mdhd = найти(moov, mdia + 8, концаMdia, "mdhd");
        if (hdlr < 0 || mdhd < 0) return 0;

        boolean видео = "vide".equals(новаяСтрока(moov, hdlr + 16));
        long шкала = шкалаИзГоловы(moov, mdhd, false);
        if (шкала <= 0) return 0;

        long длительность = длительностьMdhd(moov, mdhd);
        boolean правили = false;

        if (видео) {
            int minf = найти(moov, mdia + 8, концаMdia, "minf");
            int stbl = minf < 0 ? -1 : найти(moov, minf + 8, (int) (minf + число32(moov, minf)), "stbl");
            int stts = stbl < 0 ? -1 : найти(moov, stbl + 8, (int) (stbl + число32(moov, stbl)), "stts");
            if (stts >= 0) {
                long новая = выправитьДлительности(moov, stts, шкала);
                if (новая > 0) {
                    длительность = новая;
                    правили = true;
                    записатьMdhd(moov, mdhd, длительность);
                }
            }
        }

        long вШкалеФильма = шкала == 0 ? 0 : длительность * шкалаФильма / шкала;
        if (правили && tkhd >= 0) {
            записать(moov, tkhd + (версия(moov, tkhd) == 1 ? 36 : 28),
                    вШкалеФильма, версия(moov, tkhd) == 1);
        }
        return правили ? -(вШкалеФильма + 1) : вШкалеФильма;
    }

    /**
     * Нелепо длинный первый кадр заменяем обычным.
     *
     * @return новая длительность дорожки, или 0, если править нечего.
     */
    private static long выправитьДлительности(byte[] moov, int stts, long шкала) {
        int записей = (int) число32(moov, stts + 12);
        if (записей < 2) return 0;

        int первая = stts + 16;
        long сколькоПервых = число32(moov, первая);
        long дельтаПервых = число32(moov, первая + 4);
        // Запись таблицы — это пара чисел: сколько кадров и их длительность.
        // Длительность второй записи лежит через три числа от начала первой.
        long дельтаВторых = число32(moov, первая + 12);
        if (дельтаВторых <= 0) return 0;

        // Кадр длиной больше пяти секунд при соседях по тридцатой доле —
        // это не кадр, это сбитые часы.
        boolean нелепо = сколькоПервых == 1
                && дельтаПервых > дельтаВторых * 10L
                && дельтаПервых > шкала * 5;
        if (!нелепо) return 0;

        записать32(moov, первая + 4, дельтаВторых);

        long всего = 0;
        for (int k = 0; k < записей; k++) {
            long сколько = число32(moov, первая + k * 8);
            long дельта = число32(moov, первая + k * 8 + 4);
            всего += сколько * дельта;
        }
        return всего;
    }

    // ---------- мелкая работа с коробками ----------

    private static int найти(byte[] д, int с, int до, String имя) {
        int i = с;
        while (i + 8 <= до && i + 8 <= д.length) {
            long размер = число32(д, i);
            if (размер < 8) return -1;
            if (имя.equals(тип(д, i))) return i;
            i += размер;
        }
        return -1;
    }

    private static String тип(byte[] д, int i) {
        return new String(д, i + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private static String новаяСтрока(byte[] д, int i) {
        return new String(д, i, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private static int версия(byte[] д, int коробка) {
        return д[коробка + 8] & 0xFF;
    }

    /** Шкала из mvhd или mdhd — они устроены одинаково. */
    private static long шкалаИзГоловы(byte[] д, int коробка, boolean фильм) {
        return версия(д, коробка) == 1 ? число32(д, коробка + 28) : число32(д, коробка + 20);
    }

    private static long длительностьMdhd(byte[] д, int mdhd) {
        return версия(д, mdhd) == 1 ? число64(д, mdhd + 32) : число32(д, mdhd + 24);
    }

    private static void записатьMdhd(byte[] д, int mdhd, long значение) {
        записать(д, mdhd + (версия(д, mdhd) == 1 ? 32 : 24), значение, версия(д, mdhd) == 1);
    }

    private static void записать(byte[] д, int куда, long значение, boolean восьмёрка) {
        if (восьмёрка) записать64(д, куда, значение);
        else записать32(д, куда, значение);
    }

    private static long число32(byte[] д, int i) {
        return ((long) (д[i] & 0xFF) << 24) | ((д[i + 1] & 0xFF) << 16)
                | ((д[i + 2] & 0xFF) << 8) | (д[i + 3] & 0xFF);
    }

    private static long число64(byte[] д, int i) {
        long в = 0;
        for (int k = 0; k < 8; k++) в = (в << 8) | (д[i + k] & 0xFF);
        return в;
    }

    private static void записать32(byte[] д, int i, long в) {
        д[i] = (byte) (в >> 24);
        д[i + 1] = (byte) (в >> 16);
        д[i + 2] = (byte) (в >> 8);
        д[i + 3] = (byte) в;
    }

    private static void записать64(byte[] д, int i, long в) {
        for (int k = 0; k < 8; k++) д[i + k] = (byte) (в >> (56 - 8 * k));
    }
}
