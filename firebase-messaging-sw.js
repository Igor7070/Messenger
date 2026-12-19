/*
 * Фоновые уведомления браузера.
 *
 * Это единственная часть сайта, которая живёт, когда вкладка закрыта:
 * браузер будит её, получив push от Firebase, и она рисует уведомление.
 * Уведомления о сообщениях — её забота всегда, когда на сайт не смотрят:
 * вкладки нет, она свёрнута или человек в другом окне. Страница рисует их
 * сама (desktopNotifications.js) только если push почему-то не включились.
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
   * Молчим, только если на сайт и правда смотрят: вкладка открыта, видна и
   * окно впереди остальных. Раньше хватало самой вкладки — и сообщение
   * проходило беззвучно, пока человек работал в другом окне: страница своё
   * уведомление придерживает (она не на виду), а мы придерживали своё
   * (вкладка есть). Теперь в этом случае говорим мы.
   *
   * Звонок — исключение: его уведомление висит до ответа, и гасит его сама
   * страница, когда звонок завершился. Нам такое не погасить, поэтому при
   * любой открытой вкладке звонок оставляем ей.
   */
  const вкладки = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
  const наВиду = вкладки.some((в) => в.visibilityState === 'visible' && в.focused);
  if (наВиду) return;
  if (данные.roomId && вкладки.length > 0) return;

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
  // У групп свой экран. Прежде сюда приходил только признак «секретная», и
  // групповое сообщение вело в переписку вдвоём с номером группы — пустой
  // экран вместо чата.
  const секретная = String(данные.secret) === 'true';
  const групповая = String(данные.group) === 'true';
  const экран = секретная ? 'secret-chat' : групповая ? 'chat' : 'private-chat';
  return `${САЙТ}#/${экран}/${данные.chatId}`;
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
