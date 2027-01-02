"""Work/Rest «Комментарии» (02.01.2027) on a fake VMA: drill table pasted, orange cells → comment lines,
«Проставить отмеченным» writes only the ticked people (check → save → read back), no extra day reads.
Also «Протянуть отмеченным» with Drills adds the table lines of that time. Synthetic crew."""
import http.server, threading, sys, os, re, urllib.parse, json
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-workrest.js'), encoding='utf-8').read()
# synthetic table in the layout Excel puts on the clipboard: merged date cell only on the first row, multi-line cells quoted
TSV = '\r\n'.join(['NOTE: OTHER TIMINGS ARE FOR REFERENCE\t\t\t\t', '\tDATE\tENTRY TO BE MADE IN COMMENTS BOX\tDRILLS\tBRIEFING',
    '\t3-Dec-2026\t1300-1330 SCM\tTopic A\t"Debriefed on 03/12/2026 15:00-15:15\nCrew Member"',
    '\t\t1330-1400 DR\tTopic B\tAll crew',
    '\t24-Dec-2026\t1500-1530 TS\tTopic C\t"Debriefed on 24/12/2026 18:00-18:15\n2/O Garcia Jose"',
    '\t\t1530-1600 TS\tTopic D\t"Debriefed on 24/12/2026 18:15-18:30\n3/O Lopez Mark / 2/O Garcia Jose"',
    '\t\t1600-1630 DR\tTopic E\tAll crew', '\t\t1630-1700 DR\tTopic F\tAll crew',
    '\t28-Dec-2026\t1530-1630 SCM\tTopic G\t"Debriefed on 28/12/2026 17:00-17:15\nCrew Member"']) + '\r\n'

DAY = '20261224'
def H(*spans):
    h = [0] * 48
    for f, t, c in spans:
        for k in range(int(f * 2), int(t * 2)): h[k] = c
    return h
base = [(8, 12, 1), (13, 15, 1)]
CREW = [('C/O', H(*base, (15, 17, 8)), ''),
        ('2/O', H((0, 4, 2), (12, 16, 2), (16, 17, 8), (18, 18.5, 8)), ''),
        ('3/O', H((4, 8, 2), (16, 17.5, 2), (18, 18.5, 8)), 'Holiday OT: none'),
        ('BSN', H(*base, (15, 17, 1)), ''),
        ('AB', H(*base, (15, 17, 8)), '1500-1530 TS\n1530-1600 TS\n1600-1630 DR\n1630-1700 DR'),
        ('OS', H(), ''),
        ('CPTN', H(*base, (15, 17.5, 8)), '')]
NAMES = ['Ivanov Petr', 'Garcia Jose', 'Lopez Mark', 'Smith John', 'Brown Adam', 'Novak Ian', 'Keller Hans']
ST = {}
for i, (r, h, c) in enumerate(CREW): ST[str(30000 + i)] = {'rank': r, 'h': h, 'c': c, 'has': r != 'OS', 'name': NAMES[i]}
READS = [0]; POSTS = []

def crew_page(day):
    rows = ''.join('<tr><td>%s</td><td><a href="http://vma/vma/wrktme/work_entry?marinerid=%s&amp;date_entry=%s">%s</a></td></tr>' % (v['rank'], k, day, v['name']) for k, v in ST.items())
    return '<html><body><form><input name="when" value="%s"></form><table>%s</table></body></html>' % (day, rows)
def day_page(pid, day):
    v = ST[pid] if day == DAY else {'h': H((8, 12, 1), (13, 17, 1)), 'c': '', 'has': True}
    grid = ''.join('<script>workhour[%d]=%d;</script>' % (i, x) for i, x in enumerate(v['h']))
    c = v['c'].replace('&', '&amp;').replace('<', '&lt;')
    return ('<html><body><input type="hidden" id="marinerid" value="%s"><input type="hidden" id="msid" value="1"><input type="hidden" id="vslid" value="622">'
            '<select id="work_type"><option value="s" selected="selected">Sea</option></select><textarea id="comment">%s</textarea>'
            '<script>var workhour=new Array(48);var workTypeSelection = 100\nvar maximumNormalWorkingHours=320;var lowerLimitOfNormalWorkingHours=270;var middleLimitOfNormalWorkingHours=300;</script>%s'
            '<span id="date_entry">%s</span><span id="hasData">%s</span><span id="minimumDateStr">20261101</span><span id="maximumDateStr">20270131</span></body></html>') % (pid, c, grid, day, 'true' if v['has'] else 'false')

class S(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, body):
        b = body.encode('utf-8'); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = urllib.parse.parse_qs(u.query)
        if u.path == '/vma/wrktme/crew_work_entries': self.send(crew_page(q['when'][0]))
        elif u.path == '/vma/wrktme/work_entry': READS[0] += 1; self.send(day_page(q['marinerid'][0], q['date_entry'][0]))
        elif u.path == '/vma/index': self.send('<html><body>VMA</body></html>')
        else: self.send_response(404); self.end_headers()
    def do_POST(self):
        q = urllib.parse.parse_qs(self.rfile.read(int(self.headers['Content-Length'])).decode(), keep_blank_values=True)
        g = {k: v[0] for k, v in q.items()}; POSTS.append((g['action'], g['marinerid']))
        if g['action'] == 'save' and g['date_entry'] == DAY:
            v = ST[g['marinerid']]; v['h'] = [int(x) for x in g['hours'].split(',')]; v['c'] = g['comment'].replace('\n', '\r\n'); v['has'] = True
        self.send('')

srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), S); threading.Thread(target=srv.serve_forever, daemon=True).start()
url = 'http://127.0.0.1:%d/vma/index' % srv.server_port
fail = 0
def check(ok, *m):
    global fail; print('OK  ' if ok else 'FAIL', *m); fail += not ok
wait = "/чел\\./.test(document.querySelector('#wrz [data-m]').textContent)&&!/Читаю/.test(document.querySelector('#wrz [data-m]').textContent)"
with sync_playwright() as pw:
    br = pw.chromium.launch(); pg = br.new_page(viewport={'width': 1440, 'height': 900})
    errs = []; pg.on('pageerror', lambda e: errs.append(str(e)))
    pg.goto(url); pg.evaluate("localStorage.clear()"); pg.add_script_tag(content=CODE)
    pg.wait_for_function(wait, timeout=60000)
    pg.fill('#wrz [data-a=date]', '2026-12-24'); pg.wait_for_timeout(200); pg.wait_for_function(wait, timeout=60000)
    READS[0] = 0
    pg.click('#wrz [data-a=cm]')
    pg.fill('#wrz [data-cmtext]', TSV); pg.click('#wrz [data-a=cmsave]')
    msg = pg.locator('#wrz [data-m]').inner_text()
    check('3 дн. (03.12.2026 – 28.12.2026), записей 7' in msg, 'table pasted:', msg)
    dlg = pg.locator('#wrz .dlg').inner_text()
    check('1600-1630 DR (All crew)' in dlg, 'entries of 24.12 shown')
    tx = {pg.locator('#wrz [data-cp]').nth(i).get_attribute('data-cp'): pg.locator('#wrz [data-cp]').nth(i).input_value() for i in range(pg.locator('#wrz [data-cp]').count())}
    print('    proposals:', json.dumps(tx, ensure_ascii=False))
    check(tx.get('30000') == '1500-1530 TS\n1530-1600 TS\n1600-1630 DR\n1630-1700 DR', 'C/O by schedule')
    check(tx.get('30001') == '1600-1630 DR\n1630-1700 DR\n1800-1830 Debrief', '2/O drills + debrief')
    check(tx.get('30002') == 'Holiday OT: none\n1800-1830 Debrief', '3/O keeps comment, debrief added')
    check('30003' not in tx and re.search(r'1600-1630 DR \(All crew\): нет оранжевого у [^\n]*BSN Smith John', dlg) is not None, 'BSN no orange → warning only')
    check(not pg.locator('#wrz [data-cx="30004"]').is_checked() and 'уже есть' in dlg, 'AB already has it, not ticked')
    check(tx.get('30006') == '1500-1530 TS\n1530-1600 TS\n1600-1630 DR\n1630-1700 DR' and 'вне расписания 1700-1730 — не вписано' in dlg, 'CPTN: extra orange, not in debrief → no Debrief line')
    pg.uncheck('#wrz [data-cx="30006"]')
    check('Проставить отмеченным (3)' in pg.locator('#wrz .dlg').inner_text(), 'three to write')
    pg.screenshot(path=os.path.join(HERE, 'wrcomments.png'))
    pg.click('#wrz [data-a=cmgo]')
    pg.wait_for_function("/Записано и сверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    msg = pg.locator('#wrz [data-m]').inner_text()
    check('3 из 3' in msg, 'written:', msg)
    check(sorted(POSTS) == sorted([(a, i) for i in ('30000', '30001', '30002') for a in ('check', 'save')]), 'posts only for ticked:', POSTS)
    check(READS[0] == 3, 'day pages read = 3 (read-backs only):', READS[0])
    check(ST['30001']['c'] == '1600-1630 DR\r\n1630-1700 DR\r\n1800-1830 Debrief' and ST['30001']['h'] == CREW[1][1], 'VMA got comment, hours unchanged')
    pg.click('#wrz [data-a=dlgclose]')
    # fill + comment from the table: BSN 15:00–16:00 drills
    POSTS.clear()
    pg.check('#wrz [data-ck="30003"]'); pg.click('#wrz [data-c="8"]')
    pg.select_option('#wrz [data-t=from]', '30'); pg.select_option('#wrz [data-t=to]', '32'); pg.click('#wrz [data-a=fill]')
    msg = pg.locator('#wrz [data-m]').inner_text()
    check('1500-1530 TS / 1530-1600 TS' in msg, 'fill adds table lines:', msg)
    pg.click('#wrz [data-a=check]'); pg.wait_for_function("/Проверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ta = pg.locator('#wrz [data-cm="30003"]').input_value()
    check(ta == '1500-1530 TS\n1530-1600 TS', 'check dialog comment:', repr(ta))
    pg.click('#wrz [data-a=write]'); pg.wait_for_function("/Записано и сверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    check(ST['30003']['c'] == '1500-1530 TS\r\n1530-1600 TS' and ST['30003']['h'][30] == 8, 'BSN written with hours + comment')
    # comment column + «Комментарий отмеченным» (typed text), from the day already loaded
    pg.click('#wrz [data-a=dlgclose]'); POSTS.clear(); READS[0] = 0
    check(pg.locator('#wrz [data-rc]').count() == 0, 'comment column hidden by default')
    pg.click('#wrz [data-a=cmcol]')
    check(pg.locator('#wrz [data-rc="30004"]').input_value().startswith('1500-1530 TS'), 'comment column shows what VMA has')
    pg.check('#wrz [data-ck="30000"]'); pg.check('#wrz [data-ck="30004"]')
    pg.uncheck('#wrz [data-ck="30003"]') if pg.locator('#wrz [data-ck="30003"]').is_checked() else None
    pg.fill('#wrz [data-fc]', '1900-1930 Extra TS'); pg.click('#wrz [data-a=cmsel]')
    msg = pg.locator('#wrz [data-m]').inner_text()
    v0 = pg.locator('#wrz [data-rc="30000"]').input_value()
    check('2 чел.' in msg and v0.endswith('\n1900-1930 Extra TS') and 'dr' in pg.locator('#wrz [data-rc="30000"]').get_attribute('class'), 'typed comment to ticked, visible at once:', msg)
    check(READS[0] == 0 and not POSTS, 'nothing read or sent before «Проверить и записать»')
    pg.click('#wrz [data-a=check]'); pg.wait_for_function("/Проверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    pg.click('#wrz [data-a=write]'); pg.wait_for_function("/Записано и сверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    check(ST['30004']['c'].endswith('\r\n1900-1930 Extra TS') and sorted(set(i for _, i in POSTS)) == ['30000', '30004'], 'written for the two ticked only')
    pg.click('#wrz [data-a=dlgclose]'); pg.click('#wrz [data-a=cmcol]')
    check(pg.locator('#wrz [data-rc]').count() == 0 and pg.locator('#wrz thead th').count() == 8, 'column hidden again')
    pg.click('#wrz [data-a=close]'); pg.add_script_tag(content=CODE); pg.wait_for_function(wait, timeout=60000)
    check(pg.locator('#wrz [data-rc]').count() == 0, 'hidden stays hidden after reopening')
    # hour scale matches the grid to the end; hover shows the half hour
    for zoom in ('1', '0.9', '1.1'):
        pg.evaluate("z => document.body.style.zoom = z", zoom); pg.wait_for_timeout(100)
        d = pg.evaluate('''() => { const s=[...document.querySelectorAll('#wrz .hr span')], c=[...document.querySelector('#wrz .g').children];
            return s.map((x,k)=>Math.abs(x.getBoundingClientRect().left-c[2*k].getBoundingClientRect().left)).reduce((a,b)=>Math.max(a,b),0); }''')
        check(d < 1.5, 'zoom', zoom, 'hour labels vs cells, max shift px:', round(d, 2))
    pg.evaluate("document.body.style.zoom = '1'")
    pg.hover('#wrz .g >> nth=0 >> i >> nth=31')
    on = pg.locator('#wrz .hr span.on').inner_text(); hv = pg.locator('#wrz .g i.hv').count()
    check(on == '15:30' and hv == pg.locator('#wrz .g').count(), 'hover: scale shows', on, '| column lit in rows:', hv)
    pg.screenshot(path=os.path.join(HERE, 'wr-hover.png'), clip={'x': 0, 'y': 280, 'width': 1100, 'height': 250})
    if errs: print('JS errors:', errs); fail += 1
    br.close()
srv.shutdown()
print('FAILED' if fail else 'ALL OK'); sys.exit(1 if fail else 0)
