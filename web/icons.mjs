// 24-unit line icons, shared by buttons and their active states.
const paths = {
  headphones: 'M3 14v-2a9 9 0 0 1 18 0v2M3 14a1 1 0 0 1 1-1h3v8H5a2 2 0 0 1-2-2zM21 14a1 1 0 0 0-1-1h-3v8h2a2 2 0 0 0 2-2z',
  guitar:
    'M12 9l7-7 3 3-7 7c2 4-2 5-4 5-1 5-6 6-9 1-2-3 0-7 4-7 0-3 3-5 6-2ZM10 13a1 1 0 1 1-2 0 1 1 0 1 1 2 0ZM5 15l3 3',
  mic: 'M9 5a3 3 0 0 1 6 0v7a3 3 0 0 1-6 0zM5 11v1a7 7 0 0 0 14 0v-1M12 19v3',
  micOff: 'M9 5a3 3 0 0 1 6 0v6M9 9v3a3 3 0 0 0 4.8 2.4M5 11v1a7 7 0 0 0 12 5M19 13v-2M12 19v3M2 2l20 20',
  plus: 'M5 12h14M12 5v14',
  minus: 'M5 12h14',
  close: 'M6 6l12 12M18 6L6 18',
  down: 'M6 9l6 6 6-6',
  tune: 'M7 3v8a5 5 0 0 0 10 0V3M12 16v5M10 21h4M6 3h2M16 3h2',
  wait: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM10 9v6M14 9v6',
  guide: 'M9 17V5l11-2v12M9 17c0 4-7 5-7 1s7-5 7-1ZM20 15c0 4-7 5-7 1s7-5 7-1ZM9 9l11-2',
  metro: 'M4 21 9 3h5l1.1 4M17 13l2 8H4M12 17l8-13M7 17h9',
  expand: 'M4 9V4h5m6 0h5v5M4 15v5h5m6 0h5v-5',
  loop: 'M17 2l4 4-4 4M3 11v-1a4 4 0 0 1 4-4h14M7 22l-4-4 4-4m14-1v1a4 4 0 0 1-4 4H3',
  prev: 'M5 5v14M19 5 9 12l10 7Z',
  next: 'M19 5v14M5 5l10 7-10 7Z',
  play: 'M7 4.7Q7 3 8.7 4L21 11Q22.5 12 21 13L8.7 20Q7 21 7 19.3Z',
  pause: 'M6 5h4v14H6zM14 5h4v14h-4z',
  restart: 'M3 11a9 9 0 1 1 2 7M3 4v7h7',
  sliders: 'M3 7h4m4 0h10M3 17h10m4 0h4M11 7a2 2 0 1 1-4 0 2 2 0 0 1 4 0ZM17 17a2 2 0 1 1-4 0 2 2 0 0 1 4 0Z',
  help: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM9.5 9a2.5 2.5 0 1 1 4 2c-1 .6-1.5 1-1.5 2M12 17v-.3',
  upload: 'M4 15v5h16v-5M12 15V3m-5 5 5-5 5 5',
};
export function icon(el, name) {
  const fill = ['play', 'pause', 'next', 'prev'].includes(name) ? 'currentColor' : 'none';
  el.innerHTML =
    '<svg viewBox="0 0 24 24" fill="' +
    fill +
    '" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="' +
    paths[name] +
    '"/></svg>';
}
