/*
 * Фоновые уведомления браузера.
 *
 * Это единственная часть сайта, которая живёт, когда вкладка закрыта:
 * браузер будит её, получив push от Firebase, и она рисует уведомление.
 * Внутри страницы уведомления показывает desktopNotifications.js — здесь
 * только то, что происходит, когда страницы нет вовсе.
 *
 * Firebase SDK сюда намеренно не тянем: с чужого адреса в работника он
 * грузится лишним шагом и привязывает нас к версии, а всё, что нам нужно,
 * — это событие push и его данные. В уведомлении приходит только «от кого»
 * и id переписки; текст приходит, если владелец устройства это разрешил.
 */

/** Адрес сайта с учётом подпапки (на GitHub Pages это /Messenger/). */
const САЙТ = self.registration.scope;

self.addEventListener('push', (event) => {
  if (!event.data) return;
  let письмо;
  try {
    письмо = event.data.json();
  } catch {
    return; // не наш формат — молчим
  }
  const данные = { ...(письмо.data || {}), ...(письмо.notification || {}) };
  event.waitUntil(показать(данные));
});

async function показать(данные) {
  /*
   * Если открыта хоть одна вкладка сайта, уведомление покажет она сама —
   * у неё живое соединение и она знает, открыт ли сейчас этот самый чат.
   * Иначе человек увидел бы одно и то же дважды.
   */
  const вкладки = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
  if (вкладки.length > 0) return;

  const заголовок = данные.title || 'Messenger UP12';
  const текст = данные.body || 'New message';
  await self.registration.showNotification(заголовок, {
    body: текст,
    icon: `${САЙТ}logo192.png`,
    badge: `${САЙТ}logo192.png`,
    // Одинаковая метка заменяет прежнее уведомление, а не копит их стопкой
    tag: данные.chatId ? `chat:${данные.chatId}` : 'up12',
    renotify: true,
    data: { url: куда(данные) },
  });
}

/** Куда вести по нажатию: в ту самую переписку, а для звонка — на главную. */
function куда(данные) {
  if (данные.roomId) return `${САЙТ}#/`; // звонок ведём на главную: там его подхватит живое соединение
  if (!данные.chatId) return САЙТ;
  const секретная = String(данные.secret) === 'true';
  return `${САЙТ}#/${секретная ? 'secret-chat' : 'private-chat'}/${данные.chatId}`;
}

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const адрес = (event.notification.data && event.notification.data.url) || САЙТ;
  event.waitUntil((async () => {
    const вкладки = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const вкладка of вкладки) {
      if (!вкладка.url.startsWith(САЙТ)) continue;
      await вкладка.focus();
      if ('navigate' in вкладка) await вкладка.navigate(адрес);
      return;
    }
    await self.clients.openWindow(адрес);
  })());
});

// Новый работник берётся за дело сразу, не дожидаясь закрытия старых вкладок
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));
