import React, { useEffect, useRef, useState } from 'react';
import { toast } from 'react-toastify';
import { начатьЗапись, обложка, часики, этоMp4, ПРЕДЕЛ } from '../videoMessages';
import '../styles/VideoRecorder.css';

/**
 * Окно записи: сперва пишем, потом смотрим, что вышло, и только потом шлём.
 *
 * Предпросмотр здесь не украшение. Голосовое, записанное мимо, человек
 * переслушает и переживёт; снятое мимо видео — это лицо и комната, и
 * отправлять такое без возможности переснять нельзя.
 *
 * @param {'камера'|'экран'} откуда
 * @param {(данные: {blob: Blob, имя: string, тип: string, обложка: Blob|null}) => void} приОтправке
 */
const VideoRecorder = ({ откуда, приОтправке, приЗакрытии }) => {
  const [состояние, setСостояние] = useState('запись'); // запись | просмотр
  const [прошло, setПрошло] = useState(0);
  const [потолок, setПотолок] = useState(откуда === 'экран' ? ПРЕДЕЛ.экран : ПРЕДЕЛ.камера);
  const [готовый, setГотовый] = useState(null); // {blob, имя, тип}
  const [адрес, setАдрес] = useState(null);
  const [шлём, setШлём] = useState(false);

  const рукоять = useRef(null);
  const живое = useRef(null);
  const закрыт = useRef(false);

  useEffect(() => {
    let живо = true;

    (async () => {
      const р = await начатьЗапись(откуда, {
        приВремени: (сек, пот) => {
          if (!живо) return;
          setПрошло(сек);
          setПотолок(пот);
        },
        приРолике: (ролик) => {
          if (!живо) return;
          setГотовый(ролик);
          setАдрес(URL.createObjectURL(ролик.blob));
          setСостояние('просмотр');
        },
        приОшибке: (беда) => {
          toast.error(беда);
          if (живо) приЗакрытии();
        },
      });
      if (!живо) {
        // Окно успели закрыть, пока спрашивали разрешение — гасим камеру,
        // иначе лампочка останется гореть до перезагрузки страницы.
        р?.отменить();
        return;
      }
      рукоять.current = р;
      if (р && живое.current) {
        живое.current.srcObject = р.поток;
        живое.current.play().catch(() => {});
      }
    })();

    return () => {
      живо = false;
      if (!закрыт.current) рукоять.current?.отменить();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [откуда]);

  useEffect(() => () => {
    if (адрес) URL.revokeObjectURL(адрес);
  }, [адрес]);

  const переснять = () => {
    if (адрес) URL.revokeObjectURL(адрес);
    setАдрес(null);
    setГотовый(null);
    setПрошло(0);
    setСостояние('запись');
    // Перезапуск — тем же путём, что и первый заход.
    начатьЗапись(откуда, {
      приВремени: (сек, пот) => {
        setПрошло(сек);
        setПотолок(пот);
      },
      приРолике: (ролик) => {
        setГотовый(ролик);
        setАдрес(URL.createObjectURL(ролик.blob));
        setСостояние('просмотр');
      },
      приОшибке: (беда) => {
        toast.error(беда);
        приЗакрытии();
      },
    }).then((р) => {
      рукоять.current = р;
      if (р && живое.current) {
        живое.current.srcObject = р.поток;
        живое.current.play().catch(() => {});
      }
    });
  };

  const отправить = async () => {
    if (!готовый || шлём) return;
    setШлём(true);
    try {
      const кадр = await обложка(готовый.blob);
      закрыт.current = true;
      приОтправке({ ...готовый, обложка: кадр });
    } catch (е) {
      console.error('Не удалось отправить ролик:', е);
      toast.error('Failed to send the recording');
      setШлём(false);
    }
  };

  const размер = готовый ? (готовый.blob.size / (1024 * 1024)).toFixed(1) : '0';

  return (
    <div className="up-rec-wrap" onClick={(е) => е.target === е.currentTarget && приЗакрытии()}>
      <div className="up-rec-card">
        <div className="up-rec-head">
          {откуда === 'экран' ? 'Screen recording' : 'Video message'}
          {состояние === 'запись' && (
            <span className="up-rec-time">
              <span className="up-rec-dot" />
              {часики(прошло)} / {часики(потолок)}
            </span>
          )}
        </div>

        <div className="up-rec-screen">
          {состояние === 'запись' ? (
            <video ref={живое} muted playsInline className="up-rec-video" />
          ) : (
            <video src={адрес} controls playsInline className="up-rec-video" />
          )}
        </div>

        {состояние === 'запись' ? (
          <div className="up-rec-buttons">
            <button type="button" className="up-rec-plain" onClick={приЗакрытии}>
              Cancel
            </button>
            <button type="button" className="up-rec-main" onClick={() => рукоять.current?.остановить()}>
              Stop
            </button>
          </div>
        ) : (
          <>
            <p className="up-rec-note">
              {размер} MB{готовый && !этоMp4(готовый.тип)
                ? ' · webm: this browser cannot record mp4, so iPhones will not play it'
                : ''}
            </p>
            <div className="up-rec-buttons">
              <button type="button" className="up-rec-plain" onClick={переснять} disabled={шлём}>
                Record again
              </button>
              <button type="button" className="up-rec-main" onClick={отправить} disabled={шлём}>
                {шлём ? 'Sending…' : 'Send'}
              </button>
            </div>
          </>
        )}
      </div>
    </div>
  );
};

export default VideoRecorder;
