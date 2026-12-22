import { FFmpeg } from '@ffmpeg/ffmpeg';
/**
 * Видеосообщения и записи экрана: запись, обложка, пределы.
 *
 * Общее место для трёх экранов переписки — иначе один и тот же десяток
 * тонкостей (выбор формата, потолок длительности, снятие первого кадра)
 * разъехался бы по ним в трёх немного разных видах.
 */

/** Потолки. Место на томе не бесконечно, а видео копится незаметно. */
export const ПРЕДЕЛ = {
  камера: 60,      // секунд
  экран: 180,      // секунд
  байт: 25 * 1024 * 1024,
};

/**
 * В секретной переписке — строже.
 *
 * Там файл лежит на сервере зашифрованным, и клиент качает его целиком,
 * прежде чем показать: перемотки по ходу загрузки нет, как и у голосовых.
 * Двадцать пять мегабайт по мобильной связи означали бы минуту немого
 * ожидания, поэтому потолки ниже.
 */
export const ПРЕДЕЛ_СЕКРЕТНЫЙ = {
  камера: 30,
  экран: 90,
  байт: 15 * 1024 * 1024,
};

/**
 * В чём писать.
 *
 * MP4 с H.264 — единственный формат, который играют все: Chrome, Android и
 * будущий айфон. Safari webm не открывает вовсе, поэтому webm берём только
 * там, где mp4 записать нечем (Firefox), и знаем, что такой ролик на
 * айфоне не откроется.
 */
/** Тип без кодеков: «video/mp4;codecs=…» → «video/mp4». */
export function простойТип(тип) {
  return (тип || 'video/mp4').split(';')[0].trim();
}

export function лучшийФормат() {
  const хочется = [
    'video/mp4;codecs=avc1.42E01E,mp4a.40.2',
    'video/mp4;codecs=h264,aac',
    'video/mp4',
    'video/webm;codecs=vp9,opus',
    'video/webm;codecs=vp8,opus',
    'video/webm',
  ];
  for (const тип of хочется) {
    if (typeof MediaRecorder !== 'undefined' && MediaRecorder.isTypeSupported(тип)) {
      return тип;
    }
  }
  return '';
}

/** mp4 ли выбранный формат — чтобы предупредить, когда нет. */
export function этоMp4(тип) {
  return (тип || '').startsWith('video/mp4');
}

function расширение(тип) {
  return этоMp4(тип) ? 'mp4' : 'webm';
}

/**
 * Отчего не вышло — словами, которые что-то значат.
 *
 * Прежде на любую беду выдавалось «доступ не разрешён», и человек без
 * камеры шёл искать, где он её запретил. Чаще всего камеры просто нет:
 * на обычном настольном компьютере её и не бывает.
 */
function обидаПонятно(е, откуда) {
  const имя = е && е.name;
  if (откуда === 'экран') {
    return имя === 'NotAllowedError'
      ? 'Screen sharing was not allowed'
      : 'Could not capture the screen';
  }
  if (имя === 'NotFoundError' || имя === 'DevicesNotFoundError') {
    return 'No camera found on this computer';
  }
  if (имя === 'NotReadableError' || имя === 'TrackStartError') {
    return 'The camera is busy in another application';
  }
  if (имя === 'NotAllowedError') {
    return 'Camera access was not allowed';
  }
  return 'Could not start the camera';
}

/** Есть ли вообще камера: без неё предлагать запись бессмысленно. */
export async function камераЕсть() {
  try {
    const всё = await navigator.mediaDevices.enumerateDevices();
    return всё.some((у) => у.kind === 'videoinput');
  } catch (е) {
    // Не удалось спросить — не запрещаем: пусть попробует.
    return true;
  }
}

/**
 * Начать запись.
 *
 * Возвращает рукоять: поток для показа «как сейчас выглядит», остановку и
 * отмену. Готовый ролик приходит в `приРолике` — после остановки или когда
 * вышло время.
 *
 * @param {'камера'|'экран'} откуда
 */
export async function начатьЗапись(откуда, { приРолике, приВремени, приОшибке }, пределы = ПРЕДЕЛ) {
  const тип = лучшийФормат();
  if (!тип) {
    приОшибке?.('This browser cannot record video');
    return null;
  }

  let поток;
  try {
    if (откуда === 'экран') {
      // Экран без голоса почти бесполезен: смысл в том, чтобы показать и
      // рассказать. Звук самого устройства не просим — он капризен и на
      // части машин рушит весь запрос целиком.
      const экран = await navigator.mediaDevices.getDisplayMedia({
        video: { frameRate: 15 },
        audio: false,
      });
      let голос = null;
      try {
        голос = await navigator.mediaDevices.getUserMedia({ audio: true });
      } catch (е) {
        console.warn('Микрофон недоступен, пишем экран без голоса:', е);
      }
      поток = new MediaStream([
        ...экран.getVideoTracks(),
        ...(голос ? голос.getAudioTracks() : []),
      ]);
      // Запас: человек может прекратить показ кнопкой самого браузера.
      поток.__исходные = [экран, голос].filter(Boolean);
    } else {
      поток = await navigator.mediaDevices.getUserMedia({
        video: { width: { ideal: 640 }, height: { ideal: 480 }, facingMode: 'user' },
        audio: true,
      });
      поток.__исходные = [поток];
    }
  } catch (е) {
    console.error('Запись не началась:', е);
    приОшибке?.(обидаПонятно(е, откуда));
    return null;
  }

  const писарь = new MediaRecorder(поток, {
    mimeType: тип,
    videoBitsPerSecond: откуда === 'экран' ? 1500000 : 1000000,
    audioBitsPerSecond: 96000,
  });

  const куски = [];
  let отменено = false;

  писарь.ondataavailable = (е) => {
    if (е.data.size > 0) куски.push(е.data);
  };

  const погасить = () => {
    (поток.__исходные || [поток]).forEach((п) => п.getTracks().forEach((д) => д.stop()));
    clearInterval(часы);
  };

  писарь.onstop = async () => {
    погасить();
    if (отменено) return;
    const ролик = new Blob(куски, { type: тип });
    if (ролик.size > пределы.байт) {
      приОшибке?.(`The recording is too large (over ${Math.round(пределы.байт / 1024 / 1024)} MB). Try a shorter one.`);
      return;
    }
    приРолике?.({
      blob: ролик,
      // Наружу отдаём тип без кодеков. MediaRecorder возвращает
      // «video/mp4;codecs=avc1.42e01e,mp4a.40.2», и такая строка уезжала в
      // сведения о файле: телефон не узнавал в ней видео и сохранял ролик
      // под именем с расширением .bin.
      тип: простойТип(тип),
      имя: `${откуда === 'экран' ? 'screen' : 'video'}_${Date.now()}.${расширение(тип)}`,
    });
  };

  // Человек может остановить показ экрана кнопкой браузера, минуя нашу.
  поток.getVideoTracks().forEach((дорожка) => {
    дорожка.onended = () => {
      if (писарь.state === 'recording') писарь.stop();
    };
  });

  const потолок = откуда === 'экран' ? пределы.экран : пределы.камера;
  let прошло = 0;
  const часы = setInterval(() => {
    прошло += 1;
    приВремени?.(прошло, потолок);
    if (прошло >= потолок && писарь.state === 'recording') писарь.stop();
  }, 1000);

  писарь.start(1000);

  return {
    поток,
    тип,
    потолок,
    остановить: () => {
      if (писарь.state === 'recording') писарь.stop();
    },
    отменить: () => {
      отменено = true;
      if (писарь.state === 'recording') писарь.stop();
      else погасить();
    },
  };
}

/**
 * Первый кадр ролика — картинкой.
 *
 * Без обложки лента и список переписок тянули бы ролик целиком ради одной
 * заставки. Снимаем не нулевую секунду, а чуть позже: в самом начале кадр
 * часто ещё чёрный.
 */
/**
 * Обложка строкой, для секретной переписки.
 *
 * Там заставка не может лежать на сервере отдельным файлом: он был бы
 * виден всем, кто дотянется до тома, — а кадр лица говорит не меньше
 * текста. Поэтому она едет внутри зашифрованных сведений о сообщении, и
 * ради этого её держим мелкой: 320 точек и качество похуже.
 */
/* Один общий ffmpeg на всю страницу: его ядро весит немало, и грузить его
   по разу на каждый ролик расточительно. */
let ффмпег = null;
let ффмпегГотов = null;

async function поднятьФфмпег() {
  if (!ффмпег) ффмпег = new FFmpeg();
  if (!ффмпегГотов) ффмпегГотов = ффмпег.load();
  await ффмпегГотов;
  return ффмпег;
}

/**
 * Перепаковать запись браузера в обычный mp4.
 *
 * MediaRecorder пишет файл кусками и общей длительности в заголовок не
 * ставит. Браузер такое проглатывает, а проигрыватель на телефоне показывал
 * «00:13 из 00:07» и не давал перемотки: он верит заголовку. Пересобираем
 * заголовок, картинку и звук не трогая — это быстро, без перекодирования.
 *
 * Если что-то пошло не так, возвращаем исходный ролик: лучше кривая полоса
 * перемотки, чем неотправленное сообщение.
 */
export async function перепаковать(blob, тип) {
  if (!этоMp4(тип)) return blob;
  try {
    const ф = await поднятьФфмпег();
    await ф.writeFile('вход.mp4', new Uint8Array(await blob.arrayBuffer()));
    await ф.exec(['-i', 'вход.mp4', '-c', 'copy', '-movflags', '+faststart', 'выход.mp4']);
    const готово = await ф.readFile('выход.mp4');
    await ф.deleteFile('вход.mp4').catch(() => {});
    await ф.deleteFile('выход.mp4').catch(() => {});
    if (!готово || !готово.length) return blob;
    return new Blob([готово.buffer], { type: 'video/mp4' });
  } catch (беда) {
    console.error('Не вышло перепаковать ролик:', беда);
    return blob;
  }
}

export function обложкаСтрокой(ролик) {
  return обложка(ролик, 320, 0.5, true);
}

export function обложка(ролик, ширинаМакс = 480, качество = 0.7, строкой = false) {
  return new Promise((готово) => {
    const видео = document.createElement('video');
    видео.preload = 'metadata';
    видео.muted = true;
    видео.playsInline = true;
    const адрес = URL.createObjectURL(ролик);

    const прибрать = (итог) => {
      URL.revokeObjectURL(адрес);
      готово(итог);
    };

    видео.onloadeddata = () => {
      try {
        видео.currentTime = Math.min(0.2, (видео.duration || 1) / 2);
      } catch (е) {
        прибрать(null);
      }
    };

    видео.onseeked = () => {
      try {
        const ширина = Math.min(ширинаМакс, видео.videoWidth || ширинаМакс);
        const высота = Math.round((видео.videoHeight || 360) * (ширина / (видео.videoWidth || ширинаМакс)));
        const холст = document.createElement('canvas');
        холст.width = ширина;
        холст.height = высота;
        холст.getContext('2d').drawImage(видео, 0, 0, ширина, высота);
        if (строкой) {
          прибрать(холст.toDataURL('image/jpeg', качество));
        } else {
          холст.toBlob((картинка) => прибрать(картинка), 'image/jpeg', качество);
        }
      } catch (е) {
        console.warn('Не вышло снять обложку:', е);
        прибрать(null);
      }
    };

    видео.onerror = () => прибрать(null);
    видео.src = адрес;
  });
}

/** 95 секунд → «1:35». */
export function часики(секунды) {
  const м = Math.floor(секунды / 60);
  const с = секунды % 60;
  return `${м}:${с < 10 ? '0' : ''}${с}`;
}
