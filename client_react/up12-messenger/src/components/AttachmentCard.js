import React, { useEffect, useState } from 'react';
import '../styles/AttachmentCard.css';

/**
 * Карточка вложения — одна на все переписки: обычную, секретную,
 * групповую. Прежде на месте файла стояла голая ссылка «Download file»:
 * ни имени, ни веса.
 */

/** На сервере файл лежит с меткой времени впереди — человеку она ни к чему. */
export const имяИзСсылки = (ссылка) => {
  if (!ссылка) return 'File';
  let хвост = ссылка.split('/').pop() || 'File';
  try {
    хвост = decodeURIComponent(хвост);
  } catch (e) {
    /* имя и так читаемо */
  }
  const подчёрк = хвост.indexOf('_');
  if (подчёрк > 0 && /^[0-9]{6,}$/.test(хвост.slice(0, подчёрк))) {
    хвост = хвост.slice(подчёрк + 1);
  }
  return хвост || 'File';
};

const вид = (имя) => {
  const точка = имя ? имя.lastIndexOf('.') : -1;
  if (точка > 0 && точка < имя.length - 1 && имя.length - точка <= 6) {
    return имя.slice(точка + 1).toUpperCase();
  }
  return '';
};

const человечно = (байт) => {
  if (байт < 1024) return `${байт} B`;
  if (байт < 1024 * 1024) return `${Math.round(байт / 1024)} KB`;
  return `${(байт / (1024 * 1024)).toFixed(1)} MB`;
};

/** Адрес, по которому сервер рассказывает о файле, не отдавая его целиком. */
const адресСведений = (ссылка) => {
  if (!ссылка) return null;
  const адрес = ссылка
    .replace('/api/files/download/', '/api/files/info/')
    .replace('/uploads/', '/api/files/info/');
  return адрес === ссылка ? null : адрес;
};

const AttachmentCard = ({ url, name, size, onClick, className = '' }) => {
  const [вес, setВес] = useState(size || null);
  const подпись = name || имяИзСсылки(url);

  useEffect(() => {
    if (вес || !url) return undefined;
    const адрес = адресСведений(url);
    if (!адрес) return undefined;
    let жив = true;
    fetch(адрес)
      .then((о) => (о.ok ? о.json() : null))
      .then((д) => {
        if (жив && д && д.size) setВес(д.size);
      })
      .catch(() => {
        /* не узнали вес — покажем только вид файла */
      });
    return () => {
      жив = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [url]);

  const вид_ = вид(подпись);
  const подстрочник = [вес ? человечно(вес) : null, вид_ || null].filter(Boolean).join(' · ');

  return (
    <a
      href={url || '#'}
      download
      className={`attachment-card ${className}`}
      onClick={onClick}
      title={подпись}
    >
      <span className="attachment-card-icon" aria-hidden="true">
        <svg viewBox="0 0 24 24" width="24" height="24" fill="currentColor">
          <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8l-6-6zm0 2.5L18.5 9H14V4.5z" />
        </svg>
      </span>
      <span className="attachment-card-text">
        <span className="attachment-card-name">{подпись}</span>
        {подстрочник && <span className="attachment-card-meta">{подстрочник}</span>}
      </span>
    </a>
  );
};

export default AttachmentCard;
