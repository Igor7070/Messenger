package com.example.unlimitedpossibilities12.messenger;

/**
 * Звонки, которые человек только что убрал.
 *
 * Карточки читаются с сервера заново при каждом входе в переписку. Пока
 * ответы на удаление в пути — а набором их бывает десяток, — перезаход
 * успевает прочитать список, где убранное ещё на месте: карточки
 * мелькали и пропадали снова. Поэтому помним их у себя и не показываем,
 * даже если сервер пока отдаёт.
 *
 * Память недолгая: через пять минут запись забывается — к этому времени
 * сервер отвечает всем одно и то же.
 */
public final class УбранныеЗвонки {

    private static final java.util.Map<Long, Long> КОГДА_УБРАЛИ =
            java.util.Collections.synchronizedMap(new java.util.HashMap<Long, Long>());

    /** Сколько помним: дольше незачем, сервер к тому времени согласен. */
    private static final long ПАМЯТЬ_МС = 5 * 60 * 1000L;

    private УбранныеЗвонки() {
    }

    /** Запомнить, что этот звонок убран. */
    public static void запомнить(long номер) {
        КОГДА_УБРАЛИ.put(номер, System.currentTimeMillis());
    }

    /** Убирали ли мы его только что. */
    public static boolean убран(long номер) {
        Long когда = КОГДА_УБРАЛИ.get(номер);
        if (когда == null) return false;
        if (System.currentTimeMillis() - когда > ПАМЯТЬ_МС) {
            КОГДА_УБРАЛИ.remove(номер);
            return false;
        }
        return true;
    }
}
