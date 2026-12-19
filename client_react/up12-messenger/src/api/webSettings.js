/**
 * Настройки веб-клиента.
 *
 * Хранятся у этого браузера: это его дело, звенеть ли ему и показывать ли
 * текст сообщения в уведомлении. Звук — целиком местное дело, окно для него
 * и так открыто. А вот «показывать текст» уезжает на сервер вместе с
 * push-токеном (webPush.js), как и на телефоне: уведомление при закрытой
 * вкладке рисует фоновый работник, и текст в него кладёт сервер.
 */
const KEY = 'up_web_settings';

const read = () => {
  try {
    return JSON.parse(localStorage.getItem(KEY) || '{}');
  } catch {
    return {}; // приватный режим или испорченная запись
  }
};

const write = (values) => {
  try {
    localStorage.setItem(KEY, JSON.stringify(values));
  } catch {
    /* ничего не поделать — настройка проживёт до перезагрузки */
  }
};

export const webSettings = {
  notificationSound: () => read().notificationSound !== false,
  notificationPreview: () => read().notificationPreview !== false,
};

export const setWebSetting = (name, value) => {
  const values = read();
  values[name] = value;
  write(values);
};
