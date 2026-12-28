"""Work/Rest bookmark on a fake VMA (synthetic crew; real pages never go into the repo).
Run: python3 build.py && python3 tests/test_workrest.py [--real DIR]   (needs playwright + chromium)
--real DIR: DIR holds saved crew_work_entries.htm and work_entry.htm (local check only)."""
import http.server, threading, sys, os, re, random, urllib.parse
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-workrest.js'), encoding='utf-8').read()
RANKS = ['CPTN', 'C/O', 'ACO', '2/O', '3/O', 'BSN', 'ASD (AB)', 'ASD (AB)', 'OS', 'C/E', '2/E', '3/E', 'ETO', 'ASE (OLR)', 'C/S', 'MSM - CAT']
REAL = None
if '--real' in sys.argv:
    d = sys.argv[sys.argv.index('--real') + 1]
    REAL = {k: open(os.path.join(d, f), encoding='utf-8', errors='replace').read() for k, f in [('crew', 'crew_work_entries.htm'), ('day', 'work_entry.htm')]}

def crew(n):
    random.seed(n)
    return [{'id': str(20000 + i), 'rank': RANKS[i % len(RANKS)], 'name': 'Sailor%02d Test' % i, 'pink': i % 3 == 0} for i in range(n)]

def hours(pid, day):
    i = int(pid) % 4
    spec = [[(8, 12, 1), (13, 17, 1)], [(0, 4, 2), (12, 16, 2)], [(6, 12, 1), (13, 19, 1), (21, 24, 1)], [(4, 8, 2), (16, 20, 2), (2, 3, 1)]][i]
    h = [0] * 48
    for f, t, c in spec:
        for k in range(f * 2, t * 2): h[k] = c
    return h

def crew_page(day, n):
    rows = ''.join('<tr><td>%s</td><td><a %shref="http://vma/vma/wrktme/work_entry?marinerid=%s&amp;date_entry=%s">%s</a></td><td></td><td>Nowhere</td></tr>'
                   % (p['rank'], 'style=" background-color: pink; " ' if p['pink'] else '', p['id'], day, p['name']) for p in crew(n))
    return '<html><head><meta charset="utf-8"><title>WORKTIME Crew Work Entries</title></head><body><form name="SRCHFORM"><input name="when" value="%s"></form><table>%s</table></body></html>' % (day, rows)

def day_page(pid, day, n):
    p = next((x for x in crew(n) if x['id'] == pid), None)
    has = 'false' if p and p['pink'] else 'true'
    grid = ''.join('<script type="text/javascript">workhour[%d]=%d;</script><td id="colhr%d"></td>' % (i, v, i) for i, v in enumerate(hours(pid, day)))
    return ('<html><head><meta charset="utf-8"></head><body><input type="hidden" id="marinerid" name="marinerid" value="%s"><input type="hidden" id="msid" value="1"><input type="hidden" id="vslid" value="622">'
            '<select id="work_type"><option value=""></option><option value="p">Port</option><option value="s" selected="selected">Sea</option></select><textarea id="comment"></textarea>'
            '<script>var workhour=new Array(48);function checkNormalWorkingHours(){var workTypeSelection = 133.5\nvar maximumNormalWorkingHours=320;var lowerLimitOfNormalWorkingHours=270;var middleLimitOfNormalWorkingHours=300}</script>'
            '<table><tr>%s</tr></table><span id="date_entry">%s</span><span id="hasData">%s</span></body></html>') % (pid, grid, day, has)

N = [34]
WE = [0]
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = urllib.parse.parse_qs(u.query)
        if u.path == '/vma/wrktme/crew_work_entries':
            day = q['when'][0]
            body = re.sub(r'(name="when"[^>]*value=")\d{8}', r'\g<1>' + day, REAL['crew']) if REAL else crew_page(day, N[0])
        elif u.path == '/vma/wrktme/work_entry':
            WE[0] += 1
            pid, day = q['marinerid'][0], q['date_entry'][0]
            if REAL:
                body = re.sub(r'(id="marinerid"[^>]*value=")\d+', r'\g<1>' + pid, REAL['day'])
                body = re.sub(r'(id="date_entry"[^>]*>)\d{8}', r'\g<1>' + day, body)
            else:
                body = day_page(pid, day, N[0])
        elif u.path == '/vma/index':
            body = '<html><body><h1>VMA</h1></body></html>'
        else:
            self.send_response(404); self.end_headers(); return
        b = body.encode('utf-8'); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.end_headers(); self.wfile.write(b)

srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
url = 'http://127.0.0.1:%d/vma/index' % srv.server_port
fail = 0
with sync_playwright() as pw:
    br = pw.chromium.launch(); pg = br.new_page(viewport={'width': 1440, 'height': 900})
    errs = []; pg.on('pageerror', lambda e: errs.append(str(e)))
    for n in ([None] if REAL else [34, 5, 41]):
        if n: N[0] = n
        pg.goto(url); pg.add_script_tag(content=CODE)
        pg.wait_for_function("document.querySelector('#wrz [data-m]') && /чел\\./.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
        rows = pg.locator('#wrz tbody tr').count(); msg = pg.locator('#wrz [data-m]').inner_text()
        want = len(re.findall(r'work_entry\?marinerid=(\d+)', REAL['crew'])) if REAL else n
        want = len(set(re.findall(r'work_entry\?marinerid=(\d+)', REAL['crew']))) if REAL else n
        ok = rows == want and 'ошибок' not in msg
        print(('OK  ' if ok else 'FAIL'), 'crew', want, 'rows', rows, '|', msg); fail += not ok
        if n == 34 or REAL:
            pg.screenshot(path=os.path.join(HERE, 'workrest-%s.png' % ('real' if REAL else n)))
            pg.click('#wrz [data-flt=empty]'); e = pg.locator('#wrz tbody tr').count()
            pink = len(re.findall(r'background-color: pink', REAL['crew'])) if REAL else sum(p['pink'] for p in crew(34))
            print('    filter «не заполнены»:', e, '(pink in list:', pink, ')')
            pg.click('#wrz [data-flt=all]'); pg.click('#wrz [data-a=week]')
            pg.wait_for_function("/7 дней посчитан/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=120000)
            print('    7 дней:', pg.locator('#wrz tbody tr').first.inner_text().replace('\n', ' ')[:160])
            pg.click('#wrz [data-a=next]'); pg.wait_for_function("/чел\\./.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
            print('    next day:', pg.locator('#wrz [data-m]').inner_text())
        pg.click('#wrz [data-a=close]'); assert pg.locator('#wrz').count() == 0
    if not REAL:
        # copy of days (28.12.2026): reopening the same day reads yesterday from the copy, ↻ reads everything again
        N[0] = 34; wait = "/чел\\./.test(document.querySelector('#wrz [data-m]').textContent)&&!/Читаю/.test(document.querySelector('#wrz [data-m]').textContent)"
        pg.goto(url); pg.evaluate("localStorage.removeItem('wrd1')"); WE[0] = 0; pg.add_script_tag(content=CODE)
        pg.wait_for_function(wait, timeout=60000); a1 = WE[0]; pg.click('#wrz [data-a=close]')
        WE[0] = 0; pg.add_script_tag(content=CODE); pg.wait_for_function(wait, timeout=60000); a2 = WE[0]; m2 = pg.locator('#wrz [data-m]').inner_text()
        WE[0] = 0; pg.click('#wrz [data-a=reload]'); pg.wait_for_timeout(300); pg.wait_for_function(wait, timeout=60000); a3 = WE[0]
        ok = a1 == 68 and a2 == 34 and 'вчера из копии у 34' in m2 and a3 == 68
        print(('OK  ' if ok else 'FAIL'), 'day pages: first open', a1, '| reopen', a2, '|', m2, '| ↻', a3); fail += not ok
        pg.click('#wrz [data-a=close]')
    if errs: print('JS errors:', errs); fail += 1
    br.close()
srv.shutdown()
print('FAILED' if fail else 'ALL OK'); sys.exit(1 if fail else 0)
