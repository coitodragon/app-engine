"""Cases bookmark on a fake VMA (synthetic cases; real pages never go into the repo).
Run: python3 build.py && python3 tests/test_cases.py [--real LIST.htm]   (needs playwright + chromium)
--real: a saved Supply Cases list page is served as the supply list (local check only)."""
import http.server, threading, sys, os, re, urllib.parse, time
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-cases.js'), encoding='utf-8').read()
REAL = open(sys.argv[sys.argv.index('--real') + 1], encoding='cp1252').read().replace('http://vma/vma/', '/vma/') if '--real' in sys.argv else None
HITS = []
def arg(n):
    return open(sys.argv[sys.argv.index(n) + 1], encoding='cp1252', errors='replace').read().replace('http://vma/vma/', '/vma/') if n in sys.argv else None
RSPL, RSPD = arg('--spare-list'), arg('--spare-dets')

SUP = [('V-%d/26' % i, 1000 + i, '2026-%02d-%02d' % (1 + i % 12, 1 + i % 27), ['CLO', 'WFQ', 'WFI', 'WFD'][i % 4]) for i in range(40)]
SPA = [('S-%d/26' % i, 5000 + i, '2026-11-%02d' % (1 + i), ['CLO', 'WFQ'][i % 2]) for i in range(8)]
TITLE = {'CLO': 'Closed', 'WFQ': 'Waiting for Quotations', 'WFI': 'Waiting for Invoice', 'WFD': 'Waiting for Delivery'}

def lst(path, cases, idname):
    rows = ''.join('<tr bgcolor="%s"><td><a href="/vma/%s?vslid=622&amp;reqsnno=%s&amp;%s=%d&amp;supply_date=%s&amp;comment=%s&amp;action=dets">%s</a></td><td>%s</td><td title="%s">%s</td><td>- TEST CHANDLER %d<br></td><td>&nbsp;PORT %d/STORES</td></tr>'
                   % ('white' if st == 'CLO' else '#fe9c00', path, urllib.parse.quote(no, safe=''), idname, cid, d, 'Need+urgent' if cid % 7 == 0 else '', no, d, TITLE[st], st, cid, cid)
                   for no, cid, d, st in cases)
    return '<html><body><table><tr><td>Reqsn No</td><td>Date</td><td>Status</td><td>Chandler</td><td>Port/Date</td></tr>%s</table></body></html>' % rows

def dets(cid, expanded):
    items = [('Deck Stores', ['GASKET RUBBER %d MM' % cid, 'PAINT BRUSH']), ('Engine Spares', ['FILTER ELEMENT P/N %d' % (cid * 3)])]
    h = '<table><tr><td>Reqsn No</td><td>X</td></tr><tr><td>Priority</td><td>NORMAL</td></tr></table>'
    h += '<a href="#"><img src="expandall.gif">Expand All</a><table><tr><td>Category</td><td>No</td><td>Item</td><td>Qty obd</td><td>Qty req</td></tr>'
    for cat, its in items:
        h += '<tr><td colspan="5">%s (%d items)</td></tr>' % (cat, len(its))
        if expanded:
            for n, it in enumerate(its):
                h += '<tr><td></td><td>%d</td><td>%s</td><td>0</td><td>%d</td></tr>' % (n + 1, it, n + 2)
    h += '</table><input type="button" value="Delete">'
    return '<html><body>%s</body></html>' % h

class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = urllib.parse.parse_qs(u.query)
        HITS.append(self.path)
        a = q.get('action', [''])[0]
        if u.path == '/vma/suppl/supcadmin' and a == 'view':
            body = REAL if REAL else lst('suppl/supcadmin', SUP, 'supcid')
        elif u.path == '/vma/spcs/scadmin' and a == 'view':
            body = RSPL if RSPL else lst('spcs/scadmin', SPA, 'spcid')
        elif a == 'dets' and RSPD and u.path == '/vma/spcs/scadmin':
            body = RSPD
        elif a == 'dets':
            cid = int((q.get('supcid') or q.get('scid') or q.get('spcid'))[0])
            body = dets(cid, q.get('expandall') == ['yes'])
        elif u.path == '/vma/index':
            body = '<html><body>VMA</body></html>'
        else:
            self.send_response(404); self.end_headers(); return
        b = body.encode('cp1252', 'replace'); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=windows-1252'); self.end_headers(); self.wfile.write(b)

srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
BASE = 'http://vma:%d' % srv.server_address[1]
ok = True
def check(c, msg):
    global ok
    print(('PASS ' if c else 'FAIL ') + msg); ok &= bool(c)

with sync_playwright() as p:
    b = p.chromium.launch(executable_path='/usr/bin/google-chrome', args=['--host-resolver-rules=MAP vma 127.0.0.1'])
    pg = b.new_page(viewport={'width': 1280, 'height': 800})
    errs = []; pg.on('pageerror', lambda e: errs.append(str(e)))
    pg.goto(BASE + '/vma/suppl/supcadmin?action=view&vslid=622')
    n0 = len(HITS)
    pg.evaluate(CODE)
    pg.wait_for_function("document.querySelector('#csx .st') && /Копии кейсов на этом ПК нет/.test(document.querySelector('#csx .st').textContent)", timeout=20000)
    time.sleep(1)
    first = [h for h in HITS[n0:] if 'favicon' not in h]
    check(not first, 'first open reads nothing from VMA by itself %s' % HITS[n0:])
    pg.click('#csx [data-a="upd"]')
    pg.wait_for_function("document.querySelector('#csx .st') && /Кейсов:/.test(document.querySelector('#csx .st').textContent)", timeout=600000)
    st = pg.inner_text('#csx .st'); print(st)
    nsup = len(re.findall(r'action=dets', REAL)) if REAL else len(SUP)
    nspa = len(set(re.findall(r'scid=(\d+)', RSPL))) if RSPL else len(SPA)
    check(('Кейсов: %d' % (nsup + nspa)) in st, 'all cases listed (supply %d + spare %d)' % (nsup, nspa))
    if not REAL:
        pg.fill('#csx input.q', 'gasket 1013'); time.sleep(.4)
        t = pg.inner_text('#csx .bd')
        check('V-13/26' in t and 'GASKET RUBBER 1013 MM' in t and t.count('Supply ·') == 1, 'item inside a case is found')
        pg.fill('#csx input.q', 'filter 15003'); time.sleep(.4)
        check('S-1/26' in pg.inner_text('#csx .bd'), 'spare case item found')
        pg.click('#csx [data-st="open"]'); pg.fill('#csx input.q', 'gasket'); time.sleep(.4)
        t = pg.inner_text('#csx .bd'); check('CLO ·' not in t and 'WFQ' in t, 'open filter hides closed')
        pg.click('#csx .h[data-k="supply:1001"]'); time.sleep(.3)
        check('PAINT BRUSH' in pg.inner_text('#csx .bd'), 'click on case shows all its lines')
        bad = [h for h in HITS if re.search(r'action=(?!view|dets)', h)]
        check(not bad, 'only view/dets requests (%d requests)' % len(HITS))
        n1 = len(HITS)
        pg.keyboard.press('Escape'); pg.keyboard.press('Escape')
        check(pg.query_selector('#csx') is None, 'Esc closes')
        pg.evaluate(CODE)
        pg.wait_for_function("document.querySelector('#csx .st') && /Кейсов:/.test(document.querySelector('#csx .st').textContent)", timeout=60000)
        time.sleep(1)
        check(len(HITS) == n1, 'second open: no request at all (%d)' % (len(HITS) - n1))
        check('копия от' in pg.inner_text('#csx .st'), 'copy date shown')
        reread = [h for h in HITS[n1:] if 'action=dets' in h]
        nopen = sum(1 for c in SUP + SPA if c[3] != 'CLO')
        check(len(reread) == 0, 'second open uses cache: %d detail reads' % len(reread))
    elif RSPL:
        pg.fill('#csx input.q', 'flow switch'); time.sleep(.6)
        t = pg.inner_text('#csx .bd'); print(t[:900])
        check('FLOW SWITCH BFS30' in t and 'ES-' in t, 'spare item line found')
        pg.click('#csx [data-src="supply"]'); pg.fill('#csx input.q', 'MBC5100'); time.sleep(.6)
        t = pg.inner_text('#csx .bd'); print(t[:500]); check('ES-233/26' in t and 'Waiting for Quotations' in t, 'spare list: status + comment')
    else:
        pg.fill('#csx input.q', 'huelva'); time.sleep(.4)
        print(pg.inner_text('#csx .bd')[:600])
    pg.screenshot(path='/tmp/cases.png')
    check(not errs, 'no page errors %s' % errs)
    b.close()
print('ALL OK' if ok else 'SOME FAILED'); sys.exit(0 if ok else 1)
