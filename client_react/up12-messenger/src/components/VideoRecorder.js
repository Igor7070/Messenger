import React, { useEffect, useRef, useState } from 'react';
import { toast } from 'react-toastify';
import { начатьЗапись, обложка, обложкаСтрокой, часики, этоMp4, камераЕсть, перепаковать, ПРЕДЕЛ } from '../videoMessages';
import '../styles/VideoRecorder.css';
import { можноПоказатьЭкран } from '../utils/показЭкрана';

/**
 * Окно записи: сперва выбор, потом запись, потом просмотр того, что вышло.
 *
 * Выбор «камера или экран» живёт здесь, а не в поле ввода: там и так четыре
 * значка, и пятый с шестым налезали друг на друга и выходили за край.
 *
 * Предпросмотр тоже не украшение. Голосовое, записанное мимо, человек
 * переслушает и переживёт; снятое мимо видео — это лицо и комната, и
 * отправлять такое без возможности переснять нельзя.
 *
 * @param {(данные: {blob: Blob, имя: string, тип: string, обложка: Blob|null}) => void} приОтправке
 */
const VideoRecorder = ({ приОтправке, приЗакрытии, пределы = ПРЕДЕЛ }) => {
  const [состояние, setСостояние] = useState('выбор'); // выбор | запись | готовим | просмотр
  const [откуда, setОткуда] = useState(null);
  const [прошло, setПрошло] = useState(0);
  const [потолок, setПотолок] = useState(пределы.камера);
  const [готовый, setГотовый] = useState(null); // {blob, имя, тип}
  const [адрес, setАдрес] = useState(null);
  const [заставка, setЗаставка] = useState(null);
  const [шлём, setШлём] = useState(false);

  /* null — ещё не спросили. На настольной машине камеры обычно нет, и
     предлагать запись с неё бессмысленно. */
  const [камера, setКамера] = useState(null);

  /*
    Соотношение сторон кадра.

    Рамка предпросмотра держала жёсткие 16:9, а телефонная камера отдаёт
    кадр стоймя (480×640) — снятое сжималось в узкую полосу посреди
    широких чёрных полей. Берём соотношение у самого кадра, как только
    браузер его узнает; до тех пор рамка остаётся 16:9 из стилей.
  */
  const [соотношение, setСоотношение] = useState(null);

  const померитьКадр = (событие) => {
    const в = событие.currentTarget;
    if (в && в.videoWidth > 0 && в.videoHeight > 0) {
      setСоотношение({ текст: `${в.videoWidth} / ${в.videoHeight}`, число: в.videoWidth / в.videoHeight });
    }
  };

  /*
    Высоту рамки ограничиваем через ширину, а не через max-height: у блока
    с заданным соотношением ширину диктует родитель, и предел высоты её не
    сужает — кадр бы снова лёг в поля. Предел в 52vh оставляет место
    заголовку, подписи и кнопкам: у кадра стоймя рамка иначе выталкивала
    «Stop» за нижний край.
  */
  const рамкаКадра = соотношение
    ? {
      aspectRatio: соотношение.текст,
      maxWidth: `calc(52vh * ${соотношение.число.toFixed(4)})`,
      marginLeft: 'auto',
      marginRight: 'auto',
      width: '100%',
    }
    : undefined;

  const рукоять = useRef(null);
  const живое = useRef(null);
  const снятое = useRef(null);
  const отправлено = useRef(false);

  /* Камеру и показ экрана гасим при закрытии окна: иначе лампочка на
     ноутбуке продолжает гореть до перезагрузки страницы. */
  useEffect(() => () => {
    if (!отправлено.current) рукоять.current?.отменить();
  }, []);

  useEffect(() => () => {
    if (адрес) URL.revokeObjectURL(адрес);
  }, [адрес]);

  useEffect(() => {
    let живо = true;
    камераЕсть().then((есть) => живо && setКамера(есть));
    return () => { живо = false; };
  }, []);

  /*
    Длина ролика, если браузер её не знает.

    Запись приходит одним куском без оглавления, и иной браузер объявляет
    длительность вечностью — ползунок тогда ни о чём не говорит. Прыжок в
    заведомо далёкую точку заставляет досчитать длину по самой записи.
   */
  useEffect(() => {
    const окно = снятое.current;
    if (!окно || !адрес) return undefined;

    const досчитатьДлину = () => {
      if (окно.duration !== Infinity && !Number.isNaN(окно.duration)) return;
      const вернуться = () => {
        окно.removeEventListener('timeupdate', вернуться);
        try { окно.currentTime = 0; } catch (е) { /* не вышло — не беда */ }
      };
      окно.addEventListener('timeupdate', вернуться);
      try { окно.currentTime = 1e7; } catch (е) { окно.removeEventListener('timeupdate', вернуться); }
    };

    окно.addEventListener('loadedmetadata', досчитатьДлину);
    if (окно.readyState >= 1) досчитатьДлину();
    return () => окно.removeEventListener('loadedmetadata', досчитатьДлину);
  }, [адрес]);

  const запустить = async (откудаЖе) => {
    setОткуда(откудаЖе);
    setПрошло(0);
    setПотолок(откудаЖе === 'экран' ? пределы.экран : пределы.камера);
    setСостояние('запись');

    const р = await начатьЗапись(откудаЖе, {
      приВремени: (сек, пот) => {
        setПрошло(сек);
        setПотолок(пот);
      },
      приРолике: (ролик) => {
        setЗаставка(null);
        setСостояние('готовим');
        подготовить(ролик);
      },
      приОшибке: (беда) => {
        toast.error(беда);
        приЗакрытии();
      },
    }, пределы);

    рукоять.current = р;
    if (р && живое.current) {
      живое.current.srcObject = р.поток;
      живое.current.play().catch(() => {});
    }
  };

  /*
    Прежде чем показывать снятое — выпрямляем ролик.

    Браузер пишет mp4 кусками и без общей длительности: такой ролик в окне
    просмотра шёл чёрным кадром, а время бежало в бесконечность, хотя
    записано было несколько секунд. Раньше выпрямление делалось только при
    отправке — поэтому у собеседника ролик выходил в порядке, а у себя
    выглядел сломанным. Теперь выпрямляем сразу после записи и дальше
    везде, включая отправку, берём уже ровный ролик.
   */
  const подготовить = async (ролик) => {
    let ровный = ролик.blob;
    try {
      ровный = await перепаковать(ролик.blob, ролик.тип);
    } catch (е) {
      console.error('Не вышло выпрямить ролик, показываем как есть:', е);
    }
    const вышло = { ...ролик, blob: ровный, тип: ровный.type || ролик.тип, ровный: true };
    setГотовый(вышло);
    setАдрес(URL.createObjectURL(ровный));
    setСостояние('просмотр');
    /* Первый кадр записи экрана сплошь чёрный: браузер отдаёт пустые кадры,
       пока не нарисует первый настоящий. Кладём поверх тот же живой кадр,
       что уходит заставкой в переписку. */
    обложкаСтрокой(ровный).then((кадр) => кадр && setЗаставка(кадр)).catch(() => {});
  };

  const переснять = () => {
    if (адрес) URL.revokeObjectURL(адрес);
    setАдрес(null);
    setЗаставка(null);
    setГотовый(null);
    запустить(откуда);
  };

  const отправить = async () => {
    if (!готовый || шлём) return;
    setШлём(true);
    try {
      // Сперва перепаковываем: браузер пишет mp4 без общей длительности в
      // заголовке, и на телефоне такой ролик шёл с полосой «00:13 из 00:07»
      // и без перемотки.
      const ровный = готовый.ровный
        ? готовый.blob
        : await перепаковать(готовый.blob, готовый.тип);
      const кадр = await обложка(ровный);
      отправлено.current = true;
      приОтправке({ ...готовый, blob: ровный, тип: ровный.type || готовый.тип, обложка: кадр });
    } catch (е) {
      console.error('Не удалось отправить ролик:', е);
      toast.error('Failed to send the recording');
      setШлём(false);
    }
  };

  const размер = готовый ? (готовый.blob.size / (1024 * 1024)).toFixed(1) : '0';
  const заголовок = состояние === 'выбор'
    ? 'What to record'
    : откуда === 'экран' ? 'Screen recording' : 'Video message';

  return (
    <div className="up-rec-wrap" onClick={(е) => е.target === е.currentTarget && приЗакрытии()}>
      <div className="up-rec-card">
        <div className="up-rec-head">
          {заголовок}
          {состояние === 'запись' && (
            <span className="up-rec-time">
              <span className="up-rec-dot" />
              {часики(прошло)} / {часики(потолок)}
            </span>
          )}
        </div>

        {состояние === 'готовим' ? (
          <div className="up-rec-screen">
            <p className="up-rec-note">Preparing the recording…</p>
          </div>
        ) : состояние === 'выбор' ? (
          <div className="up-rec-choice">
            <button
              type="button"
              className="up-rec-pick"
              onClick={() => запустить('камера')}
              disabled={камера === false}
            >
              <svg width="30" height="30" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                <path d="M17 10.5V7a1 1 0 0 0-1-1H4a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-3.5l4 4v-11l-4 4z" fill="currentColor"/>
              </svg>
              <b>Camera</b>
              <small>{камера === false ? 'No camera on this computer' : `Up to ${пределы.камера} seconds`}</small>
            </button>
            {/* На телефоне в браузере снять экран нельзя — такого способа у
                Chrome на Андроиде и Safari на iPhone нет вовсе. */}
            {можноПоказатьЭкран && <button type="button" className="up-rec-pick" onClick={() => запустить('экран')}>
              <svg width="30" height="30" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                <path d="M3 4h18a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1h-7v2h3v2H7v-2h3v-2H3a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1zm1 2v9h16V6H4z" fill="currentColor"/>
              </svg>
              <b>Screen</b>
              <small>With your voice, up to {пределы.экран >= 60 ? `${Math.round(пределы.экран / 60 * 10) / 10} minutes` : `${пределы.экран} seconds`}</small>
            </button>}
          </div>
        ) : (
          <div className="up-rec-screen" style={рамкаКадра}>
            {состояние === 'запись' ? (
              <video
                ref={живое}
                muted
                playsInline
                className="up-rec-video"
                onLoadedMetadata={померитьКадр}
              />
            ) : (
              <video
                ref={снятое}
                src={адрес}
                poster={заставка || undefined}
                controls
                playsInline
                preload="auto"
                className="up-rec-video"
                onLoadedMetadata={померитьКадр}
              />
            )}
          </div>
        )}

        {состояние === 'просмотр' && (
          <p className="up-rec-note">
            {размер} MB{готовый && !этоMp4(готовый.тип)
              ? ' · webm: this browser cannot record mp4, so iPhones will not play it'
              : ''}
          </p>
        )}

        <div className="up-rec-buttons">
          <button
            type="button"
            className="up-rec-plain"
            onClick={состояние === 'просмотр' ? переснять : приЗакрытии}
            disabled={шлём || состояние === 'готовим'}
          >
            {состояние === 'просмотр' ? 'Record again' : 'Cancel'}
          </button>
          {состояние === 'запись' && (
            <button type="button" className="up-rec-main" onClick={() => рукоять.current?.остановить()}>
              Stop
            </button>
          )}
          {состояние === 'просмотр' && (
            <button type="button" className="up-rec-main" onClick={отправить} disabled={шлём}>
              {шлём ? 'Preparing…' : 'Send'}
            </button>
          )}
        </div>
      </div>
    </div>
  );
};

export default VideoRecorder;
