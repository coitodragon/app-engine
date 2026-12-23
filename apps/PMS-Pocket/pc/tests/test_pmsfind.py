"""PMS search bookmark on a fake VMA. The PMS list is a saved real page given by path (not in the repo), job pages are synthetic.
Run: python3 build.py && python3 tests/test_pmsfind.py /path/ISM_PMS_Reports.htm"""
import http.server, threading, os, sys, urllib.parse
from playwright.sync_api import sync_playwright
HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-pmsfind.js'), encoding='utf-8').read()
ISM = open(sys.argv[1], 'rb').read()
JOB = '''<html><body><form name="compform" action="ism_pmsjob" method="post"><table>
<tr><td>Done date</td><td><input name="donedate" value=""></td></tr><tr><td>Remarks</td><td><textarea name="rem"></textarea></td></tr></table></form>
<table><tr><th>Date</th><th>Rank</th><th>Report</th></tr>
<tr><td>12/03/2025</td><td>C/O</td><td>Brake holding test carried out, holding OK at 80 % SWL</td></tr>
<tr><td>14/03/2026</td><td>ACO</td><td>Brake holding test fwd windlass both sides OK</td></tr>
<tr><td>01/01/2024</td><td>C/O</td><td>Test done, brake lining renewed port side</td></tr></table></body></html>'''
LOG = []
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); LOG.append(u.path)
        if u.path == '/vma/ism/ism_pms': b = ISM
        elif u.path == '/vma/ism/ism_pmsact': b = JOB.encode()
        elif u.path == '/vma/index': b = b'<html><body>VMA</body></html>'
        else: self.send_response(404); self.end_headers(); return
        self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.end_headers(); self.wfile.write(b)
    def do_POST(self): LOG.append('POST'); self.send_response(403); self.end_headers()
srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
B = 'http://127.0.0.1:%d' % srv.server_address[1]
fail = 0
def ok(c, w):
    global fail; print('OK  ' if c else 'FAIL', w); fail += not c
with sync_playwright() as p:
    br = p.chromium.launch(); pg = br.new_page(viewport={'width': 1400, 'height': 900}); errs = []
    pg.on('pageerror', lambda e: errs.append(str(e)))
    pg.goto(B + '/vma/index'); pg.evaluate(CODE)
    pg.wait_for_function("()=>{var e=document.querySelector('#ppf .fl');return e&&/PMS прочитан/.test(e.innerText)}", timeout=60000)
    fl = pg.inner_text('#ppf .fl'); ok('703 работ' in fl, 'all jobs read: ' + fl[-60:])
    def s(q):
        pg.fill('#ppf input.q', q); pg.wait_for_timeout(500)
        return pg.evaluate("()=>[...document.querySelectorAll('#ppf .it')].map(e=>e.innerText)")
    r = s('brake lining'); ok(len(r) >= 1, 'text inside "what to do" found: %d' % len(r))
    r2 = s('brakee linnig'); ok(len(r2) >= len(r) >= 1, 'typos forgiven: %d' % len(r2))
    r3 = s('inventory'); ok(any('Spare Parts Inventory' in x for x in r3), 'name found')
    ranks = pg.evaluate("()=>[...document.querySelectorAll('#ppf [data-rank]')].length"); ok(ranks > 5, 'all ranks offered (%d)' % ranks)
    pg.wait_for_function("()=>document.querySelector('#ppf [data-h] table')", timeout=10000)
    h = pg.inner_text('#ppf [data-h]')
    ok('14.03.2026' in h and h.index('14.03.2026') < h.index('12.03.2025') < h.index('01.01.2024'), 'history newest first')
    ok('Done date' not in h, 'report form not taken as history')
    pg.click('#ppf [data-st=d365]'); r4 = s(''); ok(all('Сделано' in x for x in r4) and len(r4) > 0, 'done in a year filter: %d' % len(r4))
    pg.click('#ppf [data-st=alarm]'); r5 = s(''); ok(all('Просрочено' in x or 'IN QUEUE' in x for x in r5) and len(r5) > 0, 'overdue filter: %d' % len(r5))
    pg.click('#ppf [data-st=""]')
    ok('POST' not in LOG and set(LOG) <= {'/vma/index', '/vma/ism/ism_pms', '/vma/ism/ism_pmsact'}, 'only reads: %s' % sorted(set(LOG)))
    # reopen: saved copy, no new PMS read
    pg.evaluate("document.getElementById('ppf').remove()"); n = LOG.count('/vma/ism/ism_pms')
    pg.evaluate(CODE); pg.wait_for_timeout(800)
    ok(LOG.count('/vma/ism/ism_pms') == n and len(s('inventory')) > 0, 'reopen uses saved copy')
    pg.screenshot(path='/tmp/pmsfind.png')
    ok(not errs, 'no page errors %s' % errs); br.close()
print('ALL OK' if not fail else '%d FAILED' % fail)
