"""Load on VMA (27.12.2026), on a fake VMA:
1) net.js — a bookmark sends one request at a time, with a pause after each, longer after a server error;
2) the shared PMS copy — PMS board / phone / PMS search read the whole PMS once, then use the copy; ↻ reads again.
Run: python3 build.py && python3 tests/test_net.py /path/ism.htm   (a saved real «ISM PMS» page, not in the repo)"""
import http.server, threading, os, sys, time
from playwright.sync_api import sync_playwright
HERE = os.path.dirname(os.path.abspath(__file__)); D = os.path.join(HERE, '..')
NET = open(os.path.join(D, 'net.js'), encoding='utf-8').read()
ISM = open(sys.argv[1], 'rb').read()
lock = threading.Lock(); live = [0]; peak = [0]; log = []
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        with lock:
            live[0] += 1; peak[0] = max(peak[0], live[0]); log.append((time.time(), self.path))
        try:
            if self.path.startswith('/slow'): time.sleep(0.15)
            if self.path.startswith('/err'):
                body, code = b'down', 503
            elif self.path.startswith('/vma/ism/ism_pms'):
                body, code = ISM, 200
            else:
                body, code = b'<html><body>VMA</body></html>', 200
            self.send_response(code); self.send_header('Content-Type', 'text/html; charset=windows-1252')
            self.send_header('Content-Length', str(len(body))); self.end_headers(); self.wfile.write(body)
        finally:
            with lock: live[0] -= 1
srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
B = 'http://127.0.0.1:%d' % srv.server_address[1]
fail = 0
def ok(c, w):
    global fail; print('OK  ' if c else 'FAIL', w); fail += not c
def code(name): return open(os.path.join(D, name), encoding='utf-8').read()
with sync_playwright() as p:
    br = p.chromium.launch(); pg = br.new_page(viewport={'width': 1400, 'height': 900}); errs = []
    pg.on('pageerror', lambda e: errs.append(str(e)))
    pg.goto(B + '/vma/index?vslid=622')
    # 1) eight requests fired at once (as the parallel workers of Cases / Order / Mail do)
    log.clear(); peak[0] = 0
    res = pg.evaluate("async()=>{" + NET + "; var t=[];for(var i=0;i<8;i++)t.push(fetch('/slow'+i,{signal:new AbortController().signal}).then(r=>r.status));return Promise.all(t);}")
    times = [t for t, _ in log]
    gaps = [round(b - a, 3) for a, b in zip(times, times[1:])]
    ok(res == [200] * 8, 'all 8 answered: %s' % res)
    ok(peak[0] == 1, 'never more than one request at a time (peak %d)' % peak[0])
    ok(min(gaps) >= 0.38, 'next request starts only after answer + pause (gaps %s s)' % gaps)
    # 2) server errors: the pause doubles
    log.clear()
    pg.evaluate("async()=>{" + NET + "; for(var i=0;i<3;i++)await fetch('/err'+i); await fetch('/slow-after');}")
    times = [t for t, _ in log]; g = [b - a for a, b in zip(times, times[1:])]
    ok(g[1] > g[0] * 1.6 and g[2] > g[1] * 1.6, 'after 503 the pause grows: %s s' % [round(x, 2) for x in g])
    # 3) shared PMS copy
    pms = lambda: sum(1 for _, u in log if u.startswith('/vma/ism/ism_pms'))
    log.clear()
    pg.evaluate(code('out-board.js'))
    pg.wait_for_function("()=>document.querySelector('#ppb')&&/read /.test(document.querySelector('#ppb').innerText)", timeout=90000)
    first = pms(); ok(first >= 1, 'board, first open: PMS read from VMA (%d)' % first)
    pg.evaluate("()=>document.querySelector('#ppb [data-a=close]').click()")
    pg.evaluate(code('out-board.js'))
    pg.wait_for_function("()=>document.querySelector('#ppb')&&/read /.test(document.querySelector('#ppb').innerText)", timeout=30000)
    ok(pms() == first, 'board, second open: saved copy, no PMS request')
    pg.evaluate("()=>document.querySelector('#ppb [data-a=reload]').click()")
    for _ in range(300):
        if pms() > first: break
        time.sleep(0.1)
    pg.wait_for_function("()=>document.querySelector('#ppb .col')", timeout=90000); time.sleep(3)
    ok(pms() > first, '↻ Refresh reads VMA again')
    pg.evaluate("()=>document.querySelector('#ppb [data-a=close]').click()")
    n = pms()
    pg.evaluate(code('out-download.js')); time.sleep(3)
    ok(pms() == n, 'PMS → phone uses the copy (under 3 h)')
    n = pms()
    pg.evaluate(code('out-pmsfind.js'))
    pg.wait_for_function("()=>{var e=document.querySelector('#ppf .fl');return e&&/PMS прочитан/.test(e.innerText)}", timeout=30000)
    time.sleep(1)
    ok(pms() == n, 'PMS search uses the same copy')
    ok(not errs, 'no page errors %s' % errs)
    br.close()
print('FAILED' if fail else 'ALL OK'); sys.exit(1 if fail else 0)
