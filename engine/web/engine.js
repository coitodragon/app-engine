/* app-engine web part: update bar, toast, "About" screen with principles and privacy policy.
   Needs window.APP_CONFIG (written by the generator from app.json). Public API: window.Engine */
(function () {
  'use strict';
  var C = window.APP_CONFIG || {};
  var RU = (C.lang || 'en') === 'ru';
  var T = RU ? {
    newVer: 'Есть новая версия (build %)', install: 'Установить', later: 'Позже',
    dl: 'Скачиваю… %%', press: 'Нажмите «Обновить» в окне Android', failed: 'Обновление не удалось',
    latest: 'У вас последняя версия (build %)', offline: 'Нет интернета — проверить нельзя',
    checking: 'Проверяю…', onlyApp: 'Обновления — только в Android-приложении', updated: 'Обновлено до build % ✓',
    about: 'О приложении', back: 'Назад', check: 'Проверить обновления', version: 'Версия',
    principles: 'Наши принципы', privacy: 'Конфиденциальность', perms: 'Разрешения и зачем они',
    data: 'Где ваши данные', contact: 'Связь', author: 'Разработчик', policyOnline: 'Политика конфиденциальности (онлайн)',
    source: 'Страница приложения на GitHub', report: 'Сообщить о проблеме или идее', updates: 'Обновления',
    storeUpd: 'Обновления приходят через магазин приложений.',
    netGh: 'Интернет нужен только для проверки и скачивания обновлений с GitHub (github.com). Больше приложение никуда не обращается.',
    netNone: 'Приложение не пользуется интернетом.',
    noAds: 'Нет рекламы, трекеров, аналитики и аккаунтов. Мы ничего не собираем и не продаём.',
    backup: 'Перед удалением приложения сделайте копию данных: удаление стирает данные приложения.',
    noPerm: 'Особых разрешений нет.'
  } : {
    newVer: 'New version available (build %)', install: 'Install', later: 'Later',
    dl: 'Downloading… %%', press: 'Press “Update” in the Android window', failed: 'Update failed',
    latest: 'You have the latest version (build %)', offline: 'No internet — cannot check',
    checking: 'Checking…', onlyApp: 'Updates work only in the Android app', updated: 'Updated to build % ✓',
    about: 'About', back: 'Back', check: 'Check for updates', version: 'Version',
    principles: 'Our principles', privacy: 'Privacy', perms: 'Permissions and why',
    data: 'Where your data lives', contact: 'Contact', author: 'Developer', policyOnline: 'Privacy policy (online)',
    source: 'App page on GitHub', report: 'Report a problem or idea', updates: 'Updates',
    storeUpd: 'Updates come through the app store.',
    netGh: 'Internet is used only to check for and download updates from GitHub (github.com). The app contacts nothing else.',
    netNone: 'The app does not use the internet.',
    noAds: 'No ads, trackers, analytics or accounts. We collect and sell nothing.',
    backup: 'Make a backup before uninstalling: uninstalling erases the app data.',
    noPerm: 'No special permissions.'
  };
  var PRINCIPLES = RU ? [
    'Лучшее приложение для своей задачи — иначе дорабатываем, а не выпускаем.',
    'Помогать людям, а не наживаться: без тёмных паттернов, скрытых подписок и рекламы-ловушек.',
    'Платят только за реальную пользу, по честной цене и понятным условиям.',
    'Учимся у других, но не копируем чужой дизайн и код.',
    'Каждый отзыв — правка и обновление. Ваши данные при обновлении не теряются.',
    'Никакого насилия, травли и вреда.',
    'Ваши данные остаются на вашем телефоне.'
  ] : [
    'The best app for its job — otherwise we improve it before release.',
    'Help people, not exploit them: no dark patterns, hidden subscriptions or ad traps.',
    'Pay only for real value, at a fair price with clear terms.',
    'We learn from others but never copy their design or code.',
    'Every piece of feedback becomes a fix and an update. Updates never lose your data.',
    'No violence, bullying or harm.',
    'Your data stays on your phone.'
  ];

  var HAS = typeof window.Android !== 'undefined';
  var info = {};
  try { if (HAS && Android.appInfo) info = JSON.parse(Android.appInfo()) || {}; } catch (e) { info = {}; }
  if (!info.build) { try { info.build = HAS && Android.appVersion ? +Android.appVersion() : 0; } catch (e) { info.build = 0; } }
  var canUpdate = HAS && !!Android.checkUpdate && info.updates !== false;
  var upd = { latest: 0, busy: false, lastCheck: 0, hidden: false };
  var dom = null, aboutOpen = false;

  function f(s, v) { return s.indexOf('%%') >= 0 ? s.replace('%%', v + '%') : s.replace('%', v); }
  function el(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
  function repoUrl(p) { return info.repo ? 'https://github.com/' + info.repo + (p || '') : ''; }
  function open(url) { if (!url) return; if (HAS && Android.openUrl) Android.openUrl(url); else window.open(url, '_blank', 'noopener'); }

  // Isolation: app styles must not leak in. Children are reset to browser defaults, then styled below.
  var CSS = '#eng-about *,#eng-upd *{all:revert;box-sizing:border-box}' +
    '#eng-toast,#eng-upd,#eng-about{box-sizing:border-box;letter-spacing:normal;text-transform:none;text-shadow:none}' +
    '#eng-toast{position:fixed;left:50%;bottom:24px;transform:translateX(-50%) translateY(20px);max-width:90%;background:#1d232b;color:#fff;padding:12px 18px;border-radius:12px;font:15px/1.35 system-ui,sans-serif;opacity:0;pointer-events:none;transition:.25s;z-index:2147483646;text-align:center}' +
    '#eng-toast.show{opacity:1;transform:translateX(-50%)}' +
    '#eng-upd{position:fixed;left:10px;right:10px;bottom:10px;display:none;align-items:center;gap:8px;background:#FFF0C2;color:#1d1d1d;border:1px solid #E8C860;border-radius:14px;padding:8px 8px 8px 14px;font:600 15px/1.3 system-ui,sans-serif;box-shadow:0 6px 24px rgba(0,0,0,.18);z-index:2147483645}' +
    '#eng-upd.show{display:flex}#eng-upd span{flex:1;min-width:0}' +
    '#eng-upd button{flex:none;width:auto;min-height:44px;min-width:44px;margin:0;border:0;border-radius:10px;padding:0 14px;font:700 15px system-ui,sans-serif;cursor:pointer}' +
    '#eng-upd .go{background:#1d232b;color:#fff}#eng-upd .go:disabled{opacity:.5}#eng-upd .x{background:transparent;color:#1d1d1d;font-size:20px}' +
    '#eng-about{position:fixed;inset:0;background:#f6f7f9;color:#16191d;z-index:2147483644;display:none;flex-direction:column;font:16px/1.45 system-ui,sans-serif}' +
    '#eng-about.show{display:flex}' +
    '#eng-about header{flex:none;display:flex;align-items:center;gap:6px;padding:6px 8px;background:' + (C.color || '#1d232b') + ';color:#fff}' +
    '#eng-about header h1{font-size:18px;margin:0;font-weight:700;color:#fff}' +
    '#eng-about header button{cursor:pointer;padding:0;min-width:48px;min-height:48px;border:0;background:transparent;color:#fff;font-size:24px}' +
    '#eng-about main{display:block;flex:1;overflow:auto;padding:14px 16px 40px;-webkit-overflow-scrolling:touch}' +
    '#eng-about main section{display:block;background:#fff;border-radius:14px;padding:14px 16px;margin:0 0 12px;box-shadow:0 1px 3px rgba(0,0,0,.06)}' +
    '#eng-about section h2{font-size:15px;margin:12px 0 8px;font-family:inherit;color:#3a4350;text-transform:uppercase;letter-spacing:.03em}' +
    '#eng-about section h2:first-child{margin-top:0}#eng-about section{color:#16191d}#eng-about section p{margin:6px 0}#eng-about section ul{margin:4px 0;padding-left:20px}#eng-about section li{margin:4px 0}' +
    '#eng-about section.hero{text-align:center}#eng-about section.hero b{display:block;font-size:22px;font-weight:700}#eng-about section p.mut{color:#4d5663;font-size:14px}' +
    '#eng-about section .btn{display:block;width:100%;min-height:48px;margin:8px 0 0;border-radius:12px;border:1.5px solid #1d232b;background:#fff;color:#1d232b;font:700 16px system-ui,sans-serif}' +
    '#eng-about section .btn.dark{background:#1d232b;color:#fff}' +
    '#eng-about section .lnk{display:block;width:100%;min-height:44px;text-align:left;border:0;background:transparent;color:#0b4fa8;font:600 16px system-ui,sans-serif;text-decoration:underline;padding:8px 0}';

  function ensureDom() {
    if (dom || !document.body) return dom;
    var st = el('style'); st.textContent = CSS; document.head.appendChild(st);
    var toastEl = el('div'); toastEl.id = 'eng-toast'; toastEl.setAttribute('role', 'status'); toastEl.setAttribute('aria-live', 'polite');
    var bar = el('div'); bar.id = 'eng-upd'; bar.setAttribute('role', 'alert');
    var txt = el('span'); var go = el('button', 'go', T.install); var x = el('button', 'x', '×');
    x.setAttribute('aria-label', T.later);
    go.onclick = doUpdate; x.onclick = function () { upd.hidden = true; bar.classList.remove('show'); };
    bar.appendChild(txt); bar.appendChild(go); bar.appendChild(x);
    var about = el('div'); about.id = 'eng-about'; about.setAttribute('role', 'dialog'); about.setAttribute('aria-modal', 'true'); about.setAttribute('aria-label', T.about);
    document.body.appendChild(about); document.body.appendChild(bar); document.body.appendChild(toastEl);
    dom = { toast: toastEl, bar: bar, txt: txt, go: go, about: about };
    return dom;
  }

  function toast(t) {
    if (!ensureDom()) return;
    dom.toast.textContent = t; dom.toast.classList.add('show');
    clearTimeout(toast.t); toast.t = setTimeout(function () { dom.toast.classList.remove('show'); }, 2600);
  }

  /* ---------- updates ---------- */
  function showBar(t, can) {
    if (!ensureDom()) return;
    dom.txt.textContent = t; dom.go.disabled = !can;
    if (!upd.hidden || !can) dom.bar.classList.add('show');
    var s = document.getElementById('eng-upd-status'); if (s) s.textContent = t;
  }
  function checkUpdate(manual) {
    if (!canUpdate) { if (manual) toast(info.updates === false ? T.storeUpd : T.onlyApp); return; }
    upd.lastCheck = Date.now();
    if (manual) { upd.hidden = false; toast(T.checking); }
    try { Android.checkUpdate(!!manual); } catch (e) { }
  }
  function doUpdate() {
    if (!upd.latest || upd.busy) return;
    upd.busy = true; upd.hidden = false; showBar(f(T.dl, 0), false);
    try { Android.installUpdate(String(upd.latest)); } catch (e) { upd.busy = false; }
  }
  window.onUpdateInfo = function (latest, mine, manual) {
    if (latest > mine) { upd.latest = latest; if (!upd.busy) showBar(f(T.newVer, latest), true); }
    else if (manual) toast(latest ? f(T.latest, mine) : T.offline);
  };
  window.onUpdateProgress = function (p) {
    upd.busy = true; showBar(p >= 100 ? T.press : f(T.dl, p), false);
    if (p >= 100) setTimeout(function () { upd.busy = false; showBar(f(T.newVer, upd.latest), true); }, 15000);
  };
  window.onUpdateFailed = function (msg) {
    upd.busy = false; if (upd.latest) showBar(f(T.newVer, upd.latest), true);
    toast(T.failed + (msg ? ': ' + msg : ''));
  };

  /* ---------- About ---------- */
  function section(title) { var s = el('section'); if (title) s.appendChild(el('h2', null, title)); return s; }
  function list(items) { var u = el('ul'); (items || []).forEach(function (t) { u.appendChild(el('li', null, t)); }); return u; }
  function link(text, url) { var b = el('button', 'lnk', text); b.onclick = function () { open(url); }; return b; }

  function buildAbout() {
    var a = ensureDom().about; a.textContent = '';
    var h = el('header'); var bk = el('button', null, '←'); bk.setAttribute('aria-label', T.back); bk.onclick = closeAbout;
    h.appendChild(bk); h.appendChild(el('h1', null, T.about)); a.appendChild(h);
    var m = el('main'); a.appendChild(m);

    var hero = section(); hero.className = 'hero';
    hero.appendChild(el('b', null, C.name || document.title));
    if (C.tagline) hero.appendChild(el('p', null, C.tagline));
    hero.appendChild(el('p', 'mut', T.version + ' ' + (info.version || '–') + ' · build ' + (info.build || '–')));
    m.appendChild(hero);

    var u = section(T.updates);
    if (canUpdate) {
      var st = el('p', 'mut', upd.latest > info.build ? f(T.newVer, upd.latest) : ''); st.id = 'eng-upd-status';
      u.appendChild(st);
      var cb = el('button', 'btn dark', T.check); cb.onclick = function () { checkUpdate(true); }; u.appendChild(cb);
    } else u.appendChild(el('p', null, info.updates === false ? T.storeUpd : T.onlyApp));
    m.appendChild(u);

    var p = section(T.principles); p.appendChild(list(PRINCIPLES)); m.appendChild(p);

    var pr = section(T.privacy);
    pr.appendChild(el('p', null, T.noAds));
    pr.appendChild(el('p', null, info.updates === false ? T.netNone : T.netGh));
    pr.appendChild(el('h2', null, T.data)); pr.appendChild(list(C.data));
    pr.appendChild(el('h2', null, T.perms));
    var perms = (C.permissions || []).filter(function (x) { return !(info.updates === false && x.github); });
    if (perms.length) pr.appendChild(list(perms.map(function (x) { return x.name + ' — ' + x.why; })));
    else pr.appendChild(el('p', null, T.noPerm));
    pr.appendChild(el('p', 'mut', T.backup));
    if (info.repo) pr.appendChild(link(T.policyOnline, repoUrl('/blob/main/PRIVACY.md')));
    m.appendChild(pr);

    var c = section(T.contact);
    c.appendChild(el('p', null, T.author + ': ' + (C.author || '')));
    if (info.repo) { c.appendChild(link(T.report, repoUrl('/issues'))); c.appendChild(link(T.source, repoUrl(''))); }
    if (C.email) c.appendChild(link(C.email, 'mailto:' + C.email));
    m.appendChild(c);
  }
  function openAbout() { buildAbout(); dom.about.classList.add('show'); aboutOpen = true; var b = dom.about.querySelector('header button'); if (b) b.focus(); }
  function closeAbout() { if (dom) dom.about.classList.remove('show'); aboutOpen = false; }

  /* ---------- start ---------- */
  function start() {
    ensureDom();
    if (!window.toast) window.toast = toast;
    var b = info.build, last = 0;
    try { last = +localStorage.getItem('engine.lastBuild') || 0; } catch (e) { }
    if (b && last && b > last) setTimeout(function () { toast(f(T.updated, b)); }, 700);
    try { if (b) localStorage.setItem('engine.lastBuild', String(b)); } catch (e) { }
    setTimeout(function () { checkUpdate(false); }, 1500);
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();

  window.Engine = {
    toast: toast, about: openAbout, closeAbout: closeAbout, checkUpdate: checkUpdate, build: function () { return info.build || 0; },
    info: info, config: C, open: open,
    back: function () { if (aboutOpen) { closeAbout(); return true; } return false; },
    resume: function () { if (Date.now() - upd.lastCheck > 3600e3) checkUpdate(false); }
  };
})();
