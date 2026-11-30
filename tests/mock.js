/* Internet de mentira para os testes: TMDB, Stremio, addons, legendas e tradutor respondem daqui,
   sem depender de rede. Assim os testes dão sempre o mesmo resultado. */
/* "vídeo" de teste: bytes quaisquer, o player da TV é de mentira nos testes */
const VIDEO_BYTES = Buffer.alloc(300000, 7);

const J = (r, o) => r.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': '*' }, body: JSON.stringify(o) });

async function route(page, opts = {}) {
  const calls = { translate: 0, datastorePut: 0 };
  await page.route('**/*', async r => {
    const req = r.request(), u = new URL(req.url());
    if (u.protocol === 'file:' || u.protocol === 'data:') return r.continue();
    if (req.method() === 'OPTIONS') return r.fulfill({ status: 204, headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': '*', 'access-control-allow-methods': 'GET,POST' } });

    /* conta Stremio */
    if (u.host === 'api.strem.io') {
      const body = JSON.parse(req.postData() || '{}');
      if (u.pathname.endsWith('/login')) return J(r, body.password === 'certa' ? { result: { authKey: 'AK', user: { email: body.email } } } : { error: { message: 'Senha incorreta' } });
      if (u.pathname.endsWith('/datastoreGet')) return J(r, { result: [
        { _id: 'tt0903747', name: 'Breaking Bad', type: 'series', removed: false, temp: false, _mtime: '2025-01-01T00:00:00Z', state: { lastWatched: '2026-10-20T00:00:00Z', timeOffset: 1200000, duration: 2800000, video_id: 'tt0903747:2:5' } }] });
      if (u.pathname.endsWith('/datastorePut')) { calls.datastorePut++; return J(r, { result: { success: true } }); }
      if (u.pathname.endsWith('/addonCollectionGet')) return J(r, { result: { addons: (opts.addons || [
        { transportUrl: 'https://v3-cinemeta.strem.io/manifest.json', manifest: { name: 'Cinemeta', resources: ['catalog', 'meta'] } },
        { transportUrl: 'https://torrentio.strem.fun/torbox=XYZ/manifest.json', manifest: { name: 'Torrentio', resources: ['stream'], behaviorHints: { configurable: true } } },
        { transportUrl: 'https://opensubs.x/manifest.json', manifest: { name: 'OpenSubtitles', resources: ['subtitles'] } }]) } });
      return J(r, { result: {} });
    }
    /* vídeo de teste (com Range, como os servidores de debrid) */
    if (u.host === 'vid.x') {
      const buf = VIDEO_BYTES, rg = req.headers()['range'];
      if (rg) { const [a, b0] = rg.replace('bytes=', '').split('-').map(Number); const b = Math.min(isNaN(b0) ? buf.length - 1 : b0, buf.length - 1);
        return r.fulfill({ status: 206, headers: { 'content-range': `bytes ${a}-${b}/${buf.length}`, 'access-control-allow-origin': '*', 'access-control-expose-headers': 'Content-Range', 'content-type': 'video/mp4' }, body: buf.slice(a, b + 1) }); }
      return r.fulfill({ status: 200, contentType: 'video/mp4', body: buf });
    }
    /* addon de fontes */
    if (u.host === 'torrentio.strem.fun' && u.pathname.includes('/stream/')) return J(r, { streams: [
      { name: '[TB+] Torrentio\n720p', title: 'Show.720p.WEB 🇬🇧', url: 'https://vid.x/720.mp4' },
      { name: '[TB+] Torrentio\n4k', title: 'Show.2160p.WEB 🇬🇧', url: 'https://vid.x/4ken.mp4' },
      { name: '[TB+] Torrentio\n1080p', title: 'Show.1080p.DUAL.Dublado 🇧🇷 🇬🇧', url: 'https://vid.x/t.mp4', behaviorHints: { filename: 'Show.S01E01.1080p.DUAL.mkv' } },
      { name: '[TB download] Torrentio\n4k', title: 'Show.2160p.Dual.Audio 🇧🇷', url: 'https://vid.x/4kdl.mp4' },
      { name: '[TB+] Torrentio\n4k', title: 'Show.2160p.PT-BR 🇧🇷', url: 'https://vid.x/4kpt.mp4' },
      { name: 'Torrentio\n4k', title: 'torrent 🇧🇷 2160p', infoHash: 'abc' }] });
    if (u.host === 'torrentio.strem.fun') return J(r, { id: 'torrentio', name: 'Torrentio', resources: ['stream'] });
    /* legendas: a de português tem falas repetidas de propósito */
    if (u.host === 'opensubs.x') return J(r, { subtitles: [{ id: '2', url: 'https://subs.x/pt.srt', lang: 'pob' }, { id: '1', url: 'https://subs.x/en.srt', lang: 'eng' }] });
    if (u.host === 'subs.x') return r.fulfill({ status: 200, headers: { 'access-control-allow-origin': '*' }, body:
      '1\n00:00:00,500 --> 00:00:59,000\nSam, cuidado!\nSam, cuidado!\n\n2\n00:00:00,500 --> 00:00:59,000\nSam, cuidado!\n\n3\n00:00:59,500 --> 00:01:30,000\n- Oi.\n- Tudo bem?\n' });
    /* tradutor */
    if (u.host === 'translate.googleapis.com') { calls.translate++; return J(r, [[['Tradução em português do texto. ', u.searchParams.get('q')]]]); }
    /* TMDB */
    if (u.host === 'api.themoviedb.org') return tmdb(r, u);
    return r.abort();
  });
  return calls;
}

function tmdb(r, u) {
  const pa = u.pathname.replace('/3', ''), pg = +u.searchParams.get('page') || 1, lang = u.searchParams.get('language');
  if (pa === '/configuration') return J(r, {});
  if (/\/(discover|trending|top_rated|now_playing|on_the_air)/.test(pa) || pa === '/search/multi') {
    const tv = pa.includes('/tv'), res = [];
    for (let i = 0; i < 20; i++) {
      const n = (pg - 1) * 20 + i, isTv = pa.includes('/all/') ? i % 2 === 1 : tv, id = n + (isTv ? 5000 : 0) + pa.length * 13;
      res.push({ id, media_type: isTv ? 'tv' : 'movie', title: isTv ? undefined : `Filme ${n}`, name: isTv ? `Série ${n}` : undefined,
        overview: 'Sinopse em português do título ' + id, genre_ids: isTv ? [18] : [35], backdrop_path: '/b.jpg', poster_path: '/p.jpg', vote_average: 7, popularity: 1000 - n,
        release_date: '2025-01-01', first_air_date: '2024-01-01' });
    }
    return J(r, { page: pg, total_pages: 5, results: res });
  }
  let m;
  if ((m = pa.match(/^\/(movie|tv)\/(\d+)\/images$/))) return J(r, { logos: [] });
  if ((m = pa.match(/^\/find\/(tt\d+)$/))) return J(r, { tv_results: [{ id: 777, name: 'Série Teste' }], movie_results: [] });
  if ((m = pa.match(/^\/tv\/(\d+)\/season\/(\d+)$/))) {
    const en = lang === 'en-US';
    return J(r, { episodes: [1, 2, 3, 4, 5, 6].map(k => ({ episode_number: k,
      name: en ? 'Episode title ' + k : (k === 4 ? 'Episódio 4' : 'Ep ' + m[2] + '.' + k),
      overview: en ? 'The brothers go after a demon that is hunting the family of their father and they must find it before it is too late.' : (k === 4 ? '' : 'Sinopse do episódio ' + k + ' em português.'),
      air_date: k < 6 ? '2025-0' + k + '-10' : '2099-01-01', runtime: 50 + k, still_path: null })) });
  }
  if ((m = pa.match(/^\/(movie|tv)\/(\d+)$/))) {
    const id = +m[2];
    /* o título 999 só tem sinopse em inglês */
    const ov = id === 999 ? (lang === 'en-US' ? 'Two brothers follow their father\'s footsteps as hunters, fighting evil supernatural beings of many kinds.' : '') : 'Sinopse completa em português, com mais detalhes.';
    return J(r, { id, title: 'Título ' + id, name: 'Série ' + id, overview: ov, runtime: 118, episode_run_time: [53], vote_average: 8.1, first_air_date: '2024-03-07', release_date: '2023-01-01',
      genres: [{ id: 18, name: 'Drama' }], external_ids: { imdb_id: 'tt00' + id }, credits: { cast: [{ name: 'Fulano' }], crew: [] }, images: { logos: [] },
      seasons: [{ season_number: 1, episode_count: 6 }, { season_number: 2, episode_count: 6 }], created_by: [] });
  }
  return J(r, {});
}

/* ponte nativa de mentira (o app da TV) */
function fakeBridge(page, o = {}) {
  return page.addInitScript(o => {
    window.__t = { opened: [], bootOk: [], selA: null, selT: [] };
    const L = { '4kpt.mp4': ['eng'], 't.mp4': ['por', 'eng'], '720.mp4': ['eng'], '4ken.mp4': ['eng', 'por'] };
    window.SessaoNative = {
      play(u) { __t.opened.push(u) }, pause() {}, resume() {}, seek() {}, stop() {},
      state: () => JSON.stringify({ pos: 5000, dur: 60000, playing: true, buffering: false, ended: false, error: 0, prepared: true }),
      audioTracks: () => JSON.stringify(o.audio || [{ i: 0, lang: 'por', label: 'Português', on: true }]),
      textTracks: () => '[]', selectText(i) { __t.selT.push(i) }, selectAudio(i) { __t.selA = i },
      getVolume: () => 1, setVolume() {}, openExternal() {}, sound() {},
      nativeVersion: () => 5, bootOk(b) { __t.bootOk.push(b) },
      probeAudio(id, url) { const k = url.split('/').pop(); __t.probes = (__t.probes || 0) + 1; __t.calls = __t.calls || {}; __t.calls[k] = (__t.calls[k] || 0) + 1;
        /* com o rate429 ligado, o servidor recusa a primeira conferência de cada arquivo, como o TorBox faz */
        const res = o.rate429 && __t.calls[k] === 1 ? { ok: false, err: 'java.lang.Exception: http 429' } : { ok: true, audio: (L[k] || []).map(l => ({ lang: l, set: true })) };
        setTimeout(() => window.__probe(id, res), o.probeDelay || 200) }
    };
    if (o.login) localStorage.setItem('sessao:stAuth', JSON.stringify({ key: 'AK', email: 'eu@x.com' }));
  }, o);
}

module.exports = { route, fakeBridge };
