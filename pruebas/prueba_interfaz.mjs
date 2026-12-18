// Prueba automática de la interfaz a3Des (www/index.html) en Chrome sin ventana.
// Uso:  node pruebas/prueba_interfaz.mjs        (desde la raíz del repositorio)
// Variable CHROME: ruta del navegador (por defecto /usr/bin/google-chrome si existe).
// Comprueba: arranque sin errores y SIN CONEXIÓN (se bloquea toda red externa), pestañas,
// creación de caso, bitácora encadenada (recalculada aquí con el mismo algoritmo que
// Integrity.kt y la estación), detección de alteración, exportación JSON a3des-cartiya-v1,
// informe PDF (HTML), modo con puente A3 simulado y controles accesibles.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const ROOT = path.resolve(path.dirname(new URL(import.meta.url).pathname), '../app/src/main/assets/www');
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.svg': 'image/svg+xml', '.ttf': 'font/ttf', '.woff2': 'font/woff2', '.json': 'application/json', '.wasm': 'application/wasm' };
const srv = http.createServer((q, r) => {
  const p = path.join(ROOT, decodeURIComponent(new URL(q.url, 'http://x').pathname));
  if (!p.startsWith(ROOT) || !fs.existsSync(p) || fs.statSync(p).isDirectory()) { r.writeHead(404); return r.end(); }
  r.writeHead(200, { 'content-type': MIME[path.extname(p)] || 'application/octet-stream' }); fs.createReadStream(p).pipe(r);
});
await new Promise(ok => srv.listen(0, '127.0.0.1', ok));
const BASE = `http://127.0.0.1:${srv.address().port}/index.html`;

let fallas = 0, n = 0;
const ok = (cond, msg) => { n++; if (cond) console.log('  ✓ ' + msg); else { fallas++; console.log('  ✗ ' + msg); } };
const sha = t => crypto.createHash('sha256').update(t, 'utf8').digest('hex');
const cadena = L => { let prev = '0'.repeat(64); for (let k = 0; k < L.length; k++) { const e = L[k];
  if (e.i !== k || e.prev !== prev || sha(JSON.stringify([e.i, e.ts, e.caseId, e.action, e.detail, e.prev])) !== e.hash) return k; prev = e.hash; } return -1; };

const exe = process.env.CHROME || (fs.existsSync('/usr/bin/google-chrome') ? '/usr/bin/google-chrome' : undefined);
const browser = await chromium.launch({ executablePath: exe, args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader'] });

async function abrir(simularA3) {
  const ctx = await browser.newContext({ acceptDownloads: true, viewport: { width: 1200, height: 900 } });
  const externas = [], errores = [];
  await ctx.route('**/*', rt => { const u = rt.request().url();
    if (u.startsWith('http://127.0.0.1') || u.startsWith('data:') || u.startsWith('blob:')) return rt.continue();
    externas.push(u); return rt.abort(); });
  const page = await ctx.newPage();
  page.on('pageerror', e => errores.push('pageerror: ' + e.message));
  page.on('console', m => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) errores.push('console: ' + m.text()); });
  if (simularA3) await page.addInitScript(() => {
    const cases = { v: '[]' }, logs = {}, files = {};
    window.A3 = {
      info: () => JSON.stringify({ version: 'prueba', model: 'Simulado', android: '14', ar: true }),
      list: () => '[]', casesGet: () => cases.v, casesPut: t => { cases.v = t; },
      logAppend: (id, l) => { (logs[id] ||= []).push(JSON.parse(l)); }, logRead: id => JSON.stringify(logs[id] || []),
      saveFile: (name, mime, txt) => { files[name] = txt; return 'Descargas/a3Des/' + name; },
      secGet: () => JSON.stringify({ lock: false, secure: false, timeout: 60, debug: false, enc: true, encInfo: 'TEE', sig: true, sigInfo: 'TEE', key: 'ab'.repeat(32) }),
      toast: () => {}, copy: () => {}, immersive: () => {}, print: () => {},
    };
    window.__files = files; window.__logs = logs;
  });
  await page.goto(BASE, { waitUntil: 'load' });
  await page.waitForTimeout(800);
  return { ctx, page, externas, errores };
}

// ---------- 1. Modo navegador, sin conexión ----------
console.log('Interfaz en modo navegador (sin conexión):');
{
  const { ctx, page, externas, errores } = await abrir(false);
  ok(externas.length === 0, 'no intenta cargar recursos externos' + (externas.length ? ': ' + externas.slice(0, 3).join(', ') : ''));
  const fuentes = await page.evaluate(async () => { const f = []; for (const [n, w] of [['Inter', 400], ['Inter', 600], ['Space Grotesk', 600], ['Manrope', 800]]) if (!(await document.fonts.load(`${w} 16px "${n}"`)).length) f.push(n + ' ' + w); return f; });
  ok(fuentes.length === 0, 'fuentes locales cargadas (Inter, Space Grotesk, Manrope)' + (fuentes.length ? ' faltan: ' + fuentes : ''));
  const html = (await import('node:fs')).readFileSync(new URL('../app/src/main/assets/www/index.html', import.meta.url), 'utf8');
  const webVer = (html.match(/const WEB_VER='([^']+)'/) || [])[1];
  const gradle = (await import('node:fs')).readFileSync(new URL('../app/build.gradle.kts', import.meta.url), 'utf8');
  const apkVer = (gradle.match(/versionName = "([^"]+)"/) || [])[1];
  ok(webVer && webVer === apkVer, `versión de la interfaz (${webVer}) igual a la del APK (${apkVer})`);
  ok(!/'a3Des v\d/.test(html), 'la franja de las vistas capturadas usa la versión real (sin versión fija)');
  for (const [b, sel] of [['vcaso', '#caso'], ['vfoto', '#photo'], ['vreg', '#reg'], ['v3d', 'main']]) {
    await page.click('#' + b);
    ok(await page.$eval(sel, el => !el.hidden), `pestaña ${b} se muestra`);
  }
  await page.click('#vcaso');
  await page.click('#cnew');
  await page.fill('#cf_titulo', 'Caso de prueba «Ñuñoa» "sitio"\\nlínea');
  await page.press('#cf_titulo', 'Tab');
  await page.waitForTimeout(300);
  await page.click('#lver');
  await page.waitForTimeout(300);
  ok(/Bitácora íntegra/.test(await page.textContent('#lres')), 'verificación de bitácora: íntegra');
  const id = await page.evaluate(() => Object.keys(localStorage).find(k => k.startsWith('a3des:log:')));
  const L = JSON.parse(await page.evaluate(k => localStorage.getItem(k), id));
  ok(L.length >= 2 && cadena(L) === -1, `cadena recalculada fuera del navegador coincide (${L.length} registros)`);
  // exportación JSON
  const [dl] = await Promise.all([page.waitForEvent('download', { timeout: 5000 }).catch(() => null), page.click('#repjson')]);
  let J = null; if (dl) { try { J = JSON.parse(fs.readFileSync(await dl.path(), 'utf8')); } catch (e) {} }
  ok(J && J.esquema === 'a3des-cartiya-v1' && Array.isArray(J.bitacora), 'exportación JSON con esquema a3des-cartiya-v1');
  if (J) ok(cadena(J.bitacora.map(e => ({ i: e.i, ts: e.ts, caseId: J.caso.id, action: e.accion, detail: e.detalle, prev: e.prev, hash: e.hash }))) === -1, 'bitácora exportada verificable');
  // alteración
  const T = JSON.parse(JSON.stringify(L)); T[1].detail += ' (alterado)';
  await page.evaluate(([k, v]) => localStorage.setItem(k, v), [id, JSON.stringify(T)]);
  await page.click('#lver'); await page.waitForTimeout(300);
  ok(/ALERTA: la cadena se rompe en el registro 2/.test(await page.textContent('#lres')), 'detecta la alteración en el registro 2');
  // accesibilidad básica
  const a11y = await page.evaluate(() => {
    const vis = el => el.offsetParent !== null || el.getClientRects().length;
    const nombre = el => (el.getAttribute('aria-label') || el.getAttribute('title') || el.textContent || '').trim() || (el.labels && [...el.labels].map(l => l.textContent).join('').trim());
    const p = [];
    for (const el of document.querySelectorAll('button, a[href], input:not([type=hidden]):not([hidden]), select, textarea')) if (!nombre(el) && !(el.id && document.querySelector(`label[for="${el.id}"]`))) p.push(el.outerHTML.slice(0, 80));
    for (const im of document.querySelectorAll('img')) if (!im.hasAttribute('alt')) p.push(im.outerHTML.slice(0, 80));
    for (const el of document.querySelectorAll('[role=radio]')) if (!el.hasAttribute('aria-checked')) p.push('radio sin aria-checked: ' + el.outerHTML.slice(0, 60));
    return { p, lang: document.documentElement.lang };
  });
  ok(a11y.lang === 'es', 'documento declarado en español');
  ok(a11y.p.length === 0, 'controles con nombre accesible' + (a11y.p.length ? ':\n      ' + a11y.p.join('\n      ') : ''));
  ok(!(await page.$('#a3err:not([hidden])')), 'sin avisos de error en pantalla');
  ok(errores.length === 0, 'sin errores de página' + (errores.length ? ':\n      ' + errores.join('\n      ') : ''));
  await ctx.close();
}

// ---------- 1b. Informe y avisos de error ----------
console.log('Informe y manejo de errores:');
{
  const { ctx, page, errores } = await abrir(true);
  await page.evaluate(() => { window.__print = null; A3.print = (html, t) => { window.__print = { html, t }; }; });
  await page.click('#vcaso'); await page.click('#cnew');
  await page.fill('#cf_titulo', 'Informe de prueba'); await page.press('#cf_titulo', 'Tab');
  await page.click('#rep'); await page.waitForFunction(() => window.__print, null, { timeout: 8000 }).catch(() => {});
  const pr = await page.evaluate(() => window.__print);
  ok(pr && /Anexo A/.test(pr.html) && /Informe de prueba/.test(pr.html), 'informe pericial generado (portada y anexos)');
  ok(errores.length === 0, 'informe sin errores de página' + (errores.length ? ': ' + errores.join(' | ') : ''));
  await ctx.close();
  // si falta un archivo de la interfaz, se avisa en pantalla (antes quedaba en blanco sin explicación)
  const c2 = await browser.newContext();
  await c2.route('**/three.module.js', rt => rt.abort());
  await c2.route(/^https?:\/\/(?!127\.0\.0\.1)/, rt => rt.abort());
  const p2 = await c2.newPage(); await p2.goto(BASE); await p2.waitForTimeout(800);
  const t = await p2.$eval('#a3err', el => !el.hidden && el.textContent).catch(() => null);
  ok(t && /no se pudo cargar/.test(t), 'aviso visible si falta un archivo de la interfaz');
  await c2.close();
}

// ---------- 2. Con puente A3 simulado (como en el teléfono) ----------
console.log('Interfaz con puente A3 simulado:');
{
  const { ctx, page, externas, errores } = await abrir(true);
  ok(externas.length === 0, 'sin red externa');
  await page.click('#vcaso'); await page.click('#cnew');
  await page.fill('#cf_titulo', 'Prueba en equipo'); await page.press('#cf_titulo', 'Tab');
  await page.waitForTimeout(300);
  const logs = await page.evaluate(() => window.__logs);
  const L = Object.values(logs)[0] || [];
  ok(L.length >= 2 && cadena(L) === -1, `bitácora enviada al puente y encadenada (${L.length} registros)`);
  await page.click('#repjson'); await page.waitForTimeout(500);
  const files = await page.evaluate(() => window.__files);
  const nom = Object.keys(files)[0];
  ok(nom && JSON.parse(Buffer.from(files[nom], 'base64').toString('utf8')).esquema === 'a3des-cartiya-v1', 'JSON guardado con A3.saveFile');
  await page.click('#vreg'); await page.waitForTimeout(200);
  ok(await page.$eval('#reg', el => !el.hidden), 'Registro abre con el puente');
  // medidas de control con instrumento externo (v0.12)
  await page.click('#v3d'); await page.waitForTimeout(800);
  await page.click('#ctAdd'); await page.fill('#cd', 'Puerta'); await page.fill('#cr', '0.912'); await page.click('#dok'); await page.waitForTimeout(200);
  await page.evaluate(() => document.querySelector('#tools [data-m=orbit]').click());
  ok(/0\.912 m/.test(await page.textContent('#ctList')), 'medida de control ingresada a mano');
  const csv = 'Nombre;Distancia [mm]\nMesa;1200\nMuro;5998\n';
  await page.setInputFiles('#ctCsv', { name: 'disto.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) });
  await page.waitForTimeout(200);
  ok(/2 medidas/.test(await page.textContent('#dbody')) && await page.$eval('#cu', el => el.value) === 'mm', 'CSV del medidor: detecta columna y unidad (mm)');
  await page.click('#dok'); await page.waitForTimeout(200);
  ok(/1\.200 m/.test(await page.textContent('#ctList')) && /5\.998 m/.test(await page.textContent('#ctList')), 'CSV importado y convertido a metros');
  const files2 = await page.evaluate(() => window.__files);
  ok(Object.keys(files2).length >= 1, 'exportaciones disponibles tras los controles');
  ok(errores.length === 0, 'sin errores de página' + (errores.length ? ':\n      ' + errores.join('\n      ') : ''));
  await ctx.close();
}

await browser.close(); srv.close();
console.log(`\n${n - fallas}/${n} comprobaciones correctas.`);
process.exit(fallas ? 1 : 0);
