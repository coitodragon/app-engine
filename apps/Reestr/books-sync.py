#!/usr/bin/env python3
"""Copies the reader (repo coitodragon/Bookies, "Мои книги") into the Reestr repo as app-data/books and adapts it to run inside the app.
usage: python3 apps/Reestr/books-sync.py <Bookies clone> <Files clone>"""
import os, re, shutil, sys
src, out = sys.argv[1], os.path.join(sys.argv[2], 'app-data', 'books')
SKIP = {'sw.js', 'manifest.webmanifest', 'README.md', 'icon-512.png', 'maskable-512.png'}
shutil.rmtree(out, ignore_errors=True); os.makedirs(out)
for n in sorted(os.listdir(src)):
    if n not in SKIP and os.path.isfile(os.path.join(src, n)):
        shutil.copyfile(os.path.join(src, n), os.path.join(out, n))
def edit(name, pairs):
    p = os.path.join(out, name); s = open(p, encoding='utf-8').read()
    for a, b in pairs:
        if s.count(a) != 1: raise SystemExit('%s: %d matches for %r' % (name, s.count(a), a[:70]))
        s = s.replace(a, b)
    open(p, 'w', encoding='utf-8').write(s)
p = os.path.join(out, 'index.html'); s = open(p, encoding='utf-8').read()
k = s.index('<div id="swUpd"'); s = s[:k] + s[s.index('</body>', k):]   # the web update banner
open(p, 'w', encoding='utf-8').write(s)
edit('index.html', [
    ('<link rel="manifest" href="manifest.webmanifest">\n', ''),
    ('    <h1>Мои книги</h1>\n', '    <button class="icon-btn" id="appBack" aria-label="Назад в Реестр"><svg viewBox="0 0 24 24"><path d="M15 5l-7 7 7 7"/></svg></button>\n    <h1 style="flex:1">Мои книги</h1>\n'),
    ('<button class="add-btn" id="addBtn">', '<button class="add-btn" id="addBtn" hidden style="display:none">'),
    ('<button class="big-btn" id="addBtn2">', '<button class="big-btn" id="addBtn2" hidden style="display:none">'),
    ('<p>Нажмите «Добавить» и выберите файл книги на телефоне или компьютере. Можно сразу несколько.</p>', '<p>Найдите книгу в Реестре и нажмите «Читать». Она появится здесь, и место чтения сохранится.</p>'),
])
edit('app.js', [
    ("// ---------- Настройки ----------\nconst DEFAULTS", "// Встроено в «Реестр»: мост Book (close, awake, fullscreen, theme)\nconst Book = window.Book || { close() {}, awake() {}, fullscreen() {}, theme() {} };\nlet direct = false; // книга открыта прямо из Реестра: «Назад» возвращает туда\nlet lastSave = Promise.resolve();\n\n// ---------- Настройки ----------\nconst DEFAULTS"),
    ("  $$('.themes button').forEach((b) => b.classList.toggle('on', b.dataset.theme === settings.theme));\n", "  Book.theme(THEME_COLORS[settings.theme] || '#fbfaf7', !['light', 'sepia'].includes(settings.theme));\n  $$('.themes button').forEach((b) => b.classList.toggle('on', b.dataset.theme === settings.theme));\n"),
    # the same file under a new name is still the same book
    ("existing.find((b) => b.srcKey === key);", "existing.find((b) => b.srcKey === key) || existing.find((b) => b.size === f.size && /[^.]*$/.exec(b.fileName || '')[0].toLowerCase() === /[^.]*$/.exec(f.name)[0].toLowerCase());"),
    ("    if (dup) { app.toast(`«${dup.title}» уже есть в библиотеке`); lastId", "    if (dup) { lastId"),
    ("  if (ok) app.toast(ok === 1 ? 'Книга добавлена' : `Добавлено книг: ${ok}`);\n  if (files.length === 1 && lastId && ok === 1) openBook(lastId);", "  if (ok) $('#toast').hidden = true;\n  if (lastId) await openBook(lastId);"),
    ("    app.toast('Ошибка открытия: ' + (e.message || e), 5000);\n", "    app.toast('Ошибка открытия: ' + (e.message || e), 5000);\n    direct = false;\n"),
    ("function closeReader() {\n  savePosNow();\n", "function closeReader() {\n  savePosNow();\n  if (direct) { lastSave.catch(() => {}).then(() => Book.close()); return; }\n"),
    ("    db.putBook(currentMeta);\n  } catch", "    lastSave = db.putBook(currentMeta);\n  } catch"),
    ("  if (!settings.keepAwake || !('wakeLock' in navigator) || !app.reader) return;\n  try { wl = await navigator.wakeLock.request('screen'); } catch {}\n", "  Book.awake(!!(settings.keepAwake && app.reader));\n"),
    ("function releaseWake() { try { wl && wl.release(); } catch {} wl = null; }", "function releaseWake() { Book.awake(false); }"),
    ("  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});\n  else if (document.documentElement.requestFullscreen) document.documentElement.requestFullscreen().catch(() => app.toast('Полноэкранный режим недоступен'));\n  else app.toast('Добавьте приложение на главный экран — оно откроется на весь экран');\n", "  Book.fullscreen();\n"),
    ("if ('serviceWorker' in navigator && location.protocol !== 'file:') {\n  navigator.serviceWorker.register('sw.js').catch(() => {});\n}\n", ""),
    ("renderLibrary();\nimportShared();\n", """$('#appBack').onclick = () => Book.close();
// Кнопка «Назад» телефона. false — закрыть экран чтения
window.__back = () => {
  if (!$('#notePop').hidden) { hideNote(); return true; }
  if (openSheetEl || app.reader) { history.back(); return true; }
  return false;
};
async function openFromApp() {
  const name = new URL(location.href).searchParams.get('name');
  if (!name) return renderLibrary();
  history.replaceState(null, '', location.pathname);
  direct = true;
  showView('reader');
  $('#pages').hidden = true; $('#loading').hidden = false;
  try {
    const r = await fetch('open-book');
    if (!r.ok) throw new Error('файл не читается');
    await addFiles([new File([await r.blob()], name)]);
  } catch (e) { console.error(e); app.toast('Не удалось открыть: ' + (e.message || e), 6000); }
  if (!app.reader) { direct = false; $('#loading').hidden = true; showView('library'); renderLibrary(); }
}
openFromApp();
"""),
])
s = open(os.path.join(out, 'app.js'), encoding='utf-8').read()
a = s.index('// ---------- Файлы, переданные через'); b = s.index('// ---------- Запуск ----------')
open(os.path.join(out, 'app.js'), 'w', encoding='utf-8').write(s[:a] + s[b:])
print('books:', len(os.listdir(out)), 'files')
