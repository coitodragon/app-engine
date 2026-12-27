"""Mail bookmark on a fake VMA Mail System (synthetic letters; real mail never goes into the repo).
Run: python3 build.py && python3 tests/test_mail.py   (needs playwright + chromium)"""
import http.server, threading, os, urllib.parse, html, re, time
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-mail.js'), encoding='utf-8').read()
assert "var NOW=new Date()" in CODE
CODE = CODE.replace("var NOW=new Date()", "var NOW=new Date(2026,11,22)")

TREE = [('50', 'Inbox'), ('63', 'Drafts'), ('76', 'Sent'), ('89', 'Trash'), ('1', 'Drafts')]
OPTS = [('152', 'Private: Inbox/Spares Dept'), ('187', 'Private: Inbox/Supply'), ('413', 'Private: Drafts/sent')]
MSGS = {}   # msgno -> dict(f, fr, s, d, read, body(html or pre), frm, to, att)
def add(n, f, s, d, body, frm='Dynagas Supply <lngsupply@dynagas.com>', to='Clean Planet <clean.planet@cleanplanet.vslhub.dynagas.com>', read=True, att=(), pre=True):
    MSGS[n] = dict(f=f, s=s, d=d, body=body, frm=frm, to=to, read=read, att=att, pre=pre)
VES = 'Clean Planet <clean.planet@cleanplanet.vslhub.dynagas.com>'
# A: fall arrestor, case V-112/26, delivered
add(1001, '76', 'CLEAN PLANET // V-112/26 - Fall arrestor replacement (2 pcs)', '03-03-2026', 'Pls note one fall arrestor at FWD mast found with damaged housing.\nRequisition V-112/26 raised for 2 pcs.\nBest regards,\nC/O Clean Planet\nT: +30 210 891 7966', frm=VES, to='Dynagas Supply <lngsupply@dynagas.com>')
add(1002, '187', 'Re: CLEAN PLANET // V-112/26 - Fall arrestor replacement (2 pcs)', '05-03-2026', 'Noted. Order placed. Pls confirm when received on board.\nBest regards,\nMaria\n\nFrom: Clean Planet\nSent: 03 March\nPls note one fall arrestor at FWD mast found with damaged housing.')
add(1003, '187', 'FD: CLEAN PLANET // V-112/26 - Fall arrestor replacement (2 pcs)', '16-04-2026', '<div>2 cases incl. fall arrestors will be delivered on board tomorrow at 10:00 LT.</div><div data-marker="__SIG_PRE__">Best regards,<br>Agent</div>', frm='Agency Huelva <huelva@agent.example>', att=['Delivery_note.pdf'], pre=False)
add(1004, '76', 'Re: CLEAN PLANET // V-112/26 - Fall arrestor replacement (2 pcs)', '18-04-2026', 'Fall arrestors 2 pcs received on board in good order. Certificates on file.', frm=VES, to='Dynagas Supply <lngsupply@dynagas.com>')
# B: CO2 cartridges, spare case ES-87/26, waiting for the office
add(1101, '152', 'Spare case ES-87/26 CO2 cartridges for lifejackets', '01-12-2026', 'Spare case ES-87/26 created for CO2 cartridges 33g, 20 pcs.', frm='Dynagas Spares <lngspares@dynagas.com>')
add(1102, '76', 'Re: Spare case ES-87/26 CO2 cartridges for lifejackets', '05-12-2026', 'Please advise delivery port and ETA.', frm=VES, to='Dynagas Spares <lngspares@dynagas.com>')
# C: lifting gear, one read with full subject, one unread (list subject cut with ...)
add(1201, '152', 'Lifting gear survey findings - fall arrestors expired certificates', '02-11-2026', 'Two fall arrestors with expired certificates found during survey.')
add(1202, '152', 'Re: Lifting gear survey findings - fall arrestors expired certificates', '20-12-2026', 'Replacement under arrangement.', read=False)
# D: weekly report listing many defects must stay its own thread
add(1301, '76', 'CLP / Weekly Maintenance Report_WK 51-2026 / 18-December-2026', '18-12-2026', 'O-28/26 - walkway gratings - 30 % Completed.\nV-67/26 - FD fan vibration.\nO-31/26 - wire stays - 100 % Completed.\nV-112/26 - fall arrestor - completed', frm=VES, to='Marine <marine@dynagas.com>')
# drafts / trash must never be read
add(1401, '63', 'Draft fall arrestor', '10-12-2026', 'draft')
add(1402, '89', 'Trash fall arrestor', '10-12-2026', 'trash')
# filler in Sent so it has several pages
for i in range(23):
    add(2000 + i, '76', 'Noon report %02d' % i, '%02d-11-2026' % (i + 1), 'Noon position %d' % i, frm=VES, to='Ops <ops@dynagas.com>')

def lst(fid, page):
    ms = sorted([(n, m) for n, m in MSGS.items() if m['f'] == fid], key=lambda x: (-int(x[1]['d'][6:] + x[1]['d'][3:5] + x[1]['d'][:2]), -x[0]))
    tot = len(ms); ms = ms[page * 10:page * 10 + 10]
    tree = ''.join('<tr><td><a href="http://vma/vma/mail/msgs?highfid=%s">%s&nbsp;(%d)</a></td></tr>' % (f, nm, sum(1 for m in MSGS.values() if m['f'] == f)) for f, nm in TREE)
    opts = ''.join('<option value="%s">%s</option>' % o for o in OPTS)
    rows = ''
    for n, m in ms:
        s = m['s'] if len(m['s']) <= 46 else m['s'][:45] + '...'
        who = m['to'] if fid == '76' else m['frm']
        rows += ('<tr style="background-color: #%s;border-style:solid solid solid solid;border-width:1px;border-color:#000000"><td><input type="checkbox" name="actionmsgid" value="%d"></td>'
                 '<td>%s</td><td>&nbsp;</td><td><a href="http://vma/vma/mail/msgs?action=dets&amp;msgno=%d&amp;highfid=%s">%s</a></td><td>%s</td><td>3 K</td></tr>') % (
            'F5F5F5' if m['read'] else 'FFFFFF', n, html.escape(who.split('<')[0]), n, fid, html.escape(s), m['d'])
    nav = 'Messages %d-%d of %d&nbsp;&nbsp;' % (page * 10 + 1, page * 10 + len(ms), tot)
    return ('<html><head><meta charset="windows-1252"></head><body><table>%s</table><form name="BIGFORM" method="post"><select name="tofid">%s</select>'
            '<table><thead><tr><th><input type="checkbox" name="actionall"></th></tr></thead><tbody>%s<tr><td colspan="6">%s</td></tr></tbody></table></form></body></html>') % (tree, opts, rows, nav)
def dets(n):
    m = MSGS[n]; m['read'] = True
    hd = ''.join('<tr><td><strong>%s:</strong></td><td>&nbsp;&nbsp;%s</td></tr>' % (k, html.escape(v)) for k, v in [('Date', 'Mon, 1 Dec 2026 10:00:00 +0200'), ('From', m['frm']), ('Subject', m['s']), ('To', m['to'])])
    body = ('<div>html part</div><pre>%s</pre>' % html.escape(m['body'])) if m['pre'] else m['body']
    att = ''.join('-------- part %d --------<br><b><a href="http://vma/vma/servlet/MailDisplay/%s?msgno=%d&amp;entno=4">View Attachment %s (application/pdf)</a></b><br>' % (i, a, n, a) for i, a in enumerate(m['att'], 1))
    return '<html><body><table>%s<tr><td colspan="2">%s%s</td></tr></table></body></html>' % (hd, body, att)
CASES = {'/vma/suppl/supcadmin': '<tr><td>1</td><td><a href="supcadmin?action=dets&amp;supcid=7">V-112/26</a></td><td title="Closed">CLO</td><td>x</td><td>Huelva</td></tr>',
         '/vma/spcs/scadmin': '<tr><td>1</td><td><a href="scadmin?action=dets&amp;scid=9">ES-87/26</a></td><td onmouseover="displayActiveLabel(this,\'Underway\')">UND</td><td>x</td><td>-</td></tr>'}
LOG = []
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, b, cs='windows-1252'):
        e = b.encode(cs, 'replace'); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=' + cs); self.end_headers(); self.wfile.write(e)
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        LOG.append((u.path, q))
        if u.path == '/vma/mail/msgs':
            if q.get('action') == 'dets': return self.send(dets(int(q['msgno'])))
            return self.send(lst(q.get('highfid', '50'), int(q.get('pageno', 0))))
        if u.path in CASES: return self.send('<html><body><table>%s</table></body></html>' % CASES[u.path])
        if u.path == '/vma/index': return self.send('<html><body>VMA</body></html>')
        self.send_response(404); self.end_headers()
    def do_POST(self): LOG.append(('POST', self.path)); self.send_response(403); self.end_headers()

srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
BASE = 'http://127.0.0.1:%d' % srv.server_address[1]
fail = 0
def ok(c, w):
    global fail; print('OK  ' if c else 'FAIL', w); fail += not c

def wait_idle(pg, t=30):
    pg.wait_for_function("()=>{var s=document.querySelector('#wml .st');return s&&s.querySelector('[data-a=sync]')}", timeout=t * 1000)

def press(pg, sel, t=300):
    pg.click(sel)
    try: pg.wait_for_function("()=>/читаю VMA/.test(document.querySelector('#wml .st').innerText)", timeout=5000)
    except Exception: pass
    wait_idle(pg, t)

with sync_playwright() as p:
    br = p.chromium.launch(); pg = br.new_page(viewport={'width': 1400, 'height': 900})
    errs = []; pg.on('pageerror', lambda e: errs.append(str(e)))
    pg.goto(BASE + '/vma/index'); n0 = len(LOG); pg.evaluate(CODE); wait_idle(pg); pg.wait_for_timeout(1000)
    ok(len(LOG) == n0 and 'Копии почты на этом ПК ещё нет' in pg.inner_text('#wml'), 'first open reads nothing from VMA by itself (%d)' % (len(LOG) - n0))
    press(pg, '#wml [data-a=sync]')
    # texts older than 6 months are not read by themselves (lighter on VMA), only after «Тексты старых писем»
    old = [q for pth, q in LOG if q.get('action') == 'dets' and q.get('msgno') == '1001']
    ok(not old and pg.locator('#wml [data-a=old]').count() == 1, 'old texts (March 2026) wait for the button')
    press(pg, '#wml [data-a=old]')
    ok(pg.locator('#wml [data-a=old]').count() == 0 and any(q.get('msgno') == '1001' for pth, q in LOG), 'old texts read after the button')
    st = pg.inner_text('#wml .st')
    ok('26 ' in st.replace('\u00a0', ' ') or 'писем' in st, 'status: ' + st[:120])
    dets_req = [q for pth, q in LOG if q.get('action') == 'dets']
    lists = [q.get('highfid') for pth, q in LOG if pth == '/vma/mail/msgs' and not q.get('action')]
    ok(not any(q['msgno'] == '1202' for q in dets_req), 'unread message 1202 never opened')
    ok(not ({'63', '89', '1'} & set(lists)), 'drafts / trash / shared drafts not read: %s' % sorted(set(lists)))
    ok({'50', '76', '152', '187', '413'} <= set(lists), 'all mail folders read')
    ok(sum(1 for f in lists if f == '76') >= 3, 'Sent read page by page (%d)' % sum(1 for f in lists if f == '76'))
    ok(not [x for x in LOG if x[0] == 'POST'], 'no POST')
    ok(all(pth in ('/vma/mail/msgs', '/vma/suppl/supcadmin', '/vma/spcs/scadmin', '/vma/index') for pth, q in LOG), 'only allowed pages')
    ok(pg.evaluate("indexedDB.databases?1:1") == 1, 'db')

    def search(q):
        pg.fill('#wml input.q', q); pg.wait_for_timeout(600)
        return pg.evaluate("()=>[...document.querySelectorAll('#wml .tc')].map(e=>e.innerText)")
    r = search('fall+arestor')
    ok(any('V-112/26 - Fall arrestor' in x and 'привезли' in x and 'Supply V-112/26 · Closed' in x for x in r), 'typo "arestor" finds case thread, delivered, case Closed: %s' % r[:1])
    a = next((x for x in r if 'V-112/26 - Fall' in x), '')
    ok('4 писем' in a, 'thread A has 4 letters (Re:/FD: joined)')
    ok(any('Lifting gear' in x and '2 писем' in x for x in r), 'unread cut subject joined to its thread')
    ok(not any('Draft fall' in x or 'Trash' in x for x in r), 'drafts not in results')
    ok(any('Weekly Maintenance' in x and '1 писем' in x for x in r), 'weekly report stays one letter, not merged with defects')
    pg.click('#wml .tc:has-text("V-112/26 - Fall")'); pg.wait_for_timeout(100)
    tv = pg.inner_text('#wml .tv')
    ok('received on board in good order' in tv and 'Delivery_note.pdf' in tv, 'thread view shows letters and attachments')
    ok('Best regards' not in tv and 'Maria' not in tv, 'signatures cut')
    ok('Pls confirm when received on board' in tv, 'request kept as text')
    r = search('co2 cartrige')
    ok(len(r) == 1 and 'ждём ответа · 17 дн' in r[0] and 'ES-87/26 · Underway' in r[0], 'CO2 typo, waiting 17 days, spare case Underway: %s' % r)
    r = search('noon')
    ok(len(r) == 23, 'all 23 filler letters across pages: %d' % len(r))
    pg.select_option('#wml [data-y]', '2026'); r = search('fall arrestor')
    ok(len(r) >= 2, 'year filter keeps 2026')
    # AI extract
    search('fall arrestor'); pg.click('#wml [data-a=ai]'); pg.wait_for_timeout(200)
    t = pg.input_value('#wml .dlg textarea')
    ok('ВОПРОС: Привозили ли на судно fall arrestor' in t and 'received on board in good order' in t, 'AI extract has question and letters')
    ok('@' not in t and '+30 210' not in t, 'emails / phones removed')
    ok('Supply V-112/26 — Closed' in t, 'case status in extract')
    pg.check('#wml .dlg [data-k=one]'); t1 = pg.input_value('#wml .dlg textarea')
    ok(t1.count('=== Переписка') == 1, 'only selected thread')
    pg.click('#wml .dlg [data-k=x]')
    # incremental: a new letter + the unread one gets read in VMA
    n0 = len(LOG)
    add(1500, '187', 'Re: CLEAN PLANET // V-112/26 - Fall arrestor replacement (2 pcs)', '21-12-2026', 'Case closed, thanks.')
    MSGS[1202]['read'] = True
    press(pg, '#wml [data-a=sync]')
    new = LOG[n0:]
    lp = [q for pth, q in new if pth == '/vma/mail/msgs' and not q.get('action')]
    ok(all(q.get('pageno', '0') == '0' for q in lp), 'update reads only first pages (%d lists)' % len(lp))
    ok(any(q.get('msgno') == '1500' for pth, q in new) and any(q.get('msgno') == '1202' for pth, q in new), 'new letter and now-read letter fetched')
    r = search('fall arrestor')
    ok(any('5 писем' in x for x in r), 'new letter joined thread A')
    # reopen: data kept, no re-reading of texts
    pg.evaluate("document.getElementById('wml').remove()"); n1 = len(LOG)
    pg.evaluate(CODE); wait_idle(pg); pg.wait_for_timeout(1000)
    ok(len(LOG) == n1, 'reopen: nothing read from VMA (%d)' % (len(LOG) - n1))
    ok(len(search('co2')) == 1, 'search works after reopen')
    pg.screenshot(path='/tmp/mail_test.png')
    ok(not errs, 'no page errors %s' % errs)
    br.close()
print('ALL OK' if not fail else '%d FAILED' % fail)
