"""PMS photo reports bookmark on a fake VMA (synthetic pages, like the ones VMA Lover's runner expects).
Run: python3 build.py && python3 tests/test_photos.py"""
import http.server, threading, os, urllib.parse, re, json, html, time
from playwright.sync_api import sync_playwright
HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-photos.js'), encoding='utf-8').read()
JOBS = {'11': 'Mooring bitt S/N: MF-A02, 2 pieces', '12': 'Fwd Horizontal rollers', '13': 'Panama chock s/n:MF-S20, 2 pieces'}
ATT = {k: [] for k in JOBS}; SUB = {}; LOG = []
def job_page(i):
    q = 'IN QUEUE ' + SUB[i] if i in SUB else ''
    return ('<html><body><h3>%s</h3>%s<form name="compform" action="ism_pmsjob" method="post"><input type="hidden" name="action" value="perjobupd"><input type="hidden" name="id" value="%s">'
            '<button type="button" onclick="location.href=\'atts?id=%s\'">Manage Attachments (%d)</button>'
            '<select name="plastinspdateY"><option>2025</option><option>2026</option></select><input name="plastinspdateM"><input name="plastinspdateD">'
            '<input type="radio" name="done" value="yes">Yes<input type="radio" name="done" value="no" checked>No<input type="radio" name="um" value="no">'
            '<textarea name="comment"></textarea><input type="submit" value="Submit"></form></body></html>') % (html.escape(JOBS[i]), q, i, i, len(ATT[i]))
def att_page(i):
    rows = ''.join('<tr><td>%d. %s</td><td><a href="del?id=%s&n=%d" onclick="return confirm(\'Delete?\')">Delete</a></td></tr>' % (n + 1, html.escape(f), i, n) for n, f in enumerate(ATT[i]))
    return ('<html><body><form name="ismuploadform" action="upload?id=%s" method="post" enctype="multipart/form-data"><input type="file" name="fileupload"><input type="submit" value="Upload"></form>'
            '<table>%s</table><button type="button" onclick="location.href=\'ism_pmsact?id=%s\'">Back to the job</button></body></html>') % (i, rows, i)
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, b):
        self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.end_headers(); self.wfile.write(b.encode())
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}; LOG.append(('GET', u.path, q))
        if u.path == '/vma/index': return self.send('<html><body>VMA</body></html>')
        if u.path == '/vma/ism/ism_pmsact': return self.send(job_page(q['id']))
        if u.path == '/vma/ism/atts': return self.send(att_page(q['id']))
        if u.path == '/vma/ism/del': ATT[q['id']].pop(int(q['n'])); return self.send(att_page(q['id']))
        self.send_response(404); self.end_headers()
    def do_POST(self):
        u = urllib.parse.urlparse(self.path); q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        n = int(self.headers.get('Content-Length', 0)); body = self.rfile.read(n); LOG.append(('POST', u.path, q))
        if u.path == '/vma/ism/upload':
            m = re.search(rb'filename="([^"]*)"', body); ATT[q['id']].append(m.group(1).decode()); time.sleep(0.2); return self.send(att_page(q['id']))
        if u.path == '/vma/ism/ism_pmsjob':
            f = {k: v[0] for k, v in urllib.parse.parse_qs(body.decode(), keep_blank_values=True).items()}
            SUB[f['id']] = '%s-%s-%s done=%s comment=%s' % (f.get('plastinspdateY'), f.get('plastinspdateM'), f.get('plastinspdateD'), f.get('done'), f.get('comment'))
            return self.send('<html><body>Saved</body></html>')
        self.send_response(403); self.end_headers()
srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
B = 'http://127.0.0.1:%d' % srv.server_address[1]
fail = 0
def ok(c, w):
    global fail; print('OK  ' if c else 'FAIL', w); fail += not c
rows = [{'id': i, 'machine': 'Mooring Fittings', 'name': n, 'href': 'ism_pmsact?id=%s&vslid=622' % i, 'lastDone': '01/06/26', 'queue': '', 'period': 'Six Monthly', 'location': 'Deck'} for i, n in JOBS.items()]
rows.append({'id': '20', 'machine': 'Main Engine', 'name': 'Turbocharger', 'href': 'ism_pmsact?id=20', 'lastDone': '', 'queue': '', 'period': 'Yearly', 'location': ''})
import tempfile
tmp = tempfile.mkdtemp(); names = ['16. MF-A02 P.jpg', '16. MF-A02 S.jpg', '12. Fwd Horizontal rollers (2).jpg', '12. Fwd Horizontal rollers.jpg', '99. MF-Z99 P.jpg', '1. MF-S20 P.jpg']
paths = []
for n in names:
    p = os.path.join(tmp, n); open(p, 'wb').write(b'\xff\xd8\xff' + n.encode() + b'\xff\xd9'); paths.append(p)
with sync_playwright() as pw:
    br = pw.chromium.launch(); pg = br.new_page(viewport={'width': 1400, 'height': 900}); errs = []
    pg.on('pageerror', lambda e: errs.append(str(e))); pg.on('dialog', lambda d: d.accept())
    pg.goto(B + '/vma/index')
    pg.evaluate("""rows=>new Promise(ok=>{var r=indexedDB.open('ppf',1);r.onupgradeneeded=()=>r.result.createObjectStore('k');r.onsuccess=()=>{var t=r.result.transaction('k','readwrite');t.objectStore('k').put({at:Date.now(),rows:rows},'rows');t.oncomplete=()=>{r.result.close();ok()}}})""", rows)
    pg.evaluate(CODE)
    pg.wait_for_function("()=>/Перетащите сюда фото/.test(document.querySelector('#wph [data-tb]').innerText)", timeout=10000)
    ok('работ «Mooring Fittings»: 3' in pg.inner_text('#wph .hd'), 'only Mooring Fittings jobs counted')
    # drop two photos on the window, then add the rest by the picker
    pg.evaluate('''()=>{var dt=new DataTransfer();['16. MF-A02 P.jpg','16. MF-A02 S.jpg'].forEach(n=>dt.items.add(new File([new Uint8Array([255,216,255,217])],n,{type:'image/jpeg'})));
      document.getElementById('wph').dispatchEvent(new DragEvent('drop',{dataTransfer:dt,bubbles:true,cancelable:true}));}''')
    pg.wait_for_selector('#wph table', timeout=5000)
    ok(pg.evaluate("()=>document.querySelectorAll('#wph [data-tick]').length") == 3, 'jobs listed after the drop')
    tx = pg.inner_text('#wph [data-tb]'); ok('16. MF-A02 P.jpg' in tx and '16. MF-A02 S.jpg' in tx, 'dropped photos sorted without renaming')
    ok(pg.evaluate("()=>[...document.querySelectorAll('#wph [data-tb] td b')].some(b=>b.textContent==='MF-A02')"), 'S/N shown from VMA, nothing to type')
    pg.set_input_files('#wph [data-many]', paths); pg.wait_for_timeout(300)
    t = pg.inner_text('#wph [data-tb]'); bar = pg.inner_text('#wph .bar')
    ok(('16. MF-A02 P.jpg' in t and '16. MF-A02 S.jpg' in t), 'MF-A02 photos sorted to its job by S/N')
    ok('12. Fwd Horizontal rollers (2).jpg' in t and 'Фото без работы (1)' in t and '99. MF-Z99 P.jpg' in t, 'job without S/N matched by name; unknown photo left over')
    ok(pg.evaluate("()=>document.querySelectorAll('#wph [data-tick]:checked').length") == 3, 'jobs with photos ticked')
    ok('2 из 2 ✓' in t and '1 из 2 — не хватает 1' in t and '2 из 1 — лишних 1' in t, 'counts: MF-A02 ok, MF-S20 one missing, rollers one extra')
    ok(pg.evaluate("()=>document.querySelectorAll('#wph tr.row-o').length") == 1 and 'не хватает: 1' in bar and 'лишние: 1' in bar, 'rows and summary highlighted')
    pg.screenshot(path='/tmp/photos_pre.png')
    # take the extra rollers photo off with ✕, then put it back, then off again
    pg.click('#wph [data-x="12|12. Fwd Horizontal rollers.jpg"]'); t2 = pg.inner_text('#wph [data-tb]')
    ok('1 из 1 ✓' in t2 and pg.evaluate("()=>!!document.querySelector('#wph .ph.off')"), 'extra photo taken off with ✕ (crossed out)')
    pg.click('#wph [data-x="12|12. Fwd Horizontal rollers.jpg"]'); ok('2 из 1' in pg.inner_text('#wph [data-tb]'), '↩ puts it back')
    pg.click('#wph [data-x="12|12. Fwd Horizontal rollers.jpg"]')
    pg.click('#wph [data-a=ff]'); ok(pg.evaluate("()=>document.querySelectorAll('#wph [data-tick]').length") == 1, 'filter: only the job with a wrong count'); pg.click('#wph [data-a=ff]')
    pg.fill('#wph [data-k=comment]', 'Inspected, greased'); pg.dispatch_event('#wph [data-k=comment]', 'change')
    pg.fill('#wph [data-k=date]', '2026-12-20'); pg.dispatch_event('#wph [data-k=date]', 'change')
    # untick the third job, then run
    pg.uncheck('#wph [data-tick="13"]')
    pg.click('#wph [data-a=test]')
    pg.wait_for_function("()=>/ТЕСТ/.test(document.querySelector('#wph [data-st=\"11\"]').textContent)", timeout=30000)
    ok(not SUB and ATT['11'] == ['16. MF-A02 P.jpg', '16. MF-A02 S.jpg'], 'test run: photos attached, nothing submitted')
    pg.click('#wph [data-a=go]')
    pg.wait_for_function("()=>/Готово/.test(document.querySelector('#wph .hd').textContent)", timeout=60000)
    st = pg.inner_text('#wph [data-tb]'); print(st[:600])
    ok(SUB.get('11', '').startswith('2026-12-20 done=yes comment=Inspected, greased') and '12' in SUB and '13' not in SUB, 'two reports submitted with date, Done=yes, comment: %s' % SUB)
    ok(ATT['11'] == ['16. MF-A02 P.jpg', '16. MF-A02 S.jpg'], 'no duplicate upload after the test run: %s' % ATT['11'])
    ok(ATT['12'] == ['12. Fwd Horizontal rollers (2).jpg'], 'rollers: only the photo left after ✕ attached')
    ok(st.count('✓ отправлено') == 2, 'both confirmed on the job page')
    ok(not errs, 'no page errors %s' % errs)
    pg.screenshot(path='/tmp/photos.png'); br.close()
print('ALL OK' if not fail else '%d FAILED' % fail)
