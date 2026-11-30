/* Testes do Sessão. Rode antes de publicar:  cd tests && npm test
   Abre a interface (index.html) num Chromium sem tela, com a internet de mentira de mock.js,
   e confere as partes que já quebraram ou que dão mais trabalho. Sai com erro se algo falhar. */
const { chromium } = require('playwright');
const path = require('path'), fs = require('fs');
const { route, fakeBridge } = require('./mock');
const URL = 'file://' + path.join(__dirname, '..', 'index.html');
const OUT = path.join(__dirname, 'saida'); fs.mkdirSync(OUT, { recursive: true });

const results = [];
async function test(name, fn) {
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1600, height: 900 } });
  const errs = []; page.on('pageerror', e => errs.push(e.message));
  page.on('console', m => { if (m.type() === 'error' && !/Failed to load resource|net::ERR/.test(m.text())) errs.push(m.text()) });
  const t0 = Date.now();
  try {
    await fn(page, errs);
    if (errs.length) throw new Error('erros de JavaScript: ' + errs.join(' | '));
    results.push([true, name, Date.now() - t0]); console.log('  ok   ' + name);
  } catch (e) {
    results.push([false, name, e.message]); console.log('  FALHOU ' + name + '\n         ' + e.message);
    await page.screenshot({ path: path.join(OUT, name.replace(/\W+/g, '_') + '.png') }).catch(() => {});
  }
  await browser.close();
}
const eq = (a, b, msg) => { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`${msg}: esperava ${JSON.stringify(b)}, veio ${JSON.stringify(a)}`) };
const ok = (v, msg) => { if (!v) throw new Error(msg) };
const wait = ms => new Promise(r => setTimeout(r, ms));
async function open(page, o = {}) { const calls = await route(page, o); await fakeBridge(page, o); await page.goto(URL); await page.waitForFunction(() => typeof Screens !== 'undefined' && Screens.cur === 'home' && typeof Player !== 'undefined', null, { timeout: 15000 }); await wait(800); return calls }
const key = async (page, k, n = 1, ms = 250) => { for (let i = 0; i < n; i++) { await page.keyboard.press(k); await wait(ms) } };
const cur = page => page.evaluate(() => Nav.cur ? Nav.cur.className + ' | ' + Nav.cur.textContent.trim().slice(0, 50) : '');
const layers = page => page.evaluate(() => Layers.stack.map(l => l.id));

(async () => {
  console.log('Testes do Sessão');

  await test('abre a home e avisa o app da TV que abriu (proteção de atualização)', async page => {
    await open(page);
    const r = await page.evaluate(() => ({ build: APP_BUILD, boot: __t.bootOk, rows: document.querySelectorAll('#s-home .row').length }));
    ok(r.build > 0, 'sem número de versão');
    eq(r.boot, [r.build], 'bootOk');
    ok(r.rows >= 3, 'home com poucas fileiras: ' + r.rows);
  });

  await test('número de versão no topo do arquivo (o app da TV lê de lá)', async () => {
    const head = fs.readFileSync(path.join(__dirname, '..', 'index.html'), 'utf8').slice(0, 4000);
    ok(/name="sessao-build" content="\d+"/.test(head) && head.includes('<title>Sess'), 'meta sessao-build ou título fora dos primeiros 4000 caracteres');
  });

  await test('fontes: PT-BR confirmado primeiro, as sem português descem', async page => {
    await open(page, { login: true });
    await page.evaluate(() => Streams.open({ metaId: 'tt1', type: 'series', videoId: 'tt1:1:1', season: 1, episode: 1, name: 'Série', sub: 'T1:E1' }));
    await wait(2500);
    const l = await page.evaluate(() => [...document.querySelectorAll('#streams .src')].map(e => e.querySelector('.sn').textContent));
    ok(/PT-BR ✓/.test(l[0]) && /PT-BR ✓/.test(l[1]), 'as duas primeiras deviam ter PT-BR confirmado: ' + l.slice(0, 3).join(' / '));
    ok(l.some(x => /sem PT-BR/.test(x)), 'nenhuma marcada sem PT-BR');
    ok(/demonstração/.test(l[l.length - 1]), 'demo devia ser a última');
  });

  await test('fontes: recusa do servidor (429) confere de novo depois de uma pausa', async page => {
    await open(page, { login: true, rate429: true });
    await page.evaluate(() => Streams.open({ metaId: 'tt1', type: 'series', videoId: 'tt1:1:1', season: 1, episode: 1, name: 'Série', sub: 'T1:E1' }));
    await wait(9000);
    const r = await page.evaluate(() => ({ calls: __t.calls, l: [...document.querySelectorAll('#streams .src')].map(e => e.querySelector('.sn').textContent) }));
    ok(Object.values(r.calls).every(n => n === 2), 'cada arquivo devia ser conferido 2 vezes: ' + JSON.stringify(r.calls));
    ok(/PT-BR ✓/.test(r.l[0]) && r.l.some(x => /sem PT-BR/.test(x)), 'resultado depois da nova tentativa: ' + r.l.slice(0, 3).join(' / '));
  });

  await test('fontes: OK numa fonte ainda em conferência espera o resultado', async page => {
    await open(page, { login: true, probeDelay: 1800 });
    await page.evaluate(() => Streams.open({ metaId: 'tt1', type: 'series', videoId: 'tt1:1:1', season: 1, episode: 1, name: 'Série', sub: 'T1:E1' }));
    await wait(700); await key(page, 'Enter', 1, 200);
    eq(await page.evaluate(() => document.querySelector('#toast').textContent), 'Conferindo o áudio desta fonte...', 'aviso');
    await wait(2500);
    const r = await page.evaluate(() => ({ layers: Layers.stack.map(l => l.id), toast: document.querySelector('#toast').textContent }));
    ok(r.layers.includes('player') || /não tem áudio em português/.test(r.toast), 'depois de conferir devia tocar ou avisar: ' + JSON.stringify(r));
  });

  await test('série: botão Episódios abre a lista com temporadas', async page => {
    await open(page);
    await page.evaluate(() => Detail.open({ id: 'tmdb:tv:777', tmdb: 777, type: 'series', name: 'Série Teste' })); await wait(1200);
    const btns = await page.evaluate(() => [...document.querySelectorAll('#detail .dbtns .btn')].map(b => b.textContent));
    ok(btns.includes('Episódios'), 'sem botão Episódios: ' + btns);
    await key(page, 'ArrowRight'); await key(page, 'Enter', 1, 1200);
    eq(await layers(page), ['detail', 'eplist'], 'camadas');
    const r = await page.evaluate(() => ({ s: [...document.querySelectorAll('#eplist .sn2')].map(x => x.textContent), n: document.querySelectorAll('#eplist .er').length }));
    eq(r.s, ['Temporada 1', 'Temporada 2'], 'temporadas'); eq(r.n, 6, 'episódios');
    await key(page, 'ArrowLeft'); await key(page, 'ArrowDown', 1, 900);
    ok((await page.evaluate(() => document.querySelector('#eplist .er .en2').textContent)).startsWith('1. Ep 2.1'), 'não trocou para a temporada 2');
    await key(page, 'Escape'); eq(await layers(page), ['detail'], 'voltar');
  });

  await test('player: anterior/próximo e a setinha leva aos episódios', async page => {
    await open(page, { login: true });
    const ctx = { metaId: 'tmdb:tv:777', libId: 'tt00777', type: 'series', videoId: 'tt00777:2:1', season: 2, episode: 1, name: 'Série Teste', sub: 'T2:E1', url: 'https://vid.x/t.mp4', srcName: '[TB+] Torrentio 1080p', item: { id: 'tmdb:tv:777', tmdb: 777, type: 'series', name: 'Série Teste' } };
    await page.evaluate(c => Player.open(c), ctx); await wait(800);
    const b = await page.evaluate(() => [...document.querySelectorAll('#player .pbtns .pb2')].filter(x => x.style.display !== 'none').map(x => x.textContent));
    ok(b.includes('Ep. anterior') && b.includes('Próximo ep.'), 'botões: ' + b);
    await page.evaluate(() => Player.prev()); await wait(2500);
    eq(await page.evaluate(() => Player.ctx && Player.ctx.sub), 'T1:E5 · Ep 1.5', 'anterior (pula o que não estreou)');
    await page.evaluate(() => Player.next()); await wait(2500);
    eq(await page.evaluate(() => Player.ctx && Player.ctx.sub), 'T2:E1 · Ep 2.1', 'próximo');
    await key(page, 'ArrowUp', 3);
    ok(/backbtn eps/.test(await cur(page)), 'setinha não ficou selecionável: ' + await cur(page));
    await key(page, 'Enter', 1, 1500);
    eq(await layers(page), ['detail', 'eplist'], 'setinha devia abrir episódios');
  });

  await test('legenda: falas repetidas aparecem uma vez só', async page => {
    await open(page, { login: true });
    await page.evaluate(() => { localStorage.setItem('sessao:subAuto', 'true'); Player.open({ metaId: 'tt1', type: 'movie', videoId: 'tt1', name: 'Filme', url: 'https://vid.x/t.mp4' }) });
    await wait(4000);
    const t = await page.evaluate(() => document.querySelector('.psubs').innerText);
    eq(t, 'Sam, cuidado!', 'legenda');
  });

  await test('sinopse em inglês aparece traduzida', async page => {
    const calls = await open(page);
    await page.evaluate(() => Detail.open({ id: 'tmdb:movie:999', tmdb: 999, type: 'movie', name: 'Filme 999' })); await wait(1500);
    const d = await page.evaluate(() => document.querySelector('#detail .hdesc').textContent);
    ok(d.startsWith('Tradução em português'), 'sinopse: ' + d);
    ok(calls.translate >= 1, 'não chamou o tradutor');
  });

  await test('episódio sem sinopse em português usa a em inglês traduzida', async page => {
    await open(page);
    await page.evaluate(() => Episodes.open({ id: 'tmdb:tv:777', tmdb: 777, type: 'series', name: 'Série Teste' }, 1, 1)); await wait(1800);
    const r = await page.evaluate(() => [...document.querySelectorAll('#eplist .er')].map(e => e.querySelector('.en2').textContent + ' | ' + e.querySelector('.eo').textContent)[3]);
    ok(/^4\. Episode title 4 \| Tradução em português/.test(r), 'episódio 4: ' + r);
  });

  await test('ajustes: status da sincronização e conferir com o Stremio', async page => {
    await open(page, { login: true }); await wait(1500);
    await page.evaluate(() => Screens.show('settings')); await wait(500);
    ok(/Última sincronização: hoje/.test(await page.evaluate(() => document.querySelector('#stLogged .syncst').textContent)), 'sem status');
    await page.evaluate(() => document.querySelector('#bCheck').onEnter()); await wait(1200);
    ok(/Tudo certo/.test(await page.evaluate(() => document.querySelector('#toast').textContent)), 'conferir devia dizer tudo certo');
  });

  await test('voltar de qualquer camada chega na home sem erro', async page => {
    await open(page);
    await page.evaluate(() => Detail.open({ id: 'tmdb:movie:5', tmdb: 5, type: 'movie', name: 'Filme 5' })); await wait(800);
    await key(page, 'Escape'); await key(page, 'Escape'); await key(page, 'Escape');
    eq(await layers(page), [], 'camadas abertas');
  });

  /* código morto (funções sem uso e métodos da ponte que a interface não chama) */
  await test('sem código morto', async () => {
    const r = require('child_process').spawnSync(process.execPath, [path.join(__dirname, 'deadcode.js')], { encoding: 'utf8' });
    if (r.status) throw new Error((r.stderr || r.stdout).trim());
  });

  const bad = results.filter(r => !r[0]);
  console.log(`\n${results.length - bad.length} de ${results.length} passaram` + (bad.length ? ` · prints dos que falharam em tests/saida/` : ''));
  process.exit(bad.length ? 1 : 0);
})();
