import React, { useEffect, useRef, useState } from 'react';
import { stompAuthHeaders } from '../authToken';
import { useParams, useLocation, useNavigate } from 'react-router-dom';
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import axios from 'axios'; // NEW: Добавляем импорт axios
import { useNotification } from '../context/NotificationContext';
import '../styles/VideoCall.css';
import '../styles/VoiceCall.css';
import { createCallGuard, CallSecurity } from '../utils/callGuard';
import { можноПоказатьЭкран } from '../utils/показЭкрана';

// Подпись под замком на экране звонка
const securityLabel = (state) => {
  switch (state) {
    case CallSecurity.CONFIRMED:
      return 'Encrypted \u00b7 confirmed by you';
    case CallSecurity.VERIFIED:
      return 'Encrypted \u00b7 verified';
    case CallSecurity.NEW_DEVICE:
      return 'Encrypted \u00b7 new device';
    case CallSecurity.CHANGED:
      return 'The key of a known device has changed';
    case CallSecurity.FAILED:
      return 'Could not verify the other side';
    case CallSecurity.ENCRYPTED:
      return 'Encrypted';
    default:
      return 'Checking the connection\u2026';
  }
};

// Что человеку делать с этим кодом
const securityExplanation = (state) => {
  switch (state) {
    case CallSecurity.CHANGED:
      return 'This device called you before with a different key. That happens after a reinstall — but it is also how an attempt to listen in would look. Compare the code aloud before you say anything private.';
    case CallSecurity.CONFIRMED:
      return 'You have confirmed this device by code. If its key ever changes, you will be warned.';
    case CallSecurity.NEW_DEVICE:
      return 'You have not spoken to this device before, so there was nothing to compare against. Read the code aloud once, and any later swap will show.';
    case CallSecurity.ENCRYPTED:
      return 'The other side did not sign the connection, so we could not confirm who answered. The call is still encrypted.';
    default:
      return 'Voice and video in this call are encrypted between the devices; the server only passes the connection details. The code below is the same on both sides — read it aloud once, and nobody can slip in between you.';
  }
};

const VideoCall = ({ recipientId, call = {}, minimized = false, onMinimize, onClose }) => {
  const navigate = useNavigate();
  const notify = useNotification();
  const params = useParams();
  const location = useLocation();
  /* Окно видеозвонка живёт в каркасе и получает всё свойствами — как
     голосовое. Прежде это была отдельная страница: под окном пустота,
     списка чатов не видно, и уйти в другую переписку, не оборвав
     разговор, было нельзя. Переход по ссылке остался запасным путём. */
  const fromRoute = location.state || {};
  const roomId = call.roomId || params.roomId;
  const incomingCall = call.incomingCall !== undefined ? call.incomingCall : (fromRoute.incomingCall || null);
  const isCaller = call.isCaller !== undefined ? call.isCaller : Boolean(fromRoute.isCaller);
  const currentUserId = call.currentUserId || fromRoute.currentUserId || null;
  const callerName = call.callerName || fromRoute.callerName || '';
  const recipientName = call.recipientName || fromRoute.recipientName || '';
  const localVideoRef = useRef(null);
  const remoteVideoRef = useRef(null);
  const peerConnectionRef = useRef(null);
  const stompClient = useRef(null);
  const [incomingCallState, setIncomingCallState] = useState(incomingCall);
  const [isWaiting, setIsWaiting] = useState(false);
  const [callDuration, setCallDuration] = useState(0);
  const [videoOrientation, setVideoOrientation] = useState('horizontal'); // 'horizontal' или 'vertical'
  /* Окно видеозвонка собрано тем же языком, что и голосовое: шапка с
     именем, временем и замком, картинка во всё окно, своя — уголком,
     внизу круглые кнопки. Прежде здесь была коробка посреди страницы
     с надписью «Video call with …» и двумя кнопками: «переключить на
     вертикаль» и «положить трубку» — ни микрофона, ни камеры. */
  const localStreamRef = useRef(null);
  const [muted, setMuted] = useState(false);
  /* Своя картинка появляется, когда камера и правда открылась: на
     машине без камеры в углу висел пустой прямоугольник. */
  const [isCameraOn, setIsCameraOn] = useState(false);
  /* Пока кадров нет — показываем снимок и «No video»: иначе чёрный
     прямоугольник и не понять, то ли связь, то ли камера выключена. */
  const [partnerCameraOn, setPartnerCameraOn] = useState(false);
  const [isScreenOn, setIsScreenOn] = useState(false);
  // Экран собеседника показываем целиком: обрезать слова по краям нельзя
  const [partnerScreenOn, setPartnerScreenOn] = useState(false);
  const screenStreamRef = useRef(null);
  const screenSenderRef = useRef(null);
  const [partner, setPartner] = useState(null);
  const [remoteAspect, setRemoteAspect] = useState(null);
  const [stageSize, setStageSize] = useState(null);
  const ringtoneRef = useRef(new Audio('https://igor7070.github.io/Messenger/incoming_dial_tone.mp3'));
  const hasNotifiedEndCall = useRef(false); // Флаг для предотвращения дублирования тостов в endCall
  const hasNotifiedAcceptCall = useRef(false); // Флаг для предотвращения дублирования тостов acceptCall
  const hasNotifiedRejectCall = useRef(false); // Флаг для предотвращения дублирования тостов rejectCall
  const hasSavedCall = useRef(false); // NEW: Флаг для предотвращения двойного сохранения звонка

  // Номер собеседника вынимаем из названия комнаты: room-<звонящий>-<кому>
  const партнёрИзКомнаты = (() => {
    const части = String(roomId || '').split('-');
    const пара = части.slice(1).filter((часть) => /^[0-9]+$/.test(часть));
    return пара.find((id) => String(id) !== String(currentUserId)) || null;
  })();

  useEffect(() => {
    if (!партнёрИзКомнаты) return undefined;
    let жив = true;
    (async () => {
      try {
        const ответ = await fetch(`https://unlimitedpossibilities12.org/api/users/${партнёрИзКомнаты}`);
        if (ответ.ok && жив) setPartner(await ответ.json());
      } catch (ошибка) {
        console.warn('Не вышло узнать собеседника:', ошибка);
      }
    })();
    return () => { жив = false; };
  }, [партнёрИзКомнаты]);

  /* Размер картинки считаем сами: форму даёт кадр, пределы — окно.
     Так же сделано в голосовом звонке, иначе вертикальный кадр с
     телефона ложится между чёрных полей. */
  useEffect(() => {
    if (!remoteAspect) { setStageSize(null); return undefined; }
    const [ш, в] = remoteAspect.split('/').map((часть) => Number(часть.trim()));
    const форма = ш / в;
    const посчитать = () => {
      /* На телефоне размер сцене не задаём: счёт ниже про настольный вид,
         где рядом стоит список переписок, и «минус 420» на экране в 411
         точек уходит в минус. Подробнее — в VoiceCall.js. */
      if (window.innerWidth <= 800) { setStageSize(null); return; }
      const свободно = {
        ширина: Math.min(760, Math.max(300, window.innerWidth - 420)),
        высота: Math.min(640, Math.max(240, window.innerHeight - 230)),
      };
      let ширина = свободно.ширина;
      let высота = ширина / форма;
      if (высота > свободно.высота) {
        высота = свободно.высота;
        ширина = высота * форма;
      }
      setStageSize({ width: Math.round(ширина), height: Math.round(высота) });
    };
    посчитать();
    window.addEventListener('resize', посчитать);
    return () => window.removeEventListener('resize', посчитать);
  }, [remoteAspect]);

  useEffect(() => {
    if (isCaller) {
      setIsWaiting(true);
      ringtoneRef.current.loop = true;
      ringtoneRef.current.play().catch((error) => {
        console.error('Error playing ringtone:', error);
      });
    }

    return () => {
      ringtoneRef.current.pause();
      ringtoneRef.current.currentTime = 0;
    };
  }, [isCaller]);

  let userName = recipientName;
  let terminationInitiator = false;

  useEffect(() => {
    console.log('isCaller:', isCaller);
    console.log('currentUserId:', currentUserId);
    console.log('Room ID from URL:', roomId);

    if (!currentUserId) {
      console.error('currentUserId is undefined. Check the props being passed to VideoCall.');
      return;
    }

    stompClient.current = new Client({
      connectHeaders: stompAuthHeaders(),
      // Новый сокет на каждую попытку: старый после обрыва уже мёртв
      webSocketFactory: () => new SockJS('https://unlimitedpossibilities12.org/ws'),
      reconnectDelay: 1500,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      onConnect: () => {
        console.log('Connected to WebSocket');
        stompClient.current.subscribe(`/topic/room/${roomId}`, (message) => {
          console.log('Received message on /topic/room/' + roomId + ':', message.body);
          try {
            const signalMessage = JSON.parse(message.body);
            handleSignal(signalMessage);
          } catch (error) {
            console.error('Error parsing WebSocket message:', error);
          }
        });
        console.log('Subscribed to /topic/room/' + roomId);

        if (!isCaller && incomingCall) {
          console.log('Processing incoming call:', incomingCall);
          handleIncomingCall(incomingCall);
        }
      },
      onStompError: (frame) => {
        console.error('STOMP error:', frame);
        notify('STOMP protocol error.', { toastId: 'stomp-error' });
      },
      onWebSocketError: (error) => {
        if (error.type === 'error') {
          console.warn('Ignoring temporary WebSocket error:', {
            error,
            timestamp: new Date().toISOString(),
            route: window.location.pathname,
          });
          return;
        }
        console.error('Unexpected WebSocket error:', {
          error,
          timestamp: new Date().toISOString(),
          route: window.location.pathname,
        });
      },
      onDisconnect: () => {
        console.log('WebSocket disconnected');
      },
    });
    stompClient.current.activate();

    return () => {
      console.log('Deactivating WebSocket connection...');
      if (stompClient.current) {
        stompClient.current.deactivate();
        console.log('WebSocket connection deactivated.');
      }
    };
  }, [currentUserId, roomId, isCaller, incomingCall]);

  const handleIncomingCall = async (callRequest) => {
    console.log('Function handleIncomingCall in VideoCall.js working...');
    userName = callerName;
    console.log('userName:', userName);
    console.log('callRequest:', JSON.stringify(callRequest, null, 2));
    setIncomingCallState(callRequest);

    try {
      let stream;
      try {
        // Пробуем получить аудио и видео
        stream = await navigator.mediaDevices.getUserMedia({ audio: true, video: true });
        console.log('Video and audio stream obtained successfully.');
      } catch (videoError) {
        console.warn('Failed to access camera, trying audio only:', videoError);
        // Если камера недоступна, запрашиваем только аудио
        stream = await navigator.mediaDevices.getUserMedia({ audio: true });
        console.log('Audio stream obtained successfully.');
      }

      localStreamRef.current = stream;
      setIsCameraOn(stream.getVideoTracks().length > 0);
      if (localVideoRef.current) {
        localVideoRef.current.srcObject = stream;
      }

      const iceServers = [
        { urls: 'stun:stun.l.google.com:19302' },
        {
          urls: 'turn:13.49.238.121:3478?transport=tcp',
          username: 'username1',
          credential: 'key1',
        },
      ];

      peerConnectionRef.current = new RTCPeerConnection({ iceServers, iceTransportPolicy: 'all' });
      console.log('RTCPeerConnection initialized:', peerConnectionRef.current);

      peerConnectionRef.current.ontrack = (event) => {
        console.log('ontrack triggered:', event);
        console.log('Event streams:', event.streams);
        console.log('Event track:', event.track, 'kind:', event.track.kind, 'enabled:', event.track.enabled);
        const stream = event.streams[0];
        if (stream) {
          console.log('Stream active:', stream.active, 'tracks:', stream.getTracks());
          if (remoteVideoRef.current) {
            remoteVideoRef.current.srcObject = stream;
            remoteVideoRef.current.play().catch((err) => console.error('Video play error:', err));
          }
        } else {
          console.error('No streams received in ontrack event');
        }
      };

      stream.getTracks().forEach((track) => {
        peerConnectionRef.current.addTrack(track, stream);
        console.log('Track added to peer connection:', track);
      });

      peerConnectionRef.current.onicecandidate = (event) => {
        console.log('onicecandidate event fired:', event);
        if (event.candidate) {
          console.log('ICE candidate generated:', event.candidate);
          sendSignal({
            from: currentUserId,
            signal: {
              type: 'candidate',
              iceCandidate: {
                candidate: event.candidate.candidate,
                sdpMid: event.candidate.sdpMid,
                sdpMLineIndex: event.candidate.sdpMLineIndex.toString(),
              },
            },
          });
        } else {
          console.log('No more ICE candidates.');
        }
      };

      peerConnectionRef.current.oniceconnectionstatechange = () => {
        console.log('ICE Connection State:', peerConnectionRef.current.iceConnectionState);
        if (peerConnectionRef.current.iceConnectionState === 'connected') {
          console.log('WebRTC connection established');
        } else if (peerConnectionRef.current.iceConnectionState === 'failed') {
          console.error('WebRTC connection failed');
          notify('Failed to establish video connection.', { toastId: 'video-connection-failed' });
          endCall();
        }
      };

      // Отправляем сигнал ready, даже если есть только аудио
      sendSignal({ from: currentUserId, signal: { type: 'ready' } });
    } catch (error) {
      console.error('Error accessing media devices:', error);
      notify('Failed to access microphone.', { toastId: 'media-access-failed' });
      endCall();
    }
  };

  const rejectCall = () => {
    setIncomingCallState(null);
    console.log(`Call from ${incomingCallState.callerId} rejected.`);
    sendSignal({ from: currentUserId, signal: { type: 'rejectCall' } });
  };

  const startCall = async () => {
    console.log('Function startCall in VideoCall.js working...');
    userName = recipientName;
    console.log('userName:', userName);

    try {
      let stream;
      try {
        stream = await navigator.mediaDevices.getUserMedia({ audio: true, video: true });
        console.log('Local video and audio stream obtained.');
      } catch (videoError) {
        console.warn('Failed to access camera, trying audio only:', videoError);
        stream = await navigator.mediaDevices.getUserMedia({ audio: true });
        console.log('Local audio stream obtained.');
      }

      localStreamRef.current = stream;
      setIsCameraOn(stream.getVideoTracks().length > 0);
      if (localVideoRef.current) {
        localVideoRef.current.srcObject = stream;
      }

      const iceServers = [
        { urls: 'stun:stun.l.google.com:19302' },
        {
          urls: 'turn:13.49.238.121:3478?transport=tcp',
          username: 'username1',
          credential: 'key1',
        },
      ];

      peerConnectionRef.current = new RTCPeerConnection({ iceServers, iceTransportPolicy: 'all' });
      console.log('RTCPeerConnection initialized:', peerConnectionRef.current);

      peerConnectionRef.current.ontrack = (event) => {
        console.log('ontrack triggered:', event);
        console.log('Event streams:', event.streams);
        console.log('Event track:', event.track, 'kind:', event.track.kind, 'enabled:', event.track.enabled);
        const stream = event.streams[0];
        if (stream) {
          console.log('Stream active:', stream.active, 'tracks:', stream.getTracks());
          if (remoteVideoRef.current) {
            remoteVideoRef.current.srcObject = stream;
            remoteVideoRef.current.play().catch((err) => console.error('Video play error:', err));
          }
        } else {
          console.error('No streams received in ontrack event');
        }
      };

      stream.getTracks().forEach((track) => {
        peerConnectionRef.current.addTrack(track, stream);
        console.log('Track added to peer connection:', track);
      });

      peerConnectionRef.current.onicecandidate = (event) => {
        console.log('onicecandidate event fired');
        if (event.candidate) {
          console.log('ICE candidate generated:', event.candidate);
          sendSignal({
            from: currentUserId,
            signal: {
              type: 'candidate',
              iceCandidate: {
                candidate: event.candidate.candidate,
                sdpMid: event.candidate.sdpMid,
                sdpMLineIndex: event.candidate.sdpMLineIndex.toString(),
              },
            },
          });
        } else {
          console.log('All ICE candidates have been generated.');
        }
      };

      peerConnectionRef.current.oniceconnectionstatechange = () => {
        console.log('ICE Connection State:', peerConnectionRef.current.iceConnectionState);
        if (peerConnectionRef.current.iceConnectionState === 'connected') {
          console.log('WebRTC connection established');
        } else if (peerConnectionRef.current.iceConnectionState === 'failed') {
          console.error('WebRTC connection failed');
          notify('Failed to establish video connection.', { toastId: 'video-connection-failed' });
          endCall();
        }
      };

      const offer = await peerConnectionRef.current.createOffer({
        offerToReceiveAudio: true,
        offerToReceiveVideo: true,
      });
      await peerConnectionRef.current.setLocalDescription(offer);
      console.log('Local offer created and set:', offer.sdp);

      sendSignal({
        from: currentUserId,
        signal: { type: 'offer', sdp: offer.sdp, signature: signSdp(offer.sdp), deviceId: myDeviceId() },
      });
    } catch (error) {
      console.error('Error starting video call:', error);
      notify('Failed to start video call.', { toastId: 'start-call-failed' });
      endCall();
    }
  };

  /** Прекратить показ экрана и вернуть на место свою камеру. */
  const остановитьПоказ = async (молча = false) => {
    const поток = localStreamRef.current;
    if (screenStreamRef.current) {
      screenStreamRef.current.getTracks().forEach((д) => д.stop());
      screenStreamRef.current = null;
    }
    const своя = поток ? поток.getVideoTracks()[0] : null;
    if (screenSenderRef.current) {
      try { await screenSenderRef.current.replaceTrack(своя || null); } catch (ошибка) { /* место уже пусто */ }
    }
    if (localVideoRef.current) localVideoRef.current.srcObject = поток || null;
    setIsScreenOn(false);
    if (!молча) {
      sendSignal({ from: currentUserId, signal: { type: 'screenOff' } });
      if (своя && своя.enabled) sendSignal({ from: currentUserId, signal: { type: 'cameraOn' } });
    }
    /* Без камеры место пустеет совсем: передоговариваемся, чтобы
       собеседник показал «No video», а не застывший последний кадр. */
    if (!своя && peerConnectionRef.current) {
      try { await предложитьСвязьЗаново(peerConnectionRef.current); } catch (ошибка) { /* связь уже рвётся */ }
    }
  };

  /**
   * Показать собеседнику свой экран.
   *
   * Дорожка идёт тем же местом, что и камера: пока показываем экран,
   * камеру не шлём — так понятнее обоим и не нужно второе место.
   */
  /**
   * Новое предложение связи.
   *
   * Нужно, когда в разговоре появляется место, которого там не было:
   * без этого дорожка остаётся у нас и собеседник ничего не видит.
   */
  const предложитьСвязьЗаново = async (pc) => {
    const предложение = await pc.createOffer();
    await pc.setLocalDescription(предложение);
    sendSignal({
      from: currentUserId,
      signal: {
        type: 'offer',
        sdp: предложение.sdp,
        signature: signSdp(предложение.sdp),
        deviceId: myDeviceId(),
      },
    });
  };

  const toggleScreen = async () => {
    const pc = peerConnectionRef.current;
    if (!pc) return;
    if (isScreenOn) { await остановитьПоказ(); return; }
    try {
      const экран = await navigator.mediaDevices.getDisplayMedia({ video: true, audio: false });
      screenStreamRef.current = экран;
      const дорожка = экран.getVideoTracks()[0];
      // «Прекратить доступ» браузер показывает сам — слушаем и его
      дорожка.onended = () => { остановитьПоказ(); };
      /* Берём место, только если мы в него уже шлём картинку. Пустое
         место обманчиво: когда у нас нет камеры, оно заведено лишь на
         приём, и положенный в него экран никуда не уходит — у
         собеседника пусто. В таком случае место заводит addTrack, а
         ниже мы о нём договариваемся. */
      const место = pc.getSenders().find((о) => о.track && о.track.kind === 'video');
      const местоЕсть = Boolean(место);
      if (место) {
        screenSenderRef.current = место;
        await место.replaceTrack(дорожка);
      } else {
        screenSenderRef.current = pc.addTrack(дорожка, экран);
      }
      if (localVideoRef.current) {
        localVideoRef.current.srcObject = экран;
        localVideoRef.current.play().catch(() => {});
      }
      setIsScreenOn(true);
      sendSignal({ from: currentUserId, signal: { type: 'screenOn' } });
      /* Место завели только что — о нём надо договориться, иначе экран
         так и останется у нас: собеседник не увидит ничего. */
      if (!местоЕсть) await предложитьСвязьЗаново(pc);
    } catch (ошибка) {
      if (ошибка && ошибка.name === 'NotAllowedError') return;
      console.error('Показать экран не вышло:', ошибка);
      notify('Could not share the screen.');
      setIsScreenOn(false);
    }
  };

  /** Выключить и включить свой микрофон. */
  const toggleMute = () => {
    const поток = localStreamRef.current;
    if (!поток) return;
    const станет = !muted;
    поток.getAudioTracks().forEach((дорожка) => { дорожка.enabled = !станет; });
    setMuted(станет);
  };

  /** Выключить и включить свою камеру — не прерывая разговор. */
  const toggleCamera = () => {
    const поток = localStreamRef.current;
    if (!поток) return;
    const дорожки = поток.getVideoTracks();
    if (!дорожки.length) {
      notify('No camera on this computer');
      return;
    }
    const станет = !isCameraOn;
    дорожки.forEach((дорожка) => { дорожка.enabled = станет; });
    setIsCameraOn(станет);
    sendSignal({ from: currentUserId, signal: { type: станет ? 'cameraOn' : 'cameraOff' } });
  };

  const handleSignal = async (signalMessage) => {
    console.log('Received signal message:', JSON.stringify(signalMessage, null, 2));

    if (!signalMessage.signal) {
      console.error('Signal message does not contain signal:', signalMessage);
      return;
    }

    const { type, sdp, iceCandidate } = signalMessage.signal;
    console.log('Processing signal type:', type);

    try {
      if (type === 'screenOn' || type === 'screenOff') {
        // Экран собеседника приходит той же дорожкой, что и камера
        setPartnerScreenOn(type === 'screenOn');
        if (type === 'screenOn') setPartnerCameraOn(true);
        return;
      }
      if (type === 'cameraOn' || type === 'cameraOff') {
        // Собеседник включил или выключил камеру — показываем снимок
        setPartnerScreenOn(false);
        setPartnerCameraOn(type === 'cameraOn');
        return;
      }
      if (type === 'offer') {
        console.log('Handling offer...');
        if (peerConnectionRef.current && !isCaller) {
          console.log('Received offer SDP:', sdp);
          if (verifySdp(sdp, signalMessage.signal.signature, signalMessage.signal.deviceId)) return;
          await peerConnectionRef.current.setRemoteDescription(new RTCSessionDescription({ type: 'offer', sdp }));
          const answer = await peerConnectionRef.current.createAnswer({
            offerToReceiveAudio: true,
            offerToReceiveVideo: true,
          });
          await peerConnectionRef.current.setLocalDescription(answer);
          console.log('Sending answer SDP:', answer.sdp);
          sendSignal({
            from: currentUserId,
            signal: { type: 'answer', sdp: answer.sdp, signature: signSdp(answer.sdp), deviceId: myDeviceId() },
          });
          // NEW: Устанавливаем hasNotifiedAcceptCall для получателя, так как обработка offer означает принятие звонка
          hasNotifiedAcceptCall.current = true;
          notify(`${callerName} call accepted.`, { toastId: `accept-call-${roomId}` });
        } else {
          console.log('peerConnectionRef.current is not initialized or signal received by caller.');
        }
      } else if (type === 'answer') {
        console.log('Handling answer...');
        const связь = peerConnectionRef.current;
        /*
         * Ответ принимаем всегда, когда сами ждём его.
         *
         * Прежде мы отказывались, если описание собеседника уже есть, —
         * а при повторном договоре оно есть всегда. Из-за этого показ
         * экрана не доходил: мы оставались с предложением на руках,
         * место под картинку так и числилось «только на приём», и
         * собеседник видел черноту.
         */
        if (связь && связь.signalingState === 'have-local-offer') {
          if (verifySdp(sdp, signalMessage.signal.signature, signalMessage.signal.deviceId)) return;
          await связь.setRemoteDescription(new RTCSessionDescription({ type: 'answer', sdp }));
          console.log('Remote answer set successfully');
        } else {
          console.log('Ответ пришёл не ко времени, линия:', связь && связь.signalingState);
        }
      } else if (type === 'candidate') {
        console.log('Handling ICE candidate:', iceCandidate);
        if (peerConnectionRef.current && iceCandidate && iceCandidate.candidate && iceCandidate.sdpMid !== null && iceCandidate.sdpMLineIndex !== null) {
          const iceCandidateToAdd = new RTCIceCandidate({
            candidate: iceCandidate.candidate,
            sdpMid: iceCandidate.sdpMid,
            sdpMLineIndex: parseInt(iceCandidate.sdpMLineIndex, 10),
          });
          try {
            await peerConnectionRef.current.addIceCandidate(iceCandidateToAdd);
            console.log('ICE candidate added:', iceCandidateToAdd);
          } catch (error) {
            console.error('Error adding ICE candidate:', error);
          }
        } else {
          console.error('Invalid ICE candidate or PeerConnection not initialized:', iceCandidate);
        }
      } else if (type === 'ready' && isCaller) {
        console.log('Received ready signal from the other party.');
        setIsWaiting(false);
        ringtoneRef.current.pause();
        ringtoneRef.current.currentTime = 0;
        setTimeout(() => {
          startCall();
        }, 1000);
      } else if (type === 'acceptCall' && isCaller) {
        console.log('Received acceptCall signal.');
        if (!hasNotifiedAcceptCall.current) {
            hasNotifiedAcceptCall.current = true;
            setIsWaiting(false);
            ringtoneRef.current.pause();
            ringtoneRef.current.currentTime = 0;
            notify(`${recipientName} accepted the video call.`, { toastId: `accept-call-${roomId}` });
        }
      } else if (type === 'rejectCall' && isCaller) {
          console.log('Received rejectCall signal.');
          if (!hasNotifiedRejectCall.current) {
              hasNotifiedRejectCall.current = true;
              setIsWaiting(false);
              ringtoneRef.current.pause();
              ringtoneRef.current.currentTime = 0;
              notify(`${recipientName} rejected the video call.`, { toastId: `reject-call-${roomId}` });
              terminationInitiator = true;
              endCall();
          }
      } else if (type === 'endCall') {
        console.log('Call ended by the other party.');
        if (!hasNotifiedEndCall.current) {
          hasNotifiedEndCall.current = true;
          if (userName) {
            notify(`${userName} interrupted the video conversation.`, { toastId: `end-call-${Date.now()}` });
          } else {
            notify(`User with ID ${signalMessage.from} interrupted the video conversation.`, { toastId: `end-call-${Date.now()}` });
          }
        }
        terminationInitiator = true;
        endCall();
      } else {
        console.warn('Unknown signal type:', type);
      }
    } catch (error) {
      console.error('Error processing signal:', error);
    }
  };

  const sendSignal = (signalMessage) => {
    console.log('Function sendSignal in VideoCall.js working...');
    console.log('Sending signal:', JSON.stringify(signalMessage, null, 2));
    if (stompClient.current && stompClient.current.connected) {
      stompClient.current.publish({
        destination: `/app/signal/${roomId}`,
        body: JSON.stringify(signalMessage),
      });
      console.log('Signal sent successfully.');
    } else {
      console.error('Cannot send signal: STOMP client is not connected.');
    }
  };

  const endCall = () => {
    console.log('Ending video call...');

    // NEW: Проверяем, был ли звонок уже сохранён, чтобы избежать дублирования
    if (hasSavedCall.current) {
      console.log('Call already saved, skipping endCall');
      return;
    }

    if (peerConnectionRef.current) {
      peerConnectionRef.current.close();
      peerConnectionRef.current = null;
      console.log('Peer connection closed.');
    }

    if (localVideoRef.current && localVideoRef.current.srcObject) {
      localVideoRef.current.srcObject.getTracks().forEach((track) => track.stop());
      localVideoRef.current.srcObject = null;
    }
    if (remoteVideoRef.current && remoteVideoRef.current.srcObject) {
      remoteVideoRef.current.srcObject.getTracks().forEach((track) => track.stop());
      remoteVideoRef.current.srcObject = null;
    }

    if (isCaller) {
      setIsWaiting(false);
      ringtoneRef.current.pause();
      ringtoneRef.current.currentTime = 0;
    }

    if (stompClient.current && stompClient.current.connected) {
      if (!terminationInitiator) {
        sendSignal({
          from: currentUserId,
          signal: { type: 'endCall' },
        });

        if (isCaller && incomingCall?.recipientId) {
          console.log('incomingCall:', incomingCall);
          const endCallMessage = {
            type: 'endCall',
            roomId,
            callerId: currentUserId,
            recipientId: incomingCall.recipientId,
          };
          console.log('Sending endCall to /app/call/', incomingCall.recipientId, ':', endCallMessage);
          stompClient.current.publish({
            destination: `/app/call/${incomingCall.recipientId}`,
            body: JSON.stringify(endCallMessage),
          });
        }
      }

      stompClient.current.deactivate();
      console.log('WebSocket connection deactivated in endCall.');
    }

    // NEW: Добавляем функцию saveCall для сохранения звонка
    const saveCall = async () => {
      try {
        let status = hasNotifiedRejectCall.current ? 'rejected' : 'completed';

        await axios.post(
          `https://unlimitedpossibilities12.org/api/calls?userId=${currentUserId}`,
          {
            caller: isCaller ? currentUserId : incomingCall?.callerId,
            receiver: isCaller ? incomingCall?.recipientId : currentUserId,
            direction: isCaller ? 'outgoing' : 'incoming',
            status: status,
            callType: 'video',
            // Сколько длился разговор — для списка звонков
            durationSeconds: status === 'completed' ? callDuration : undefined,
            timestamp: new Date().toLocaleString('en-US', {
              year: 'numeric',
              month: '2-digit',
              day: '2-digit',
              hour: '2-digit',
              minute: '2-digit',
              second: '2-digit',
              timeZone: 'Europe/Kiev',
              hour12: false,
            }).replace(/(\d+)\/(\d+)\/(\d+), (\d+:\d+:\d+)/, '$3-$1-$2T$4'),
            roomId: roomId, // NEW: Добавляем roomId
          }
        );
        console.log(`Video call saved to server with status: ${status}`);
        hasSavedCall.current = true;
      } catch (error) {
        console.error('Error saving video call:', error);
        notify('Failed to save call', { toastId: 'save-call-error' });
      }
    };

    // NEW: Вызываем saveCall перед сбросом флагов и навигацией
    saveCall();

    hasNotifiedAcceptCall.current = false;
    hasNotifiedEndCall.current = false;
    hasNotifiedRejectCall.current = false;

    if (onClose) onClose(); else navigate('/');
  };

  // Функция для переключения ориентации
  const toggleVideoOrientation = () => {
    setVideoOrientation((prev) => (prev === 'horizontal' ? 'vertical' : 'horizontal'));
  };

  // Таймер продолжительности видеозвонка
  useEffect(() => {
    const timer = setInterval(() => {
      setCallDuration(prev => prev + 1);
    }, 1000);

    return () => clearInterval(timer);
  }, []);


  // Подпись собеседника: шифрование в звонке есть всегда, а подпись отвечает
  // на другой вопрос — тот ли человек по ту сторону.
  const callGuardRef = useRef(null);
  const [callSecurity, setCallSecurity] = useState(CallSecurity.CHECKING);
  const [showFingerprint, setShowFingerprint] = useState(false);
  const [fingerprintCode, setFingerprintCode] = useState(null);
  const [fingerprintDigits, setFingerprintDigits] = useState(null);

  // Код считается асинхронно — показываем его, когда он готов
  const toggleFingerprint = async () => {
    setShowFingerprint((shown) => !shown);
    if (!fingerprintCode && callGuardRef.current) {
      setFingerprintCode(await callGuardRef.current.fingerprint());
      setFingerprintDigits(await callGuardRef.current.fingerprintDigits());
    }
  };

  // Сверили вслух — запоминаем, и дальше подмена будет видна
  const confirmCodes = () => {
    const guard = callGuardRef.current;
    if (!guard) return;
    if (guard.state() === CallSecurity.CHANGED) guard.acceptChangedKey();
    guard.confirmByCode();
    setCallSecurity(guard.state());
    /* Окошко с кодом закрываем: иначе нажатие выглядит так, будто
       ничего не случилось — щит меняется под ним, а его не видно.
       В групповом звонке так и было сделано. */
    setShowFingerprint(false);
  };

  useEffect(() => {
    let cancelled = false;
    // Собеседник: кому звоним или кто звонит нам
    const partnerId = isCaller
      ? (incomingCall?.recipientId || recipientId)
      : (incomingCall?.callerId || recipientId);
    if (!currentUserId || !partnerId) return undefined;
    createCallGuard(currentUserId, partnerId)
      .then((guard) => {
        if (cancelled) return;
        callGuardRef.current = guard;
        setCallSecurity(guard.state());
      })
      .catch((error) => console.warn('Не удалось подготовить подпись звонка:', error));
    return () => {
      cancelled = true;
    };
  }, [currentUserId, recipientId, incomingCall, isCaller]);

  const signSdp = (sdp) => (callGuardRef.current ? callGuardRef.current.sign(sdp) : null);
  const myDeviceId = () => (callGuardRef.current ? callGuardRef.current.deviceId : null);

  // Возвращает true, если разговор надо прервать: подпись не сошлась
  const verifySdp = (sdp, signature, senderDeviceId) => {
    const guard = callGuardRef.current;
    if (!guard) return false;
    const state = guard.verify(sdp, signature, senderDeviceId);
    setCallSecurity(state);
    if (state === CallSecurity.FAILED) {
      console.error('Подпись собеседника не сошлась — прекращаем разговор');
      notify('Could not verify the other side — ending the call.', { toastId: `bad-signature-${roomId}` });
      setTimeout(() => endCall(), 2500);
      return true;
    }
    return false;
  };

  /* Пока разговор свёрнут, страница отодвигается вниз под полоску —
     тем же способом, что и в голосовом. */
  useEffect(() => {
    document.body.classList.toggle('has-call-strip', Boolean(minimized));
    return () => document.body.classList.remove('has-call-strip');
  }, [minimized]);

  const partnerName = partner
    ? (partner.displayName || partner.username)
    : (isCaller ? recipientName : callerName);
  const letter = (partnerName || '?').trim().charAt(0).toUpperCase();
  const letterColor = ['#F87171', '#FB923C', '#FBBF24', '#34D399', '#38BDF8', '#A78BFA', '#F472B6']
    [(partnerName || '?').split('').reduce((сумма, буква) => сумма + буква.charCodeAt(0), 0) % 7];
  const время = `${Math.floor(callDuration / 60).toString().padStart(2, '0')}:${(callDuration % 60).toString().padStart(2, '0')}`;

  /* Свёрнутый разговор — полоской сверху, как у голосового: окно
     прячется, но разговор идёт, и вернуться к нему можно нажатием.
     Прежде видеозвонок при сворачивании исчезал совсем, и подобраться
     к нему было нечем. */
  const полоска = minimized && (
    <div className="voice-call-strip" onClick={onMinimize} role="presentation">
      <span className="voice-call-strip-dot" />
      <strong>{partnerName}</strong>
      <span className="voice-call-strip-time">{время}</span>
      <button
        type="button"
        className="voice-call-strip-end"
        onClick={(событие) => { событие.stopPropagation(); endCall(); }}
      >
        End call
      </button>
    </div>
  );

  return (
    <>
    {полоска}
    <div className={`voice-call-window is-video${minimized ? ' is-minimized' : ''}`}>
      <div className="voice-call-bar">
        <button
          type="button"
          className={`voice-call-bar-code call-security-${callSecurity}`}
          onClick={toggleFingerprint}
          title="Show the code to read aloud"
        >
          &#128274;
        </button>
        <span className="voice-call-bar-title">
          {partnerName}
          {!isWaiting && <span className="voice-call-bar-time">{' · '}{время}</span>}
        </span>
        <span className="voice-call-bar-buttons">
          {onMinimize && (
            <button type="button" className="voice-call-bar-button" onClick={onMinimize} title="Minimise">
              &#8211;
            </button>
          )}
          <button type="button" className="voice-call-bar-button is-close" onClick={endCall} title="End the call">
            &#10005;
          </button>
        </span>
      </div>

      <div className="voice-call-stage" style={stageSize || undefined}>
        <video
          ref={remoteVideoRef}
          autoPlay
          playsInline
          className={`voice-call-stage-video${partnerScreenOn ? ' is-screen' : ''}`}
          onLoadedMetadata={(e) => {
            setRemoteAspect(`${e.target.videoWidth} / ${e.target.videoHeight}`);
            if (e.target.videoWidth > 0) setPartnerCameraOn(true);
          }}
          onResize={(e) => {
            setRemoteAspect(`${e.target.videoWidth} / ${e.target.videoHeight}`);
            setPartnerCameraOn(e.target.videoWidth > 0);
          }}
        />
        {!partnerCameraOn && (
          /* У собеседника камера выключена — снимок, имя и короткая
             строка состояния, как на телефоне */
          <div className="voice-call-stage-off">
            {partner && partner.avatar
              ? <img src={`https://unlimitedpossibilities12.org${partner.avatar}`} alt="" />
              : <span style={{ background: letterColor }}>{letter}</span>}
            <small>{partnerName}</small>
            <em>{isWaiting ? 'Calling…' : 'No video'}</em>
          </div>
        )}
        <video
          ref={localVideoRef}
          autoPlay
          playsInline
          muted
          className={`voice-call-self${isCameraOn ? '' : ' is-off'}`}
        />
      </div>

      {showFingerprint && (
        <div className="call-fingerprint-backdrop" onClick={toggleFingerprint} role="presentation">
          <div className="call-fingerprint" onClick={(событие) => событие.stopPropagation()}>
            <p>{securityExplanation(callSecurity)}</p>
            <div className="call-fingerprint-code">
              {fingerprintCode || 'The code appears once both sides have exchanged keys.'}
            </div>
            {fingerprintDigits && <div className="call-fingerprint-digits">{fingerprintDigits}</div>}
            {fingerprintCode && (
              <button type="button" className="call-fingerprint-confirm" onClick={confirmCodes}>
                The codes match
              </button>
            )}
          </div>
        </div>
      )}

      <div className="voice-call-controls">
        <button
          type="button"
          className={`voice-call-round${isCameraOn ? '' : ' is-on'}`}
          onClick={toggleCamera}
          title={isCameraOn ? 'Turn the camera off' : 'Turn the camera on'}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M4 7h9a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2Z" />
            <path d="M15 11.5 21 8v8l-6-3.5Z" />
            {!isCameraOn && <path d="M4 3 L20 21" fill="none" strokeWidth="2" strokeLinecap="round" />}
          </svg>
          <small>{isCameraOn ? 'Video off' : 'Video'}</small>
        </button>
        {/* Нет способа — нет кнопки: на телефоне в браузере показать экран
            нельзя, и предлагать то, что молча не сработает, незачем. */}
        {можноПоказатьЭкран && <button
          type="button"
          className={`voice-call-round${isScreenOn ? ' is-on' : ''}`}
          onClick={toggleScreen}
          title={isScreenOn ? 'Stop sharing the screen' : 'Share your screen'}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M3 5h18a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1Z" fill="none" strokeWidth="2" />
            <path d="M8 21h8M12 17v4" fill="none" strokeWidth="2" strokeLinecap="round" />
            {!isScreenOn && <path d="M12 8v5M12 8l-2.5 2.5M12 8l2.5 2.5" fill="none" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />}
            {isScreenOn && <path d="M9 11h6" fill="none" strokeWidth="2" strokeLinecap="round" />}
          </svg>
          <small>{isScreenOn ? 'Stop' : 'Screen'}</small>
        </button>}
        <button
          type="button"
          className={`voice-call-round${muted ? ' is-on' : ''}`}
          onClick={toggleMute}
          title={muted ? 'Turn the microphone back on' : 'Turn the microphone off'}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M12 14a3 3 0 0 0 3-3V6a3 3 0 0 0-6 0v5a3 3 0 0 0 3 3Z" />
            <path d="M18 11a6 6 0 0 1-12 0M12 17v4M9 21h6" fill="none" strokeWidth="2" strokeLinecap="round" />
            {muted && <path d="M4 3 L20 21" fill="none" strokeWidth="2" strokeLinecap="round" />}
          </svg>
          <small>{muted ? 'Unmute' : 'Mute'}</small>
        </button>
        <button type="button" className="voice-call-round is-end" onClick={endCall} title="End the call">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M12 9c-2.6 0-5.1.5-7.3 1.5-.8.4-1.3 1.2-1.2 2.1l.2 1.8c.1.9.9 1.5 1.8 1.4l2.6-.4c.8-.1 1.4-.8 1.5-1.6l.2-1.4c1.4-.3 2.8-.3 4.2 0l.2 1.4c.1.8.7 1.5 1.5 1.6l2.6.4c.9.1 1.7-.5 1.8-1.4l.2-1.8c.1-.9-.4-1.7-1.2-2.1C17.1 9.5 14.6 9 12 9Z" />
          </svg>
          <small>End</small>
        </button>
      </div>
    </div>
    </>
  );
};

export default VideoCall;