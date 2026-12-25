"""Order bookmark on a fake VMA. Supply case pages are synthetic here; with --real <dir> the saved real pages are used
(dir with "SUPPLIES Cases Mgmt.htm", "SUPPLIES Case1s Mgmt.htm", "INQUEUE SUPPLYCASES update buttonMessages System Admin.htm"; not in the repo).
Run: python3 build.py && python3 tests/test_order.py [--real DIR]"""
import http.server, threading, os, sys, urllib.parse, html
from playwright.sync_api import sync_playwright
HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-order.js'), encoding='utf-8').read()
REAL = sys.argv[sys.argv.index('--real') + 1] if '--real' in sys.argv else None

def case_page(no, date, cats, status='Closed'):
    body = ''
    for catid, name, rows in cats:
        body += '<tbody><tr><td colspan="6"><a><img></a><b>%s</b> (%d items)</td></tr></tbody><tbody id="TB%s">' % (name, len(rows), catid)
        for i, (item, obd, rq, sc, com) in enumerate(rows, 1):
            body += '<tr><td>&nbsp;</td><td>%d</td><td>%s%s</td><td>%s</td><td>%s</td>%s</tr>' % (
                i, html.escape(item), ('<br><i>Comment: %s</i>' % com) if com else '', obd, rq, ('<td>%s</td>' % sc) if sc is not None else '')
        body += '</tbody>'
    return '<html><body>Current Status: %s Reqsn No %s Priority NORMAL Date %s<table id="itemstable">%s</table></body></html>' % (status, no, date, body)
SYN = {
 '101': case_page('V-10/26', '2026-03-12', [('9', 'Stationary', [(', /BALL PEN BLUE, PCS', '10.0', '120.0', '100.0', ''), ('630201, 63 - Stationery/A4 COPY PAPER 80G, REAM', '5.0', '60.0', '60.0', '')]),
                                            ('20', 'Safety', [(', /COVERALL FR SIZE L, PCS', '2.0', '12.0', '10.0', '')])]),
 '102': case_page('V-60/26', '2026-09-02', [('9', 'Stationary', [(', /BALL PEN BLUE, PCS', '20.0', '100.0', '80.0', ''), (', /HIGHLIGHTER YELLOW, PCS', '0.0', '24.0', '0.0', '')])]),
 '103': case_page('V-99/22', '2022-01-10', [('9', 'Stationary', [(', /OLD FAX PAPER, ROLL', '0.0', '10.0', '10.0', '')])]),
}
TARGET_SYN = '''<html><body>IN QUEUE: Supply Cases of vessel CLEAN PLANET <form name="bigform1" action="inqsupcadmin" method="GET"><input type="hidden" name="vslid" value="622">
<input name="reqsnno" value="V-111/26"><input type="submit" value="Update Case Details"></form>
<script>function addit(){ajax_form.setVar("supcid", -779);ajax_form.setVar("xid", 416154);ajax_form.requestFile = "../supplies/inqadditem.jsp";}</script>
<div id="olditems"><table id="itemstable"><tbody><tr><td colspan="6"><b>Stationary</b> (1 items)</td></tr></tbody><tbody id="TB9" style="display:none">
<tr id="TR-1"><td>&nbsp;</td><td>1</td><td><a>, /A4 COPY PAPER 80G, REAM</a><div><i>Comment: <span>2/O</span></i></div><div></div></td><td><div>0.0</div></td><td><div>24.0</div></td><td></td></tr></tbody></table></div>
<form id="itemform" method="POST"><select id="item_catid" name="item_catid"><option value="9">Stationary</option><option value="20">Safety</option><option value="23">Anti-Piracy</option></select></form></body></html>'''
CATALOG = [('5001', 'BALL PEN BLUE', 'PCS'), ('5002', 'BALL PEN BLACK', 'PCS'), ('5003', '63 - Stationery/A4 COPY PAPER 80G', 'REAM'), ('5004', 'COVERALL FR SIZE L', 'PCS'),
           ('5005', 'HIGHLIGHTER YELLOW', 'PCS'), ('5006', 'HAND SANITIZER 100ML', 'PC'), ('5007', 'EYE WASH 330ML', 'BTL'), ('5008', 'POUCH FILM A-4 20,S/PKT', 'PKT'), ('5009', 'SCISSORS PAPER 155MM', 'PRS'), ('5010', 'MARGARINE 400G', 'PCS'), ('5011', ', STATIONARY OTHER/PILOT PEN, V5, BLACK', 'PC'), ('5012', '510166, 51 - Brushes/BRUSH RADIATOR ANGLE 40MM', 'PCS')]
LOG, POSTS, ADDED = [], [], []
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, b):
        e = b.encode('latin1', 'replace') if isinstance(b, str) else b
        self.send_response(200); self.send_header('Content-Type', 'text/html; charset=ISO-8859-1'); self.end_headers(); self.wfile.write(e)
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}; LOG.append((u.path, q))
        if u.path == '/vma/suppl/supcadmin' and q.get('action') == 'view':
            rows = ''.join('<tr><td>%d</td><td><a href="supcadmin?action=dets&vslid=622&supcid=%s">%s</a></td><td title="%s">X</td><td>%s</td></tr>' % (i, k, no, st, d)
                           for i, (k, no, st, d) in enumerate([('101', 'V-10/26', 'Closed', '2026-03-12'), ('102', 'V-60/26', 'Closed' if REAL else 'Waiting for Delivery', '2026-09-02'), ('103', 'V-99/22', 'Closed', '2022-01-10')], 1))
            return self.send('<html><body><table>%s</table></body></html>' % rows)
        if u.path == '/vma/suppl/supcadmin' and q.get('action') == 'dets':
            k = q['supcid']
            if REAL: return self.send(open(os.path.join(REAL, {'101': 'SUPPLIES Cases Mgmt.htm', '102': 'SUPPLIES Case1s Mgmt.htm'}.get(k, 'SUPPLIES Cases Mgmt.htm')), 'rb').read())
            return self.send(SYN[k])
        if u.path == '/vma/suppl/inqsupcadmin':
            if REAL: return self.send(open(os.path.join(REAL, 'INQUEUE SUPPLYCASES update buttonMessages System Admin.htm'), 'rb').read())
            return self.send(TARGET_SYN)
        if u.path == '/vma/supplies/ajax-list-items.jsp':
            L = q.get('letters', '').upper()
            hits = [c for c in CATALOG if all(w in c[1] for w in L.split())]
            return self.send(''.join('%s####-1####%s####%s||||' % c for c in hits) + 'more...')
        if u.path == '/vma/supplies/inqgetNewNoForCat.jsp': return self.send('\n  7 \n')
        self.send_response(404); self.end_headers()
    def do_POST(self):
        u = urllib.parse.urlparse(self.path); n = int(self.headers.get('Content-Length', 0))
        b = {k: v[0] for k, v in urllib.parse.parse_qs(self.rfile.read(n).decode(), keep_blank_values=True).items()}
        LOG.append(('POST ' + u.path, b))
        if u.path != '/vma/supplies/inqadditem.jsp': self.send_response(403); self.end_headers(); return
        POSTS.append(b); it = next(c for c in CATALOG if c[0] == b['itemid'])
        ADDED.append((b['catid'], '%s, %s' % (it[1] if it[1].startswith(',') or it[1][:6].isdigit() else ', /' + it[1], it[2]), b['qty_req']))
        body = ''.join('<tbody><tr><td colspan="6"><b>C</b> (1 items)</td></tr></tbody><tbody id="TB%s"><tr><td>&nbsp;</td><td>1</td><td><a>%s</a></td><td><div>0.0</div></td><td><div>%s</div></td><td></td></tr></tbody>' % (c, html.escape(i), qq) for c, i, qq in ADDED)
        self.send('<table id="itemstable">%s</table>' % body)
srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
B = 'http://127.0.0.1:%d' % srv.server_address[1]
fail = 0
def ok(c, w):
    global fail; print('OK  ' if c else 'FAIL', w); fail += not c
ORDER_SYN = '''Вот заказ:
```
ЗАКАЗ v1
9 | BALL PEN BLUE, PCS | 60 |
9 | A4 COPY PAPER 80G, REAM | 30 |
9 | HIGHLIGHTER YELLOW, PCS | 6 | low use
9 | SCISSORS PAPER 185MM, PRS | 2 |
9 | PILOT PEN, V5, BLACK, PC | 6 |
Safety | 510166 BRUSH RADIATOR ANGLE, PCS | 12 |
9 | POUCH FILM A-4 20,S/PKT, PKT | 2 |
9 | НОВОЕ: LABEL PRINTER TAPE 12MM, PCS | 4 |
```'''
ORDER_REAL = '''ЗАКАЗ v1
23 | HAND SANITIZER 100ML, PC | 20 | with expiry date
7 | EYE WASH 330ML, BTL | 10 |
'''
with sync_playwright() as p:
    br = p.chromium.launch(); pg = br.new_page(viewport={'width': 1400, 'height': 900}); errs = []
    pg.on('pageerror', lambda e: None if 'sack' in str(e) else errs.append(str(e))); pg.on('dialog', lambda d: d.accept())
    pg.goto(B + '/vma/suppl/inqsupcadmin?action=update&vslid=622&supcid=-779&xid=416154&gao=INSERT')
    pg.evaluate(CODE)
    pg.wait_for_function("()=>{var h=document.querySelector('#wor .hd');return h&&/supply cases/.test(h.innerText)&&!/читаю/.test(h.innerText)&&document.querySelector('#wor [data-base]')&&/##/.test(document.querySelector('#wor [data-base]').value)}", timeout=60000)
    hd = pg.inner_text('#wor .hd'); base = pg.input_value('#wor [data-base]')
    print(hd.split('\n')[1] if '\n' in hd else hd)
    if REAL:
        ok('2 supply cases' in hd or 'supply cases' in hd, 'real cases read')
        ok('HAND SANITIZER 100ML, PC' in base and 'ЗАКАЗ v1' in base, 'real lines in base')
        n = pg.evaluate("()=>{return 0}")
    else:
        ok('2 supply cases · 5 строк' in hd, 'cases of the last 2 years read: ' + hd)
        ok('BALL PEN BLUE, PCS | - | 2 | 220 → 180' in base, 'item aggregated over cases')
        ok('офис давал 0: 1' in base, 'zero sanction noted')
        ok('OLD FAX PAPER' not in base, 'older than 2 years left out')
        ok('## Stationary (catid 9)' in base and 'ЗАКАЗ v1' in base, 'categories and answer format')
    pg.click('#wor [data-cat="9"]') if not REAL else None
    pg.fill('#wor [data-paste]', ORDER_REAL if REAL else ORDER_SYN); pg.click('#wor [data-a=check]')
    pg.wait_for_function("()=>document.querySelector('#wor table')&&!document.querySelector('#wor tr.s-look')", timeout=20000)
    t = pg.inner_text('#wor table'); print(t)
    if not REAL:
        ok('в этом кейсе уже 24' in t, 'paper already in the case shown')
        ok('Нет в каталоге · 1' in t, 'new item not in catalog flagged')
        ok('уже заказано: 24 в V-60/26 (Waiting for Delivery)' in t and 'уже заказано: 80 в V-60/26' in t, 'highlighter and pen still coming in an open case')
        ok('Сверить позицию' in t and pg.evaluate("()=>document.querySelector('#wor [data-pick]') && [...document.querySelectorAll('#wor tr.s-check [data-pick]')].every(s=>s.value==='')"), 'scissors 185 vs 155 not picked by itself')
        ok(pg.evaluate("()=>document.querySelectorAll('#wor [data-on]:checked').length") == 3, 'only exact and not ordered yet: pouch and Pilot V5 (group in catalog name) ticked')
        pg.set_viewport_size({'width': 1400, 'height': 420}); pg.wait_for_timeout(200)
        pg.evaluate("()=>{var w=document.querySelector('#wor .tw');w.scrollTop=w.scrollHeight;}")
        y0=pg.evaluate("()=>document.querySelector('#wor .tw').scrollTop")
        pg.evaluate("()=>{var c=[...document.querySelectorAll('#wor [data-on]')].filter(x=>!x.disabled).pop();c.click();}")
        y=pg.evaluate("()=>document.querySelector('#wor .tw').scrollTop")
        pg.evaluate("()=>{var c=[...document.querySelectorAll('#wor [data-on]')].filter(x=>!x.disabled).pop();c.click();}")
        pg.set_viewport_size({'width': 1400, 'height': 900})
        ok(y0 > 0 and abs(y - y0) < 5, 'ticking keeps the place in the list (%d → %d)' % (y0, y))
        y=1
    if not REAL:
        n0 = pg.evaluate("()=>document.querySelectorAll('#wor [data-on]').length")
        pg.click('#wor [data-a=back]'); pg.fill('#wor [data-paste]', ORDER_SYN.split('ЗАКАЗ v1')[1]); pg.click('#wor [data-a=check]')
        pg.wait_for_function("()=>document.querySelector('#wor table')&&!document.querySelector('#wor tr.s-look')", timeout=20000)
        ok(pg.evaluate("()=>document.querySelectorAll('#wor [data-on]').length") == n0, 'lines read without the «ЗАКАЗ v1» line too')
    pg.click('#wor [data-a=write]')
    pg.wait_for_function("()=>!/Пишу/.test(document.querySelector('#wor [data-a=write]').innerText)", timeout=20000)
    t2 = pg.inner_text('#wor table')
    want = 1 if REAL else 3
    ok(len(POSTS) == want and t2.count('✓ добавлено') == want, 'lines written and checked: %d %s' % (len(POSTS), t2.count('✓')))
    ok(all(b['supcid'] == '-779' and b['xid'] == '416154' for b in POSTS), 'written to the case of this tab')
    if not REAL:
        ok({b['itemid'] for b in POSTS} == {'5008', '5011', '5012'} and {b['qty_req'] for b in POSTS} == {'2', '6', '12'} and any(b['itemid'] == '5012' and b['catid'] == '20' for b in POSTS) and POSTS[0]['no'] == '7', 'catalog ids, qty and line number')
    else:
        ok('в этом кейсе уже 20' in t and POSTS[0]['itemid'] == '5006' and POSTS[0]['catid'] == '23', 'eye wash already in the case skipped; sanitizer with its catalog id and category')
    bad = [x for x in LOG if any(k in x[0] for k in ('sendsupc', 'inqrmitem', 'inqupditem')) or (x[0].startswith('POST') and 'inqadditem' not in x[0]) or (isinstance(x[1], dict) and x[1].get('action') in ('doupdate', 'delete', 'add', 'update') and 'supcadmin' == x[0].split('/')[-1])]
    ok(not bad, 'nothing else written: %s' % bad[:3])
    pg.click('#wor [data-a=write]', timeout=2000) if pg.evaluate("()=>!document.querySelector('#wor [data-a=write]').disabled") else None
    ok(len(POSTS) == want, 'second press does not add the same lines again')
    ok(not errs, 'no page errors %s' % errs)
    pg.screenshot(path='/tmp/order_%s.png' % ('real' if REAL else 'syn')); br.close()
print('ALL OK' if not fail else '%d FAILED' % fail)
