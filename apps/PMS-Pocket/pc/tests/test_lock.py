"""Lock page: every bookmark fits Firefox (≤ 60000 chars; Firefox refuses bookmarks over 65536 — Work/Rest hit 85532 on 21.12.2026)
and decrypts + inflates back to exactly the built code. Run: python3 build.py && (cd lock && python3 build_lock.py && mv 'VMA - zakladki s parolem.html' ..) && python3 tests/test_lock.py"""
import os, re, json, sys, urllib.parse
from playwright.sync_api import sync_playwright
D = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
src = open(os.path.join(D, 'lock', 'build_lock.py'), encoding='utf-8').read()
files = re.findall(r"open\('\.\./(out-[\w-]+\.js)'\)", src)
fail = 0
with sync_playwright() as pw:
    br = pw.chromium.launch(); pg = br.new_page()
    pg.goto('file://' + os.path.join(D, 'VMA - zakladki s parolem.html'))
    pg.fill('#p1', 'test1234'); pg.fill('#p2', 'test1234'); pg.click('#mk'); pg.wait_for_selector('#t0', state='attached')
    for i, f in enumerate(files):
        url = pg.locator('#t%d' % i).input_value(); code = urllib.parse.unquote(url[len('javascript:'):])
        S, T = (json.loads(re.search(k + r'=("[^"]*")', code).group(1)) for k in ('S', 'T')); IT = int(re.search(r'IT=(\d+)', code).group(1))
        got = pg.evaluate("([S,T,IT])=>new TextDecoder().decode(ppInf(ppXor(ppKey('test1234',ppUnB64(S),IT),ppUnB64(T))))", [S, T, IT])
        ok = len(url) <= 60000 and got == open(os.path.join(D, f), encoding='utf-8').read()
        print('OK  ' if ok else 'FAIL', f, 'bookmark', len(url), 'chars'); fail += not ok
    br.close()
print('FAILED' if fail else 'ALL OK'); sys.exit(1 if fail else 0)
