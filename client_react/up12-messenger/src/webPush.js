/*
 * Push-уведомления в браузере.
 *
 * Системные уведомления у нас уже есть (desktopNotifications.js), но живут
 * они, пока открыта вкладка: закрыл — и человек ничего не узнает. Push идут
 * через Firebase, тот же проект, что у приложения на Android, и будят
 * фонового работника (public/firebase-messaging-sw.js) даже без вкладки.
 *
 * В уведомлении уходит только «от кого» и id переписки — текст сервер
 * кладёт лишь туда, где владелец устройства это разрешил, а секретной
 * переписки это не касается вовсе: её текста у сервера нет.
 */

import { initializeApp, getApps } from 'firebase/app';
import { getMessaging, getToken, deleteToken, isSupported } from 'firebase/messaging';
import { setPushActive } from './desktopNotifications';
import { webSettings } from './api/webSettings';

const НАСТРОЙКИ = {
  apiKey: 'AIzaSyDYllD9QzF1J8tAtBZXiUhoY4wQFzrrmag',
  authDomain: 'messenger-up12.firebaseapp.com',
  projectId: 'messenger-up12',
  storageBucket: 'messenger-up12.firebasestorage.app',
  messagingSenderId: '771644042850',
  appId: '1:771644042850:web:4f5e8dd259bbb85d7aab3b',
};

/* Открытый ключ подписки (Firebase → Cloud Messaging → Web Push certificates).
   Он не секрет: такой ключ лежит в коде любого сайта с уведомлениями. */
const КЛЮЧ = 'BNsjzchqrt_FSGUHQAruwCU6_Uds3-bGjnWaWeuxbq3gjyOFwPkyXb_ouAmXR3t0PgOgWm3J76GotGgmQ-1Dvyg';

const АДРЕС = 'https://unlimitedpossibilities12.org/api/push/token';
const ПАМЯТЬ = 'webPushToken';
const РАБОТНИК = `${process.env.PUBLIC_URL || ''}/firebase-messaging-sw.js`;

let идётВключение = false;

const запомненныйТокен = () => {
  try { return localStorage.getItem(ПАМЯТЬ); } catch { return null; }
};

const запомнить = (токен) => {
  try {
    if (токен) localStorage.setItem(ПАМЯТЬ, токен);
    else localStorage.removeItem(ПАМЯТЬ);
  } catch { /* приватный режим */ }
};

const приложение = () => (getApps().length ? getApps()[0] : initializeApp(НАСТРОЙКИ));

/**
 * Подписать этот браузер на уведомления.
 *
 * Зовётся после входа в аккаунт и при каждом запуске с уже открытой сессией:
 * токен Firebase меняется сам по себе (чистка данных сайта, переустановка
 * браузера), и сервер должен знать нынешний.
 *
 * Молча ничего не делает, если разрешение не дано, — спрашивает его
 * UserInteractionContext в ответ на действие человека, иначе браузер
 * запрос отклонит.
 */
export const enableWebPush = async (userId) => {
  if (!userId || идётВключение) return null;
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return null;
  if (!('serviceWorker' in navigator)) return null;

  идётВключение = true;
  try {
    if (!(await isSupported())) return null; // например Safari на iPhone без установки на домашний экран

    const регистрация = await navigator.serviceWorker.register(РАБОТНИК);
    const токен = await getToken(getMessaging(приложение()), {
      vapidKey: КЛЮЧ,
      serviceWorkerRegistration: регистрация,
    });
    if (!токен) return null;

    await fetch(АДРЕС, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        userId: String(userId),
        token: токен,
        platform: 'web',
        // Показывать ли текст сообщения — решает хозяин браузера. Прежде
        // здесь всегда стояло «да», и выключенная настройка работала только
        // внутри страницы, а в push текст приходил всё равно.
        showText: String(webSettings.notificationPreview()),
      }),
    });
    запомнить(токен);
    // Дальше об уведомлениях говорит фоновый работник, страница молчит
    setPushActive(true);
    return токен;
  } catch (ошибка) {
    console.warn('Push в браузере не включились:', ошибка);
    return null;
  } finally {
    идётВключение = false;
  }
};

/**
 * Отписаться — при выходе из аккаунта.
 *
 * Без этого следующему человеку за тем же компьютером сыпались бы чужие
 * уведомления: токен привязан к браузеру, а не к имени.
 */
export const disableWebPush = async () => {
  setPushActive(false);
  const токен = запомненныйТокен();
  запомнить(null);
  if (!токен) return;
  try {
    await fetch(АДРЕС, {
      method: 'DELETE',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token: токен }),
    });
  } catch { /* сервер недоступен — токен всё равно забыт на этой стороне */ }
  try {
    if (await isSupported()) await deleteToken(getMessaging(приложение()));
  } catch { /* Firebase уже забыл его сам */ }
};
