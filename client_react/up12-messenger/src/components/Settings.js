import React, { useState } from 'react';
import { toast } from 'react-toastify';
import { webSettings, setWebSetting } from '../api/webSettings';
import { enableWebPush } from '../webPush';
import '../styles/Settings.css';

/**
 * Настройки веб-клиента.
 *
 * Прежде их не было вовсе: звук уведомления звенел всегда, а что показывать
 * в уведомлении, решал не хозяин. В приложении на телефоне такой экран уже
 * есть — здесь те же самые переключатели, чтобы оба клиента вели себя
 * одинаково.
 */
const Settings = () => {
  const [sound, setSound] = useState(webSettings.notificationSound());
  const [preview, setPreview] = useState(webSettings.notificationPreview());
  const [код, setКод] = useState(null);
  const [ждём, setЖдём] = useState(false);

  /* Новый код восстановления. Прежний после этого не работает — код всегда
     один, иначе старый листок остаётся ключом навсегда. */
  const взятьКод = async () => {
    setЖдём(true);
    try {
      // Токен к запросам на бэкенд добавляет обёртка fetch (authToken.js)
      const ответ = await fetch('https://unlimitedpossibilities12.org/api/users/recovery-code', {
        method: 'POST',
      });
      const тело = await ответ.json().catch(() => ({}));
      if (!ответ.ok) throw new Error(тело.error || 'Could not get the code');
      setКод(тело.recoveryCode);
    } catch (ошибка) {
      toast.error(ошибка.message);
    } finally {
      setЖдём(false);
    }
  };

  const rows = [
    {
      key: 'sound',
      title: 'Sound',
      hint: 'Play a sound when a message arrives',
      value: sound,
      change: (on) => {
        setSound(on);
        setWebSetting('notificationSound', on);
      },
    },
    {
      key: 'preview',
      title: 'Show message text',
      hint: 'In notifications. Secret chats never show their text',
      value: preview,
      change: (on) => {
        setPreview(on);
        setWebSetting('notificationPreview', on);
        // Уведомление при закрытой вкладке рисует фоновый работник по тому,
        // что сервер помнит об этом браузере, — значит новую настройку надо
        // отправить сразу, а не ждать следующего запуска.
        enableWebPush(localStorage.getItem('userId'));
      },
    },
  ];

  return (
    <div className="up-settings">
      <h2>Settings</h2>
      <p className="up-settings-group">Notifications</p>

      {rows.map((row) => (
        <button
          type="button"
          key={row.key}
          className="up-settings-row"
          onClick={() => row.change(!row.value)}
        >
          <span className="up-settings-text">
            <span className="up-settings-title">{row.title}</span>
            <span className="up-settings-hint">{row.hint}</span>
          </span>
          <span className={`up-settings-switch ${row.value ? 'up-settings-switch-on' : ''}`}>
            <span className="up-settings-knob" />
          </span>
        </button>
      ))}

      <p className="up-settings-note">
        A browser shows notifications only while this page is open and only with its
        permission; the phone receives them even when the application is closed.
      </p>

      <p className="up-settings-group">Account</p>

      <div className="up-settings-block">
        <span className="up-settings-title">Recovery code</span>
        <span className="up-settings-hint">
          The only way back if you forget your password: there is no email or phone
          number in this account. Getting a new code cancels the previous one.
        </span>

        {код && <div className="up-settings-code">{код}</div>}

        <button type="button" className="up-settings-button" onClick={взятьКод} disabled={ждём}>
          {ждём ? 'Please wait…' : код ? 'Get another code' : 'Get a new code'}
        </button>

        {код && (
          <span className="up-settings-hint">
            Write it down now — it is shown once and cannot be looked up later.
          </span>
        )}
      </div>
    </div>
  );
};

export default Settings;
