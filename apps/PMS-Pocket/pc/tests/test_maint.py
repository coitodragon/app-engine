"""Maintenance report bookmark on a fake VMA (synthetic defects / work plans / mail; real pages never go into the repo).
Run: python3 build.py && python3 tests/test_maint.py   (needs playwright + chromium)"""
import http.server, threading, sys, os, urllib.parse, re
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-maint.js'), encoding='utf-8').read()
assert "var NOW=new Date()" in CODE
CODE = CODE.replace("var NOW=new Date()", "var NOW=new Date(2026,11,18)")   # Friday 18.12.2026, week 51
DEFS = [('O-28/26', '101', 'Underway', 'Cosmetic Maintanance', 'Steel grating walkway near port accommodation ladder to be de-rusted and painted',
         [('20%', 'Weather', 'To be carried out in adverse weather conditions.'), ('30%', 'Weather', 'To be carried out in adverse weather conditions.')]),
        ('O-38/26', '102', 'Underway', 'Cosmetic Maintanance', 'Cosmetic maintenance of the davit for No. 4 Emergency Cargo Pump.', [('60%', 'Other areas', 'To be completed January 2027.')]),
        ('V-67/26', '103', 'Pending', 'Deficiency', 'Aux Boiler Forced Draft Fan #2 vibration high', []),
        ('O-31/26', '104', 'Reopen', 'Deficiency', 'Several wire stays corroded, to be replaced', [('100%', 'N/A', 'Completed.')])]
def remarks(desc, blocks):
    b = ['- Progress of Work: %s\n- Reason for Delay or not done as planned: %s\n- Planning of Job: %s\n- Expected Completion: 31.12.2026\n- Extension required: N/A' % x for x in blocks]
    return desc + ('\n++++\n' + '\n==============================\n'.join(b) if b else '')
def list_page():
    rows = ''.join('<tr id="trhed%s"><td><a target="_new" href="http://vma/vma/dfct/dfmgmt?vslid=622&amp;action=update&amp;id=%s">%s</a></td><td>2026-09-30</td><td>Master</td><td>Marine</td><td>%s</td><td>2026-12-31</td><td>%s\n</td><td>%s</td></tr><tr><td colspan="8"><div>comment</div></td></tr>'
                   % (i, i, no, d[:40], st, ty) for no, i, st, ty, d, bl in DEFS)
    return '<html><body><form name="STATFORM" action="dfmgmt"><input type="hidden" name="vslid" value="622"></form><table><tr><th>No</th></tr>%s</table></body></html>' % rows
def defect_page(i):
    no, _, st, ty, d, bl = next(x for x in DEFS if x[1] == i)
    return '<html><body><form id="bigform" action="dfmgmt" method="post"><input name="description" value="%s"><textarea name="remarks">%s</textarea></form></body></html>' % (d, remarks(d, bl).replace('<', '&lt;'))
WPS = {'622x1': '19/12/2026', '622x2': '17/12/2026', '622x3': '15/12/2026', '622x9': '10/12/2026'}   # 10.12 is outside the week
TASKS = [('1.1', ['Galley'], 'Daily galley and accommodation routine tasks'), ('1.2', ['Accommodation'], 'Daily cleaning of accommodation'),
         ('1.3', ['Deck'], 'Painting of emergency cargo pump davit'), ('1.4', ['Deck'], 'Maintenance of port side walkway gratings'),
         ('2.1', ['Engine'], 'Engine Room Daily Routines'), ('1.5', ['Deck', 'Engine'], 'Greasing of mooring winches')]
def forms_page():
    rows = ''.join('<tr><td>View</td><td></td><td>V-%s/001</td><td>%s</td><td>null</td><td>Reviewed/Saved</td><td><a href="javascript:newWindow(\'../servlet/FormBuilder?action=showFBForm&amp;FBReportId=%s&amp;crud=update\');">x</a></td></tr>' % (d.replace('/', ''), d, k) for k, d in WPS.items())
    return '<html><body><table>%s</table></body></html>' % rows
def saf2_page(k):
    ts = TASKS if k != '622x3' else TASKS[2:3]
    if k == '622x9': ts = [('1.9', ['Deck'], 'Old job outside the week')]
    h = ''.join('<input id="wcn_loop%d" value="%s"><textarea id="wtask_loop%d">%s</textarea><select multiple id="wdept_loop%d">%s</select>'
                % (n, cn, n, t, n, ''.join('<option%s>%s</option>' % (' selected' if o in dp else '', o) for o in ['Deck', 'Engine', 'Galley', 'Accommodation'])) for n, (cn, dp, t) in enumerate(ts, 1))
    return '<html><body>%s</body></html>' % h
LAST = open(os.path.join(HERE, 'maint_last_mail.txt'), encoding='utf-8').read()
LOG = {'post': 0, 'df': 0}
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, b):
        e = b.encode(); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.end_headers(); self.wfile.write(e)
    def do_GET(self):
        if '/dfct/dfmgmt' in self.path: LOG['df'] += 1
        u = urllib.parse.urlparse(self.path); q = urllib.parse.parse_qs(u.query)
        if u.path == '/vma/dfct/dfmgmt':
            if q.get('action') == ['update']: return self.send(defect_page(q['id'][0]))
            if 'vslid' not in q: return self.send('<html><body>Select vessel</body></html>')   # live VMA 22.12: no vslid there
            return self.send(list_page())
        if u.path == '/vma/servlet/FormBuilder':
            if q.get('action') == ['showFBForm']: return self.send(saf2_page(q['FBReportId'][0]))
            return self.send(forms_page())
        if u.path == '/vma/index': return self.send('<html><body>VMA</body></html>')
        self.send_response(404); self.end_headers()
    def do_POST(self): LOG['post'] += 1; self.send_response(403); self.end_headers()

srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
fail = 0
def ok(c, w):
    global fail; print('OK  ' if c else 'FAIL', w); fail += not c
with sync_playwright() as pw:
    br = pw.chromium.launch(); pg = br.new_page(viewport={'width': 1500, 'height': 1000}); errs = []; pg.on('pageerror', lambda e: errs.append(str(e)))
    pg.goto('http://127.0.0.1:%d/vma/index' % srv.server_port); pg.evaluate('localStorage.clear()'); pg.add_script_tag(content=CODE)
    msg = lambda: pg.locator('#wmr [data-m]').inner_text()
    pg.wait_for_timeout(1500)
    ok(LOG['df'] == 0 and 'Копии дефектов на этом ПК нет' in pg.inner_text('#wmr'), 'first open reads no defects by itself')
    pg.click('#wmr [data-a=rdef]')
    pg.wait_for_function("/Дефектов:/.test(document.querySelector('#wmr [data-m]').textContent)", timeout=60000)
    ok('Дефектов: 4' in msg() and 'Неделя 51' in msg() and '18/12/2026' in msg(), 'defects read, week 51 / 18.12 | ' + msg())
    pg.click('#wmr [data-a=paste]'); pg.fill('#wmr [data-pastebox]', LAST); pg.click('#wmr [data-a=pasteok]')
    ok('BB 2, CC 2, DD 1' in msg(), 'last mail parsed | ' + msg())
    ok(pg.locator('#wmr [data-h=subj]').input_value() == 'TEST VESSEL / Weekly Maintenance Report_WK 51-2026 / 18-December-2026', 'subject')
    ok(pg.locator('#wmr [data-aa=name]').input_value() == 'Capt. Test / Mr. Super', 'AA from last mail')
    pg.click('#wmr [data-a=lastcc]'); ok(pg.locator('#wmr [data-e=bb]').count() == 2, 'BB from last CC (2)')
    ok('To be continued' not in pg.locator('#wmr [data-e=bb]').first.input_value(), '«- To be continued» dropped in BB')
    pg.click('#wmr [data-tab=def]')
    pg.click('#wmr [data-ddd="O-28/26"]'); dd = pg.locator('#wmr [data-e=dd]').first.input_value()
    ok(dd == 'O-28/26 - Steel grating walkway near port accommodation ladder to be de-rusted and painted. - 30 % Completed. - To be carried out in adverse weather conditions.', 'DD line from the LAST block: ' + dd)
    pg.click('#wmr [data-dbb="O-31/26"]'); ok(pg.locator('#wmr [data-e=bb]').nth(2).input_value().endswith('- Completed.'), '100% → Completed.')
    pg.click('#wmr [data-a=onlydd]'); ok(pg.locator('#wmr .rc .row').count() == 1, '«Только в DD» filter'); pg.click('#wmr [data-a=onlydd]')
    pg.click('#wmr [data-stf=R]'); ok(pg.locator('#wmr .rc .row').count() == 3, 'status filter Reopen off'); pg.click('#wmr [data-stf=R]')
    q = pg.locator('#wmr [data-q]'); q.type('davit pump'); ok(pg.locator('#wmr .rc .row').count() == 1 and 'O-38/26' in pg.locator('#wmr .rc .row').first.inner_text(), 'search «davit pump» → O-38/26')
    q = pg.locator('#wmr [data-q]'); q.fill('adverse weather'); q.dispatch_event('input'); ok(pg.locator('#wmr .rc .row').count() == 1 and 'O-28/26' in pg.locator('#wmr .rc .row').first.inner_text(), 'search finds text inside Remarks')
    q = pg.locator('#wmr [data-q]'); q.fill('zzz'); q.dispatch_event('input'); ok('ничего не найдено' in pg.locator('#wmr .rc').inner_text(), 'nothing found message')
    q = pg.locator('#wmr [data-q]'); q.fill(''); q.dispatch_event('input')
    pg.click('#wmr [data-tab=wp]'); pg.wait_for_function("document.querySelectorAll('#wmr [data-wbb]').length>0", timeout=60000)
    wp = pg.locator('#wmr .rc .row .l1').all_inner_texts()
    ok(len(wp) == 3 and not any('galley' in x.lower() or 'accommodation' in x.lower() or 'Engine Room' in x or 'outside' in x for x in wp), 'work plan: 1.x only, no galley/accommodation, week only: %s' % wp)
    ok(any('Painting of emergency cargo pump davit' in x and '15/12' in x and '17/12' in x for x in wp) and not any('19/12' in x for x in wp), 'same job on 2 days merged with dates; 19.12 (after the report date) not taken')
    pg.locator('#wmr [data-wbb]').first.click(); n_bb = pg.locator('#wmr [data-e=bb]').count()
    pg.locator('#wmr [data-wbb]').first.click(); ok(pg.locator('#wmr [data-e=bb]').count() == n_bb and 'уже есть' in msg(), 'no duplicates')
    pg.click('#wmr [data-add=bb]'); pg.locator('#wmr [data-e=bb]').last.fill('Typed by hand.')
    pg.click('#wmr [data-a=carry]'); cc = pg.locator('#wmr [data-e=cc]').all_input_values() if hasattr(pg.locator('#wmr [data-e=cc]'), 'all_input_values') else [x.input_value() for x in pg.locator('#wmr [data-e=cc]').all()]
    ok(all(x.endswith('- To be continued.') for x in cc) and not any('Completed.' in x and '%' not in x for x in cc), 'carry: unfinished → CC with «- To be continued.» (%d)' % len(cc))
    ok(not any('Typed by hand' in x for x in cc), 'a line without progress is not carried')
    # status block for VMA
    pg.click('#wmr [data-tab=def]'); pg.click('#wmr [data-st="O-38/26"]'); pg.click('#wmr [data-pr="75%"]')
    blk = pg.locator('#wmr [data-blk]').inner_text()
    ok(blk.startswith('==============================\n- Progress of Work: 75%\n- Reason for Delay or not done as planned: Other areas\n- Planning of Job: To be completed January 2027.'), 'status block format')
    pg.click('#wmr [data-a=dclose]')
    # mail text
    pg.click('#wmr [data-a=preview]'); mail = pg.locator('#wmr .dlg pre').inner_text(); pg.click('#wmr [data-a=dclose]')
    ok(mail.startswith('Dear all,\n\nGood day,\n\nPlease find attached weekly maintenance report for your perusal.\n\n\nVessel: TEST VESSEL\nDate: 18/12/2026\nWeek No.: 51\n\nAA. Last Superintendent Visit\n======================\n'), 'mail head as the user\'s format')
    for h in ['BB. Deck works done this Week\n========================\n1. ', 'CC. Deck Works Planned for next Week\n==============================\n1. ', 'DD. Defects Progress\n================\n1. O-28/26', 'REMARKS:\nNil', 'Thank you and Best Regards.\n\nCapt. Test Master']:
        ok(h in mail, 'mail has ' + h.split('\n')[0])
    ok('Typed by hand.' in mail, 'typed item in mail')
    # reopen keeps the draft
    d0 = LOG['df']; pg.evaluate("document.getElementById('wmr').remove()"); pg.add_script_tag(content=CODE)
    pg.wait_for_timeout(1500)
    ok(LOG['df'] == d0 and 'Дефекты VMA · 4' in pg.inner_text('#wmr') and 'копия от' in pg.inner_text('#wmr'), 'reopen: defects from the copy, nothing read (%d)' % (LOG['df'] - d0))
    ok(pg.locator('#wmr [data-e=bb]').count() == n_bb + 1 and pg.locator('#wmr [data-e=dd]').count() == 1, 'draft kept after reopening')
    ok(LOG['post'] == 0, 'nothing written to VMA')
    if errs: print('JS errors', errs); fail += 1
    br.close()
srv.shutdown()
print('FAILED' if fail else 'ALL OK'); sys.exit(1 if fail else 0)
