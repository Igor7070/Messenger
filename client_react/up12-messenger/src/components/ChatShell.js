import React, { useCallback, useEffect, useState } from 'react';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';
import ChatList from './ChatList';
import People from './People';
import Calls from './Calls';
import UserProfile from './UserProfile';
import IncomingCallNotification from './IncomingCallNotification';
import VoiceCall from './VoiceCall';
import VideoCall from './VideoCall';
import VoiceCallWithTranslate from './VoiceCallWithTranslate';
import GroupCallActivity from './GroupCallActivity';
import { useCallWebSocket } from '../context/CallWebSocketContext';
import { enableWebPush } from '../webPush';
import '../styles/tokens.css';
import '../styles/ChatShell.css';
import '../styles/ShellPages.css';

/**
 * Каркас мессенджера: слева список разговоров, справа открытая переписка.
 *
 * Раньше каждый чат был отдельной страницей: при переходе список собирался
 * заново и заново поднималось STOMP-соединение. Теперь меняется только правая
 * часть, а список остаётся на месте — как в веб-клиентах Telegram и WhatsApp.
 *
 * На узком экране колонки не помещаются рядом, поэтому видна одна: пока чат не
 * выбран — список, после выбора — переписка, «назад» возвращает к списку.
 */
const ChatShell = () => {
  const location = useLocation();
  const navigate = useNavigate();
  /**
   * Входящий звонок — на каркасе, а не на страницах.
   *
   * Раньше окошко «вам звонят» рисовали сами страницы: список людей, звонки,
   * профиль, переписка. Когда разделы стали окнами поверх каркаса, на пустом
   * экране не осталось ни одной такой страницы — звонок приходил, звенел, а
   * принять его было негде. Теперь оно живёт в каркасе и появляется в любом
   * месте приложения.
   */
  const {
    incomingCall, acceptCall, rejectCall, silenceRingtone, ringtoneSilenced,
    activeCall, closeCall, callMinimized, setCallMinimized,
  } = useCallWebSocket();

  // Люди живут не разделом, а окошком поверх приложения — как «Контакты» в
  // телеграме: открыл, выбрал, кого написать, и вернулся к той же переписке.
  // Прежний адрес /contacts остался рабочим: по нему окно просто открывается.
  const [peopleOpen, setPeopleOpen] = useState(false);
  const [callsOpen, setCallsOpen] = useState(false);

  /**
   * Разговор начался — окна разделов своё отслужили.
   *
   * Групповой звонок заводят из «Calls»: отмечают, кого позвать, и
   * нажимают «позвонить». Окно выбора при этом оставалось открытым и
   * закрывало собой начавшийся разговор.
   */
  useEffect(() => {
    if (!activeCall) return;
    setCallsOpen(false);
    setPeopleOpen(false);
  }, [activeCall]);

  /*
   * Уведомления при закрытой вкладке.
   *
   * Подписываемся не только после входа: токен Firebase живёт своей жизнью —
   * меняется, когда чистят данные сайта или переустанавливают браузер, — а
   * человек после этого может не входить заново месяцами. Поэтому сверяемся
   * при каждом запуске с открытой сессией; сервер хранит токен по ключу, так
   * что повторная отправка того же ничего не плодит.
   */
  useEffect(() => {
    const userId = localStorage.getItem('userId');
    if (userId) enableWebPush(userId);
  }, []);
  // Новая группа заводится из окна людей: «New chat» ведёт туда же,
  // и строка «New group» стоит там первой — как в привычных мессенджерах.
  const [groupWanted, setGroupWanted] = useState(0);
  const peopleRoute = location.pathname === '/contacts';
  const callsRoute = location.pathname === '/calls';
  const profileRoute = /^\/user\/[^/]+$/.test(location.pathname);
  // Во время разговора экран занят своими кнопками, и наша круглая стрелка
  // в углу легла бы поверх них, а нажатие увело бы со звонка.
  const звонокИдёт = /^\/(voice-call|video-call|group-call|voice-call-translate)/.test(location.pathname);
  // У переписки своя кнопка возврата внутри шапки: она там сама встаёт
  // по середине строки. Плавающую оставляем остальным страницам.
  const этоПереписка = /^\/(private-chat|chat|secret-chat)\//.test(location.pathname);

  useEffect(() => {
    if (peopleRoute) setPeopleOpen(true);
    if (callsRoute) setCallsOpen(true);
  }, [peopleRoute, callsRoute]);

  const closePeople = useCallback(() => {
    setPeopleOpen(false);
    if (peopleRoute) navigate('/', { replace: true });
  }, [peopleRoute, navigate]);

  const closeCalls = useCallback(() => {
    setCallsOpen(false);
    if (callsRoute) navigate('/', { replace: true });
  }, [callsRoute, navigate]);
  // Правая часть занята, когда открыт разговор или раздел — люди,
  // звонки, профиль. На узком экране тогда виден только он, а список
  // уезжает за край, как и раньше при открытой переписке.
  /*
   * Свёрнутый разговор экрана не занимает.
   *
   * У звонка свой адрес — /group-call и подобные, — но своей страницы по
   * нему нет: страница только заводит разговор и рисует null, а окно
   * звонка висит поверх каркаса. Пока окно открыто, это и не видно. А
   * свёрнутое окно прячется совсем, и на телефоне получался пустой экран:
   * список спрятан, потому что «занято», а на его месте — ничего, одна
   * полоска разговора сверху. Сворачивают как раз затем, чтобы вернуться
   * в приложение, не обрывая разговор.
   */
  const свёрнутыйЗвонок = звонокИдёт && callMinimized;
  const chatOpen = location.pathname !== '/' && !peopleRoute && !callsRoute
    && !profileRoute && !свёрнутыйЗвонок;

  // Страница целиком не прокручивается: прокрутка живёт внутри колонок.
  // Иначе у окна появляется вторая полоса справа и всё содержимое уезжает
  // вместе с шапкой из-за пары лишних пикселей высоты.
  useEffect(() => {
    document.body.classList.add('up-no-scroll');
    return () => document.body.classList.remove('up-no-scroll');
  }, []);

  return (
    <div className={`up-shell ${chatOpen ? 'up-shell-open' : ''}`}>
      <ChatList
        onOpenPeople={() => setPeopleOpen(true)}
        onOpenCalls={() => setCallsOpen(true)}
        groupWanted={groupWanted}
      />
      <main className="up-shell-content">
        {/*
          Выход из переписки на телефоне. Колонка со списком на узком экране
          уезжает за край, а своей кнопки «назад» у переписки не было: вернуться
          можно было только стрелкой браузера — а её нет, если сайт открыт с
          рабочего стола как приложение.
        */}
        {chatOpen && !звонокИдёт && !этоПереписка && (
          <button
            type="button"
            className="up-shell-back"
            title="Back to chats"
            aria-label="Back to chats"
            onClick={() => navigate('/')}
          >
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <path d="M15 5l-7 7 7 7" />
            </svg>
          </button>
        )}
        {chatOpen ? (
          <Outlet />
        ) : (
          <div className="up-shell-placeholder">
            <p>Select a conversation to start</p>
          </div>
        )}
      </main>
      {peopleOpen && (
        <People
          onClose={closePeople}
          onNewGroup={() => { closePeople(); setGroupWanted((n) => n + 1); }}
        />
      )}
      {callsOpen && <Calls onClose={closeCalls} />}
      {profileRoute && <UserProfile onClose={() => navigate('/', { replace: true })} />}
      {/* Разговор идёт поверх переписки и переживает переход в другой чат:
          прежде он был страницей, и уйти с неё значило оборвать звонок */}
      {activeCall && activeCall.type === 'group' && (
        <GroupCallActivity
          key={activeCall.key}
          call={activeCall}
          minimized={callMinimized}
          onMinimize={() => setCallMinimized(!callMinimized)}
          onClose={() => {
            closeCall();
            if (location.pathname.startsWith('/group-call')) navigate('/', { replace: true });
          }}
        />
      )}
      {activeCall && activeCall.type === 'video' && (
        <VideoCall
          key={activeCall.roomId}
          call={activeCall}
          minimized={callMinimized}
          onMinimize={() => setCallMinimized(!callMinimized)}
          onClose={() => {
            closeCall();
            if (location.pathname.startsWith('/video-call')) navigate('/', { replace: true });
          }}
        />
      )}
      {activeCall && activeCall.type === 'translate' && (
        <VoiceCallWithTranslate
          key={activeCall.roomId}
          call={activeCall}
          minimized={callMinimized}
          onMinimize={() => setCallMinimized(!callMinimized)}
          onClose={() => {
            closeCall();
            if (location.pathname.startsWith('/voice-call-translate')) navigate('/', { replace: true });
          }}
        />
      )}
      {activeCall && activeCall.type === 'voice' && (
        <VoiceCall
          key={activeCall.roomId}
          call={activeCall}
          minimized={callMinimized}
          onMinimize={() => setCallMinimized(!callMinimized)}
          onClose={() => {
            closeCall();
            // Уходим и с адреса: иначе он остаётся на /voice-call/<комната>,
            // и перезагрузка страницы заводит разговор заново
            if (location.pathname.startsWith('/voice-call')) navigate('/', { replace: true });
          }}
        />
      )}
      {incomingCall && (
        <IncomingCallNotification
          callerId={incomingCall.callerId}
          callerName={incomingCall.callerName || incomingCall.initiatorName || 'Unknown'}
          avatar={incomingCall.avatar}
          callType={incomingCall.type || incomingCall.callType}
          onAccept={() => acceptCall(navigate)}
          onReject={rejectCall}
          onSilence={silenceRingtone}
          silenced={ringtoneSilenced}
        />
      )}
    </div>
  );
};

export default ChatShell;
