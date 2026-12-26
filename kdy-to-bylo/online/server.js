#!/usr/bin/env node
// Kdy to bylo? – online režim po místní Wi-Fi.
// Spuštění:  node server.js        (volitelně port: node server.js 8080)
// Hostitel otevře na stejném zařízení http://localhost:8080, hráči naskenují QR kód.
// Nic se neposílá do internetu: server běží jen ve tvé síti a nepotřebuje žádné knihovny.
'use strict';
const http = require('http');
const fs = require('fs');
const path = require('path');
const os = require('os');
const vm = require('vm');
const crypto = require('crypto');
const { execSync } = require('child_process');

const PORT = +(process.argv[2] || process.env.PORT || 8080);

// Při sestavení (build.js) se sem vloží všechny soubory, aby stačil jeden soubor.
const EMBEDDED = /*ASSETS*/null;
const FILES = {
  '/': ['host.html', 'text/html'],
  '/hrac': ['hrac.html', 'text/html'],
  '/hra': ['../index.html', 'text/html'],
  '/styl.css': ['styl.css', 'text/css'],
  '/qrcode.js': ['vendor/qrcode.js', 'text/javascript'],
  '/udalosti.js': ['../udalosti.js', 'text/javascript'],
  '/obrazky.js': ['../obrazky.js', 'text/javascript'],
};
const asset = f => EMBEDDED ? EMBEDDED[f] : fs.readFileSync(path.join(__dirname, f), 'utf8');

// Události: [rok, téma, text, vysvětlivka]
const ctx = { window: {} };
vm.runInNewContext(asset('../udalosti.js'), ctx);
const CARDS = ctx.window.UDALOSTI.map(([y, c, t, e], id) => ({ id, y, c, t, e }));

const pts = d => Math.round(100 * Math.exp(-d / 25));
const shuffle = a => { for (let i = a.length - 1; i > 0; i--) { const j = crypto.randomInt(i + 1); [a[i], a[j]] = [a[j], a[i]] } return a };
const newId = () => crypto.randomBytes(9).toString('base64url');

// ---------- stav hry ----------
let G;
function reset() {
  G = { phase: 'setup', max: 4, cats: ['s', 'c', 'v', 'k', 'p', 'j', 'd', 'h', 'b', 'm', 'f', 'o', 'g', 'z', 'l', 'i', 'x', 'y'], limit: 0, w: {}, void: false,
    players: [], deck: [], card: null, round: 0, guesses: {}, last: {}, deadline: null, img: null, gid: newId() };
}
reset();
let timer = null;

// Šance témat: nejdřív se podle vah vylosuje téma, pak karta z něj, která ještě nebyla.
const WF = [1, 2, 3, 4, 6, 8, 12, 17, 25, 40];
const wOf = k => WF[Math.min(10, Math.max(1, (G.w && G.w[k]) || 1)) - 1];
const cleanW = w => Object.fromEntries(Object.entries(w && typeof w === 'object' ? w : {})
  .filter(([k, v]) => /^[a-z]$/.test(k) && Number.isInteger(v) && v >= 2 && v <= 10));
function draw() {
  const cs = G.cats.filter(k => CARDS.some(c => c.c === k)); if (!cs.length) cs.push(...new Set(CARDS.map(c => c.c)));
  let r = Math.random() * cs.reduce((a, k) => a + wOf(k), 0), cat = cs[cs.length - 1];
  for (const k of cs) { r -= wOf(k); if (r < 0) { cat = k; break } }
  const has = () => G.deck.some(id => CARDS[id] && CARDS[id].c === cat);
  if (!has()) G.deck = G.deck.concat(shuffle(CARDS.filter(c => c.c === cat && c.id !== G.card).map(c => c.id)));
  if (!has()) G.deck.push(...CARDS.filter(c => c.c === cat).map(c => c.id));
  const pool = []; G.deck.forEach((id, i) => { if (CARDS[id] && CARDS[id].c === cat) pool.push(i) });
  return G.deck.splice(pool[crypto.randomInt(pool.length)], 1)[0];
}
function ask() {
  G.card = draw(); G.round++; G.guesses = {}; G.last = {}; G.phase = 'question'; G.img = null; G.void = false;
  // Hostitel nejdřív přečte otázku; hráči píšou a čas běží až po „Můžete psát“.
  clearTimeout(timer); timer = null; G.go = false; G.deadline = null;
}
function go() {
  if (G.phase !== 'question' || G.go) return;
  G.go = true;
  G.deadline = G.limit ? Date.now() + G.limit * 1000 : null; G.dur = G.limit;
  if (G.limit) timer = setTimeout(() => { reveal(); push(); }, G.limit * 1000 + 300);
}
function reveal() {
  if (G.phase !== 'question') return;
  clearTimeout(timer); timer = null;
  const y = CARDS[G.card].y;
  for (const p of G.players) {
    const g = G.guesses[p.id];
    const r = g == null ? { g: null, p: 0, d: null } : { g, d: Math.abs(g - y), p: pts(Math.abs(g - y)) };
    p.tot += r.p; G.last[p.id] = r;
  }
  G.phase = 'reveal'; G.deadline = null;
}
// Hostitel ukončí kolo bez bodů: tipy se ukážou, ale nikdo nic nezíská.
function skip() {
  if (G.phase !== 'question') return;
  clearTimeout(timer); timer = null;
  const y = CARDS[G.card].y;
  for (const p of G.players) { const g = G.guesses[p.id]; G.last[p.id] = g == null ? { g: null, p: 0, d: null } : { g, d: Math.abs(g - y), p: 0 }; }
  G.phase = 'reveal'; G.deadline = null; G.void = true;
}
const board = () => G.players.slice().sort((a, b) => b.tot - a.tot)
  .map(p => ({ id: p.id, name: p.name, tot: p.tot, last: G.last[p.id] || null }));

function hostView() {
  const c = G.card != null ? CARDS[G.card] : null, open = G.phase === 'reveal' || G.phase === 'over';
  return {
    role: 'host', phase: G.phase, go: !!G.go, max: G.max, cats: G.cats, w: G.w, void: G.void, limit: G.limit, dur: G.dur || G.limit, round: G.round, deadline: G.deadline, now: Date.now(),
    players: G.players.map(p => ({ id: p.id, name: p.name, tot: p.tot, answered: G.guesses[p.id] != null, online: p.conns > 0 })),
    card: c && { id: c.id, c: c.c, t: c.t, y: open ? c.y : null, e: open ? c.e : null }, img: G.img,
    board: open ? board() : null, port: PORT, addrs: lanAddrs(), total: CARDS.length,
    // Vše potřebné k uložení rozehrané hry (hostitel si ji ukládá u sebe).
    save: G.round ? { gid: G.gid, max: G.max, cats: G.cats, w: G.w, limit: G.limit, round: G.round, deck: G.deck,
      players: G.players.map(p => ({ id: p.id, name: p.name, tot: p.tot })) } : null,
  };
}
function playerView(id) {
  const me = G.players.find(p => p.id === id);
  if (!me) return { role: 'player', phase: 'join', full: G.players.length >= G.max, open: G.phase !== 'setup' && G.phase !== 'over',
    free: G.phase !== 'setup' && G.phase !== 'over' ? G.players.filter(p => !p.conns).map(p => p.name) : [] };
  const open = G.phase === 'reveal' || G.phase === 'over';
  return {
    role: 'player', phase: G.phase, go: !!G.go, round: G.round, deadline: G.deadline, now: Date.now(),
    me: { id: me.id, name: me.name, tot: me.tot }, guess: G.guesses[id] ?? null,
    year: open && G.card != null ? CARDS[G.card].y : null, mine: open ? G.last[id] || null : null, void: open && G.void,
    // Po vyhodnocení vidí hráči i otázku a vysvětlivku.
    text: open && G.card != null ? CARDS[G.card].t : null, expl: open && G.card != null ? CARDS[G.card].e || null : null,
    board: open ? board().map(({ name, tot, last, id: pid }) => ({ name, tot, last, me: pid === id })) : null,
    names: G.players.map(p => p.name), img: G.phase === 'question' || open ? G.img || null : null,
  };
}

// ---------- živé aktualizace (Server-Sent Events) ----------
const clients = new Set();
function push() {
  for (const c of clients) c.res.write(`data: ${JSON.stringify(c.host ? hostView() : playerView(c.id))}\n\n`);
}
setInterval(() => { for (const c of clients) c.res.write(': ping\n\n') }, 20000);

// ---------- adresy v místní síti ----------
const priv = ip => /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip);
let addrCache = null, addrAt = 0;
function lanAddrs() {
  if (addrCache && Date.now() - addrAt < 10000) return addrCache;
  const found = [];
  const add = (ip, name = '') => { if (ip && priv(ip) && !found.some(f => f.ip === ip)) found.push({ ip, name }) };
  try { for (const [n, list] of Object.entries(os.networkInterfaces())) for (const a of list || []) if (a.family === 'IPv4' || a.family === 4) add(a.address, n) } catch (e) {}
  if (!found.length) for (const cmd of ['ifconfig 2>/dev/null', 'ip -4 addr 2>/dev/null']) {
    try {
      let name = '';
      for (const line of execSync(cmd, { encoding: 'utf8', timeout: 2000 }).split('\n')) {
        const h = line.match(/^(?:\d+:\s*)?([\w.-]+)[:\s]/); if (h && !/^\s/.test(line)) name = h[1];
        const m = line.match(/inet (?:addr:)?(\d+\.\d+\.\d+\.\d+)/); if (m) add(m[1], name);
      }
    } catch (e) {}
    if (found.length) break;
  }
  // Wi-Fi a hotspot napřed (wlan, ap, swlan, en, eth), mobilní data nakonec.
  const rank = n => /^(wlan|ap|swlan|softap|en|eth|wl)/i.test(n) ? 0 : /rmnet|ccmni|pdp|tun|docker|br-|veth/i.test(n) ? 2 : 1;
  found.sort((a, b) => rank(a.name) - rank(b.name));
  addrCache = found; addrAt = Date.now();
  return found;
}

// ---------- HTTP ----------
const isLocal = req => {
  const a = (req.socket.remoteAddress || '').replace(/^::ffff:/, '');
  return a === '127.0.0.1' || a === '::1' || lanAddrs().some(x => x.ip === a);
};
const json = (res, code, obj) => { res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' }); res.end(JSON.stringify(obj)) };
const body = req => new Promise((ok, bad) => {
  let s = ''; req.setEncoding('utf8');
  req.on('data', d => { s += d; if (s.length > 100000) { bad(new Error('too big')); req.destroy() } });
  req.on('end', () => { try { ok(s ? JSON.parse(s) : {}) } catch (e) { bad(e) } });
});
const cleanName = (n, own) => {
  let s = String(n || '').replace(/[\u0000-\u001f<>]/g, '').trim().slice(0, 16) || 'Hráč';
  const taken = x => G.players.some(p => p !== own && p.name.toLowerCase() === x.toLowerCase());
  if (taken(s)) { let i = 2; while (taken(`${s} ${i}`)) i++; s = `${s} ${i}`; }
  return s;
};

const HOST = {
  prepare(b) {
    G.max = Math.min(12, Math.max(1, +b.max || 4));
    const cats = Array.isArray(b.cats) ? b.cats.filter(c => /^[a-z]$/.test(c)) : [];
    if (cats.length) G.cats = cats;
    G.limit = [0, 15, 30, 60, 90].includes(+b.limit) ? +b.limit : 0;
    G.w = cleanW(b.w);
    G.deck = []; G.card = null; G.round = 0; G.guesses = {}; G.last = {};
    if (b.keepPlayers) G.players.forEach(p => p.tot = 0); else G.players = [];
    // Jména ze šablony: místa čekají, až se hráč se stejným jménem připojí.
    if (Array.isArray(b.names)) for (const n of b.names.slice(0, G.max)) {
      if (G.players.length >= G.max) break;
      const p = { id: newId(), name: '', tot: 0, conns: 0 }; p.name = cleanName(n, p); G.players.push(p);
    }
    G.players = G.players.slice(0, G.max);
    G.gid = newId(); G.img = null;
    G.phase = 'lobby';
  },
  restore(b) {
    const s = b.snap || {};
    clearTimeout(timer); reset();
    G.max = Math.min(12, Math.max(1, +s.max || 4));
    const cats = Array.isArray(s.cats) ? s.cats.filter(c => /^[a-z]$/.test(c)) : [];
    if (cats.length) G.cats = cats;
    G.limit = [0, 15, 30, 60, 90].includes(+s.limit) ? +s.limit : 0;
    G.w = cleanW(s.w);
    G.round = Math.max(0, Math.trunc(+s.round) || 0);
    G.deck = Array.isArray(s.deck) ? s.deck.filter(i => Number.isInteger(i) && i >= 0 && i < CARDS.length) : [];
    if (typeof s.gid === 'string' && /^[\w-]{1,30}$/.test(s.gid)) G.gid = s.gid;
    for (const x of Array.isArray(s.players) ? s.players.slice(0, G.max) : []) {
      const p = { id: typeof x.id === 'string' && /^[\w-]{1,30}$/.test(x.id) ? x.id : newId(), name: '', tot: Math.max(0, Math.trunc(+x.tot) || 0), conns: 0 };
      p.name = cleanName(x.name, p); G.players.push(p);
    }
    for (const c of clients) { const m = G.players.find(x => x.id === c.id); if (m) m.conns++; }
    G.phase = 'lobby';
  },
  img(b) {
    if (+b.round !== G.round || G.card == null) return;
    const u = String(b.url || '');
    G.img = /^https:\/\/upload\.wikimedia\.org\/[^\s"'<>]+$/.test(u) && u.length < 1000 ? u : '';
  },
  start() { if (G.players.length) ask(); },
  next() { if (G.phase === 'reveal' || G.phase === 'lobby') ask(); },
  reveal() { reveal(); },
  skip() { skip(); },
  go() { go(); },
  // Změna nastavení během hry: platí od další otázky.
  settings(b) {
    const cats = Array.isArray(b.cats) ? b.cats.filter(c => /^[a-z]$/.test(c) && CARDS.some(x => x.c === c)) : [];
    if (cats.length) G.cats = [...new Set(cats)];
    if (b.w) G.w = cleanW(b.w);
    if ([0, 15, 30, 60, 90].includes(+b.limit)) G.limit = +b.limit;
  },
  end() { clearTimeout(timer); if (G.phase === 'question') reveal(); G.phase = 'over'; G.deadline = null; },
  setup() { clearTimeout(timer); G.phase = 'setup'; },
  reset() { clearTimeout(timer); const keep = { max: G.max, cats: G.cats, w: G.w, limit: G.limit }; reset(); Object.assign(G, keep); },
  kick(b) { G.players = G.players.filter(p => p.id !== b.id); delete G.guesses[b.id]; },
};

const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, 'http://x');
  const p = u.pathname;
  try {
    if (req.method === 'GET' && FILES[p]) {
      if (p === '/' && !isLocal(req)) { res.writeHead(302, { Location: '/hrac' }); return res.end(); }
      const [f, type] = FILES[p];
      res.writeHead(200, { 'Content-Type': type + '; charset=utf-8', 'Cache-Control': 'no-store' });
      return res.end(asset(f));
    }
    if (p === '/api/ping') return json(res, 200, { ok: true, host: isLocal(req) });
    if (p === '/api/events') {
      const host = u.searchParams.get('role') === 'host';
      if (host && !isLocal(req)) return json(res, 403, { error: 'Jen pro hostitele' });
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'keep-alive' });
      const c = { res, host, id: u.searchParams.get('id') || '' };
      const me = G.players.find(x => x.id === c.id); if (me) me.conns = (me.conns || 0) + 1;
      clients.add(c);
      req.on('close', () => { clients.delete(c); const m = G.players.find(x => x.id === c.id); if (m) m.conns = Math.max(0, (m.conns || 1) - 1); push(); });
      return push();
    }
    if (req.method !== 'POST') return json(res, 404, { error: 'Nenalezeno' });
    const b = await body(req);
    if (p.startsWith('/api/host/')) {
      if (!isLocal(req)) return json(res, 403, { error: 'Hru může řídit jen hostitel' });
      const fn = HOST[p.slice(10)]; if (!fn) return json(res, 404, { error: 'Neznámý příkaz' });
      fn(b); push(); return json(res, 200, { ok: true });
    }
    if (p === '/api/join') {
      let me = G.players.find(x => x.id === b.id);
      if (me) { me.name = cleanName(b.name || me.name, me); push(); return json(res, 200, { id: me.id }); }
      if (G.phase === 'setup' || G.phase === 'over') return json(res, 409, { error: 'Hostitel ještě nepřipravil hru. Zkus to za chvíli.' });
      // Uložená hra nebo šablona: hráč se stejným jménem dostane zpět své místo i body.
      const nm = String(b.name || '').trim().toLowerCase();
      me = G.players.find(x => !x.conns && x.name.toLowerCase() === nm);
      if (me) { push(); return json(res, 200, { id: me.id }); }
      if (G.players.length >= G.max) return json(res, 409, { error: 'Hra je plná.' });
      me = { id: newId(), name: '', tot: 0, conns: 0 }; me.name = cleanName(b.name, me);
      G.players.push(me); push(); return json(res, 200, { id: me.id });
    }
    if (p === '/api/guess') {
      const me = G.players.find(x => x.id === b.id);
      if (!me) return json(res, 404, { error: 'Nejsi ve hře' });
      if (G.phase !== 'question' || !G.go) return json(res, 409, { error: 'Počkej, až hostitel řekne, že můžete psát.' });
      const g = Math.trunc(+b.g);
      if (!Number.isFinite(g) || Math.abs(g) > 9999) return json(res, 400, { error: 'Neplatný rok' });
      G.guesses[me.id] = g;
      if (G.players.every(x => G.guesses[x.id] != null)) reveal();
      push(); return json(res, 200, { ok: true });
    }
    json(res, 404, { error: 'Nenalezeno' });
  } catch (e) { json(res, 400, { error: 'Chybný požadavek' }); }
});

server.on('error', e => {
  if (e.code === 'EADDRINUSE') console.error(`Port ${PORT} je obsazený. Zkus jiný: node ${path.basename(__filename)} 8081`);
  else console.error(e.message);
  process.exit(1);
});
server.listen(PORT, '0.0.0.0', () => {
  const a = lanAddrs();
  console.log('\n  Kdy to bylo? – online hra po Wi-Fi\n');
  console.log(`  Hostitel (na tomto zařízení):  http://localhost:${PORT}`);
  if (a.length) a.forEach(x => console.log(`  Hráči ve stejné Wi-Fi:         http://${x.ip}:${PORT}/hrac   (${x.name || 'síť'})`));
  else console.log('  Adresu pro hráče se nepodařilo zjistit – zadej ji na stránce hostitele.');
  console.log('\n  Ukončení: Ctrl+C\n');
});
