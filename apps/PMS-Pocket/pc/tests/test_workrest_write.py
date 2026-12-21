"""Work/Rest v2 on a fake VMA that remembers what is saved (synthetic crew; real pages never go into the repo).
Checks: VMA-style rules (patterns from the 17.12.2026 photos), group filling, schedule for a day already written
(work_schedule), check → comment/consent → save → read back ✓/✗, retry reads first and does not save blindly.
Run: python3 build.py && python3 tests/test_workrest_write.py   (needs playwright + chromium)"""
import http.server, threading, sys, os, urllib.parse, json
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
CODE = open(os.path.join(HERE, '..', 'out-workrest.js'), encoding='utf-8').read()
assert 'var DAY=ymd(new Date())' in CODE, 'DAY line changed — tests would run on today'
ADMCODE = open(os.path.join(HERE, '..', 'out-admin.js'), encoding='utf-8').read()   # separate «Шаблоны (админ)» bookmark
DAY = '20261217'

def grid(spec, base=0):
    h = [base] * 48
    for f, t, c in spec:
        for k in range(int(f * 2), int(t * 2)): h[k] = c
    return h

# 2/O Hanif and Santos (VMA did not complain), ACO test 1 (VMA: "no more than two periods ... preceding 18:00")
HANIF = grid([(0, 4, 2), (10, 11.5, 1), (12, 16, 2)])
SANTOS = grid([(6.5, 10, 1), (11, 13, 1), (15.5, 19, 1)])
ACO1 = grid([(1.5, 3, 1), (4, 6.5, 1), (7.5, 12, 1), (13, 18, 1)])
SCHED = grid([(8, 12, 1), (13, 17, 1)])
SCHED_P = grid([(6, 12, 1), (13, 18, 1)])   # port schedule
CREW = [('2/O', 'Hanif Test', HANIF), ('MSM - CAT', 'Santos Test', SANTOS), ('ACO', 'Kuznetsov Test', ACO1),
        ('OS', 'Empty Day', None), ('BSN', 'Filled Other', grid([(8, 12, 1), (13, 17, 1), (20, 22, 1)])), ('AB', 'Lost Save', SCHED),
        ('ACO', 'Real 17.12', grid([(5.5, 12, 1), (13, 20, 1)])), ('3/E', 'Engine Test', SCHED)]   # saved in live VMA 17.12 23:45: VMA check "no violations"
IDS = [str(30001 + i) for i in range(len(CREW))]
DB = {}            # (id, day) -> [hours, comment]
for pid, (r, n, h) in zip(IDS, CREW):
    if h is None: continue
    for back in range(0, 8):
        d = '202612%02d' % (17 - back); DB[(pid, d)] = [list(h), '', 's']
LOG = {'check': 0, 'save': 0, 'lost': 0, 'save_ids': [], 'tpl_save': 0, 'tpl_lost': 0}
# schedule templates (admin: wrktme/work_schedule): (id, s|p) -> hours; 'Empty Day' has none (all rest)
TPL = {}
for pid in IDS:
    TPL[(pid, 's')] = list(SCHED); TPL[(pid, 'p')] = list(SCHED_P)
TPL[(IDS[3], 's')] = [0] * 48; TPL[(IDS[3], 'p')] = [0] * 48

def sched_page(pid, wt):
    js = ''.join('<script type="text/javascript">workhour[%d]=%d;</script>' % (i, v) for i, v in enumerate(TPL[(pid, wt)]))
    return ('<html><head><meta charset="utf-8"><title>WORKTIME Schedule</title></head><body><script>var workhour = [];</script>'
            '<select id="work_type" name="work_type"><option value="p"%s>Port</option><option value="s"%s>Sea</option></select>'
            '<input type="hidden" id="marinerid" value="%s"><input type="hidden" id="msid" value="ms%s"><input type="hidden" id="vslid" value="622">%s'
            '<div id="result_area">Please select the worktype</div></body></html>') % (' selected="selected"' if wt == 'p' else '', ' selected="selected"' if wt == 's' else '', pid, pid, js)

def crew_page(day):
    if day == '20261218': return '<html><body><form><input name="when" value="%s"></form><table></table></body></html>' % day   # PC clock ahead of VMA (21.12 photo)
    rows = ''.join('<tr><td>%s</td><td><a %shref="/vma/wrktme/work_entry?marinerid=%s&amp;date_entry=%s">%s</a></td></tr>'
                   % (r, '' if (pid, day) in DB else 'style=" background-color: pink; " ', pid, day, n) for pid, (r, n, h) in zip(IDS, CREW))
    return '<html><body><form><input name="when" value="%s"></form><table>%s</table></body></html>' % (day, rows)

def entry_page(pid, day, wt, sched=False):
    rec = DB.get((pid, day)); h = rec[0] if rec else (SCHED_P if wt == 'p' else SCHED if wt else [0] * 48)
    t = rec[2] if rec else (wt or 's')
    js = 'var workhour=new Array(48);' + ''.join('workhour[%d]=%d;' % (i, v) for i, v in enumerate(h))
    return ('<html><head><meta charset="utf-8"></head><body><input type="hidden" id="marinerid" value="%s"><input type="hidden" id="msid" value="ms%s"><input type="hidden" id="vslid" value="622">'
            '<select id="work_type"><option value="p"%s>Port</option><option value="s"%s>Sea</option></select><textarea id="comment">%s</textarea>'
            '<script>%s function checkNormalWorkingHours(){var workTypeSelection = 100.5\nvar maximumNormalWorkingHours=320;var lowerLimitOfNormalWorkingHours=270;var middleLimitOfNormalWorkingHours=300}</script>'
            '<span id="minimumDateStr">20130115</span><span id="maximumDateStr">20261218</span><span id="date_entry">%s</span><span id="hasData">%s</span></body></html>'
            ) % (pid, pid, ' selected' if t == 'p' else '', ' selected' if t == 's' else '', (rec[1] if rec else '').replace('<', '&lt;'), js, day, 'true' if (rec and not sched) else 'false')

class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, body):
        b = body.encode('utf-8'); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = urllib.parse.parse_qs(u.query)
        if u.path == '/vma/wrktme/crew_work_entries': return self.send(crew_page(q['when'][0]))
        if u.path == '/vma/wrktme/work_entry': return self.send(entry_page(q['marinerid'][0], q['date_entry'][0], q.get('work_type', [''])[0]))
        if u.path == '/vma/wrktme/work_schedule':
            pid = q['msid'][0][2:]; return self.send(sched_page(pid, q['work_type'][0]))
        if u.path == '/vma/index': return self.send('<html><body>VMA</body></html>')
        self.send_response(404); self.end_headers()
    def do_POST(self):
        if self.path != '/vma/worktime/handle_work_time.jsp': self.send_response(404); self.end_headers(); return
        f = urllib.parse.parse_qs(self.rfile.read(int(self.headers['Content-Length'])).decode(), keep_blank_values=True)
        g = lambda k: f.get(k, [''])[0]
        h = [int(x) for x in g('hours').split(',')]; assert len(h) == 48 and g('msid') == 'ms' + g('marinerid')
        if g('type') == 'schedule':
            assert g('action') == 'save' and g('work_type') in ('s', 'p') and g('vslid') == '622' and set(h) <= {0, 1, 2}
            LOG['tpl_save'] += 1
            if (g('marinerid'), g('work_type')) == (IDS[6], 'p') and not LOG['tpl_lost']:
                LOG['tpl_lost'] = 1; return self.send('')      # answered, not stored
            TPL[(g('marinerid'), g('work_type'))] = h; return self.send('Schedule saved')
        assert g('type') == 'entry'
        if g('action') == 'check':
            LOG['check'] += 1
            if h.count(0) < 20:
                return self.send('<span id="mlc_violations" data-has-violations="true" style="display:none"></span>Rest hours shall not be less than 10 hours in any 24-hour period, detected in the 24-hours period preceding position 24:00<br>')
            return self.send('<span id="mlc_violations" data-has-violations="false" style="display:none"></span>')
        if g('action') == 'save':
            LOG['save'] += 1; LOG['save_ids'].append(g('marinerid'))
            if h.count(0) < 20: assert g('comment') and g('hasMLCViolations') == 'true', 'violation saved without comment'
            if g('marinerid') == IDS[5] and not LOG['lost']:
                LOG['lost'] = 1; return self.send('')        # VMA "answered" but did not store it
            assert g('work_type') in ('s', 'p'); DB[(g('marinerid'), g('date_entry'))] = [h, g('comment'), g('work_type')]; return self.send('')

srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
url = 'http://127.0.0.1:%d/vma/index' % srv.server_port
fail = 0
def ok(cond, what):
    global fail
    print('OK  ' if cond else 'FAIL', what); fail += not cond

with sync_playwright() as pw:
    br = pw.chromium.launch(); pg = br.new_page(viewport={'width': 1500, 'height': 950})
    errs = []; pg.on('pageerror', lambda e: errs.append(str(e)))
    pg.goto(url); pg.evaluate("localStorage.clear()")
    # open on 17.12.2026
    pg.add_script_tag(content=CODE.replace("var DAY=ymd(new Date())", "var DAY='%s'" % DAY))
    msg = lambda: pg.locator('#wrz [data-m]').inner_text()
    pg.wait_for_function("/чел\\./.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    rows = pg.locator('#wrz tbody tr')
    fl = [rows.nth(i).locator('.fl').all_inner_texts() for i in range(len(CREW))]
    ok(fl[0] == [] and fl[1] == [], 'Hanif and Santos: no remarks (as VMA) %s' % fl[:2])
    ok(fl[6] == [], 'ACO 17.12 (rest 20:00→05:30 over midnight): no "6 h" remark, as VMA %s' % fl[6])
    ok(len(fl[2]) == 1 and 'не в 2 периода' in fl[2][0] and 'отдых < 10' not in fl[2][0], 'ACO test 1: "two periods", rest ≥ 10 %s' % fl[2])
    # departments and rank chips (crew: 2/O, MSM - CAT, ACO, OS, BSN, AB, ACO; + engine man below)
    vis = lambda: pg.locator('#wrz tbody tr').count()
    n0 = vis(); pg.locator('#wrz [data-dept=gal]').uncheck(); ok(vis() == n0 - 1, 'galley off → MSM hidden (%d → %d)' % (n0, vis()))
    pg.locator('#wrz [data-dept=eng]').uncheck(); ok(vis() == n0 - 2, 'engine off → 3/E hidden')
    pg.click('#wrz [data-s=all]'); ok('отмечено %d' % (n0 - 2) in pg.locator('#wrz [data-n]').inner_text(), '«Все» marks only shown')
    pg.locator('#wrz [data-dept=eng]').check(); pg.locator('#wrz [data-dept=gal]').check(); ok(vis() == n0, 'all departments back')
    pg.click('#wrz [data-s=none]'); pg.click('#wrz [data-rank="ACO"]'); ok('отмечено 2' in pg.locator('#wrz [data-n]').inner_text(), 'rank chip ACO → 2 marked')
    pg.click('#wrz [data-rank="ACO"]'); ok('отмечено 0' in pg.locator('#wrz [data-n]').inner_text(), 'rank chip again → unmarked')
    def cells(i): return pg.evaluate("i=>[...document.querySelectorAll('#wrz tbody tr')[i].querySelectorAll('.g i')].map(x=>getComputedStyle(x).backgroundColor)", i)
    # 1) only the empty day, from schedule
    pg.click('#wrz [data-s=empty]'); pg.click('#wrz [data-a=schS]'); pg.wait_for_function("/Как в море/.test(document.querySelector('#wrz [data-m]').textContent)")
    ok('изменено' in rows.nth(3).inner_text(), 'empty day filled from schedule → изменено')
    # 2) a day already written: all rest, then schedule again (VMA itself would not do it) → equals work_schedule
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[4]).check()
    pg.click('#wrz [data-a=allrest]'); ok('изменено' in rows.nth(4).inner_text() and rows.nth(4).locator('.fl').count() == 0 and cells(4).count('rgb(255, 255, 255)') == 48, 'filled day → all rest (draft) ' + rows.nth(4).inner_text()[:120].replace('\n', ' '))
    pg.click('#wrz [data-a=schS]'); pg.wait_for_function("/Как в море/.test(document.querySelector('#wrz [data-m]').textContent)")
    ok(pg.evaluate("1") and 'изменено' in rows.nth(4).inner_text() and cells(4).count('rgb(0, 128, 0)') == 16, 'filled day → schedule from work_schedule (16 work cells)')
    pg.click('#wrz [data-a=undo]'); ok(cells(4).count('rgb(0, 128, 0)') == 0, 'undo → back to all rest')
    pg.click('#wrz [data-a=schS]'); pg.wait_for_function("/Как в море/.test(document.querySelector('#wrz [data-m]').textContent)")
    # 3) group fill: Lost Save gets work 00:00–20:00 (violation), via "Протянуть"
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[5]).check()
    pg.click('#wrz [data-c="1"]'); pg.select_option('#wrz [data-t=from]', '0'); pg.select_option('#wrz [data-t=to]', '40'); pg.click('#wrz [data-a=fill]')
    ok('отдых < 10' in rows.nth(5).inner_text(), 'fill 00–20 work → remark rest < 10')
    # 4) paint by mouse on Hanif: one cell (no selection → only this row)
    pg.click('#wrz [data-s=none]'); pg.click('#wrz [data-c="8"]')
    pg.locator('#wrz tbody tr').nth(0).locator('.g i').nth(40).click()
    ok('изменено' in rows.nth(0).inner_text() and cells(0)[40] == 'rgb(255, 165, 0)', 'mouse click paints drills on Hanif 20:00')
    # drafts survive reopening
    pg.evaluate("document.getElementById('wrz').remove()")
    pg.add_script_tag(content=CODE.replace("var DAY=ymd(new Date())", "var DAY='%s'" % DAY))
    pg.wait_for_function("/черновик у 4/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok(True, 'reopened: draft kept for 4 people | ' + msg())
    # 5) check → dialog
    pg.click('#wrz [data-a=check]'); pg.wait_for_function("/Проверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok(LOG['save'] == 0 and LOG['check'] == 4, 'check sent for 4, nothing saved yet (checks %d)' % LOG['check'])
    wbtn = pg.locator('#wrz [data-a=write]')
    pg.screenshot(path=os.path.join(HERE, 'workrest-dlg.png'))
    ok('(3)' in wbtn.inner_text(), 'ready 3 of 4 (violation needs comment) — ' + wbtn.inner_text())
    pg.fill('#wrz [data-cm="%s"]' % IDS[5], 'Cargo operations, rest compensated')
    ok('(3)' in wbtn.inner_text(), 'comment alone is not enough')
    pg.check('#wrz [data-cs="%s"]' % IDS[5]); ok('(4)' in wbtn.inner_text(), 'comment + consent → ready 4')
    wbtn.click(); pg.wait_for_function("/Записано и сверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok('3 из 4' in msg() and '✗ 1' in msg(), 'lost save → ✗, others ✓ | ' + msg())
    saves = LOG['save']
    pg.click('#wrz [data-a=retry]'); pg.wait_for_function("/Записано и сверено/.test(document.querySelector('#wrz [data-m]').textContent) && !/✗/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok(LOG['save'] == saves + 1, 'retry: read first, then one save | ' + msg())
    ok(DB[(IDS[5], DAY)][1] == 'Cargo operations, rest compensated' and DB[(IDS[5], DAY)][0][:40] == [1] * 40, 'VMA has hours + comment')
    ok(DB[(IDS[3], DAY)][0] == SCHED and DB[(IDS[4], DAY)][0] == SCHED, 'empty day and filled day saved from schedule')
    # retry once more must not save: everything already matches
    pg.click('#wrz [data-a=dlgclose]'); pg.click('#wrz [data-a=reload]'); pg.wait_for_function("/чел\\./.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok('черновик' not in msg() and 'не заполнено 0' in msg(), 'after reload: no drafts, nothing empty | ' + msg())
    pg.screenshot(path=os.path.join(HERE, 'workrest-v2.png'))
    # 6) port schedule: «Как в порту» keeps Sea, «В порту + Port» sets Port (19.12: user cleared 3 people, needed port hours)
    tp = lambda i: rows.nth(i).locator('[data-wt]').inner_text()
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[7]).check()
    pg.click('#wrz [data-a=schP]'); pg.wait_for_function("/Как в порту/.test(document.querySelector('#wrz [data-m]').textContent)")
    ok(cells(7).count('rgb(0, 128, 0)') == 22 and tp(7) == 'Sea', '«Как в порту»: port hours, chip stays Sea (%s)' % tp(7))
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[1]).check()
    pg.click('#wrz [data-a=schP2]'); pg.wait_for_function("/тип Port/.test(document.querySelector('#wrz [data-m]').textContent)")
    ok(cells(1).count('rgb(0, 128, 0)') == 22 and tp(1) == 'Sea → Port', '«В порту + Port»: port hours, chip Sea → Port (%s)' % tp(1))
    pg.click('#wrz [data-wt="%s"]' % IDS[6]); ok(tp(6) == 'Sea → Port' and 'изменено' in rows.nth(6).inner_text(), 'chip alone: type change is a change to write')
    pg.click('#wrz [data-wt="%s"]' % IDS[6]); ok(tp(6) == 'Sea' and 'изменено' not in rows.nth(6).inner_text(), 'chip back → no change')
    pg.click('#wrz [data-a=undo]'); pg.click('#wrz [data-a=undo]'); ok(tp(6) == 'Sea', 'undo works for type')
    pg.click('#wrz [data-a=check]'); pg.wait_for_function("/Проверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    pg.locator('#wrz [data-a=write]').click(); pg.wait_for_function("/Записано и сверено/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok(DB[(IDS[7], DAY)][0] == SCHED_P and DB[(IDS[7], DAY)][2] == 's', 'saved: port hours, type Sea kept %s' % DB[(IDS[7], DAY)][2])
    ok(DB[(IDS[1], DAY)][0] == SCHED_P and DB[(IDS[1], DAY)][2] == 'p', 'saved: port hours, type Port %s' % DB[(IDS[1], DAY)][2])
    ok('2 из 2' in msg(), 'both verified (type read back) | ' + msg())
    # 7) Администратор: schedule templates (20.12: create / correct a seaman's template in the same table)
    pg.click('#wrz [data-a=dlgclose]'); entry_saves = LOG['save']
    ok(not pg.locator('#wrz [data-a=adm]').is_visible(), 'Work/Rest bookmark: no admin button (admin is its own bookmark)')
    pg.evaluate("document.getElementById('wrz').remove()")
    pg.add_script_tag(content=ADMCODE.replace("var DAY=ymd(new Date())", "var DAY='20261218'"))   # VMA has nobody on 18.12 yet
    pg.wait_for_function("/Шаблоны Sea:/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok(not pg.locator('#wrz [data-a=schS]').is_visible(), 'admin: no day buttons')
    ok('Шаблоны расписаний' in pg.locator('#wrz b.t').inner_text() and not pg.locator('#wrz [data-a=prev]').is_visible() and not pg.locator('#wrz [data-a=adm]').is_visible(), 'admin bookmark opens straight into templates, no day controls')
    ok('без шаблона 1' in msg(), 'admin opened: templates Sea read | ' + msg())
    st = lambda i: rows.nth(i).locator('td').last.inner_text()
    ok('нет шаблона' in st(3) and 'как в VMA' in st(0), 'Empty Day: нет шаблона; Hanif: как в VMA')
    ok(pg.locator('#wrz [data-w] [data-c]').count() == 3, 'only Rest / Regular work / Watch keeping in admin')
    pg.click('#wrz [data-s=empty]'); ok('отмечено 1' in pg.locator('#wrz [data-n]').inner_text(), '«Без шаблона» marks 1')
    pg.click('#wrz [data-a=aday]'); ok(cells(3).count('rgb(0, 128, 0)') == 16 and 'изменено' in st(3), 'template from the day hours (16 work cells)')
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[4]).check()
    pg.click('#wrz [data-c="2"]'); pg.select_option('#wrz [data-t=from]', '0'); pg.select_option('#wrz [data-t=to]', '8'); pg.click('#wrz [data-a=fill]')
    ok(cells(4).count('rgb(128, 128, 128)') == 8 and 'изменено' in st(4), 'fill watch 00–04 into template')
    pg.click('#wrz [data-a=amP]'); pg.wait_for_function("/Шаблоны Port:/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok('Sea: изменено' in st(4) and cells(4).count('rgb(0, 128, 0)') == 22, 'Port view: port template, Sea draft noted')
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[6]).check(); pg.click('#wrz [data-a=acopy]')
    ok(cells(6).count('rgb(0, 128, 0)') == 16, 'Sea → Port copied')
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[2]).check(); pg.select_option('#wrz [data-al]', IDS[6])
    ok(cells(2).count('rgb(0, 128, 0)') == 16 and 'изменено' in st(2), '«Как у…» copies another person')
    pg.click('#wrz [data-a=aundo]'); ok('изменено' not in st(2), 'undo in admin'); pg.select_option('#wrz [data-al]', IDS[6])
    # reopen: admin drafts kept
    pg.evaluate("document.getElementById('wrz').remove()")
    pg.add_script_tag(content=ADMCODE.replace("var DAY=ymd(new Date())", "var DAY='%s'" % DAY))
    pg.wait_for_function("/Шаблоны Sea:/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok('черновик у 2' in msg(), 'reopened: Sea drafts kept | ' + msg())
    ok('(4)' in pg.locator('#wrz [data-a=awrite]').inner_text(), '4 templates to write (2 Sea + 2 Port) — ' + pg.locator('#wrz [data-a=awrite]').inner_text())
    pg.click('#wrz [data-a=awrite]'); ok(LOG['tpl_save'] == 0 and pg.locator('#wrz .dlg li').count() == 4, 'confirm dialog lists 4, nothing sent yet')
    pg.click('#wrz [data-a=awgo]'); pg.wait_for_function("/Шаблонов записано/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok('3 из 4' in msg() and '✗ 1' in msg(), 'lost template save → ✗, others ✓ | ' + msg())
    n = LOG['tpl_save']; pg.click('#wrz [data-a=aretry]')
    pg.wait_for_function("/Шаблонов записано/.test(document.querySelector('#wrz [data-m]').textContent) && !/✗/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok(LOG['tpl_save'] == n + 1, 'retry: read first, one save | ' + msg())
    ok(TPL[(IDS[3], 's')] == SCHED and TPL[(IDS[4], 's')][:8] == [2] * 8 and TPL[(IDS[6], 'p')] == SCHED and TPL[(IDS[2], 'p')] == SCHED, 'VMA has the 4 templates')
    ok(LOG['save'] == entry_saves, 'no day was written by admin')
    # Work/Rest opened when the PC is already on 18.12: shows 17.12 instead of an empty list
    pg.evaluate("document.getElementById('wrz').remove()")
    pg.add_script_tag(content=CODE.replace("var DAY=ymd(new Date())", "var DAY='20261218'"))
    pg.wait_for_function("/чел\\./.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok(msg().startswith('17.12.2026') and pg.locator('#wrz tbody tr').count() == len(CREW), 'first open on an empty day → previous day | ' + msg())
    pg.click('#wrz [data-a=next]'); pg.wait_for_function("/никого нет/.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    ok('18.12.2026' in msg(), '‹ › later: no jumping back, says nobody | ' + msg())
    pg.screenshot(path=os.path.join(HERE, 'workrest-admin.png'))
    # back to the day: «Как в порту» now uses the new Port template
    pg.evaluate("document.getElementById('wrz').remove()")
    pg.add_script_tag(content=CODE.replace("var DAY=ymd(new Date())", "var DAY='%s'" % DAY))
    pg.wait_for_function("/чел\\./.test(document.querySelector('#wrz [data-m]').textContent)", timeout=60000)
    pg.click('#wrz [data-s=none]'); pg.locator('#wrz [data-ck="%s"]' % IDS[6]).check()
    pg.click('#wrz [data-a=schP]'); pg.wait_for_function("/Как в порту/.test(document.querySelector('#wrz [data-m]').textContent)")
    ok(cells(6).count('rgb(0, 128, 0)') == 16, 'day «Как в порту» uses the new template')
    if errs: print('JS errors:', errs); fail += 1
    br.close()
srv.shutdown()
print('FAILED' if fail else 'ALL OK'); sys.exit(1 if fail else 0)
