import sys, json
from playwright.sync_api import sync_playwright
MOCK = """
window.__calls=[];
const base={appVersion:()=> '5', appInfo:()=>JSON.stringify({build:5,version:'1.5',package:'x',repo:'coitodragon/Test',updates:true,channel:'github',android:36}),
 checkUpdate:(m)=>__calls.push('check:'+m), installUpdate:(n)=>__calls.push('install:'+n), openUrl:(u)=>__calls.push('open:'+u)};
window.Android=new Proxy(base,{get:(t,k)=> k in t ? t[k] : (typeof k==='string' ? (()=>{__calls.push(k);return '[]';}) : undefined), has:()=>true});
"""
tests = {
 'lg': None,
 'mc': "document.evaluate(\"//button[contains(.,'About')]\",document,null,9,null).singleNodeValue.click()",
 'mo': "document.getElementById('aboutBtn').click()",
 'go': "document.getElementById('helpB').click(); document.querySelector('[data-chk]').click()",
}
res = {}
with sync_playwright() as p:
    b = p.chromium.launch(executable_path='/usr/bin/google-chrome', args=['--allow-file-access-from-files'])
    for t, click in tests.items():
        pg = b.new_page(viewport={'width': 390, 'height': 844})
        errs = []
        pg.on('pageerror', lambda e: errs.append(str(e)))
        pg.on('console', lambda m: errs.append(m.text) if m.type == 'error' else None)
        pg.add_init_script(MOCK)
        pg.goto('file:///tmp/%s-tree/app/src/main/assets/index.html' % t)
        pg.wait_for_timeout(1900)
        calls = pg.evaluate('__calls')
        pg.evaluate('onUpdateInfo(99,5,false)')
        bar = pg.is_visible('#eng-upd')
        pg.screenshot(path='/tmp/shot-%s-bar.png' % t)
        pg.click('#eng-upd .go'); inst = pg.evaluate('__calls').count('install:99')
        pg.evaluate('onUpdateProgress(40)'); prog = pg.inner_text('#eng-upd span')
        if click: pg.evaluate(click)
        else: pg.evaluate('Engine.about()')
        pg.wait_for_timeout(300)
        about = pg.is_visible('#eng-about')
        pg.screenshot(path='/tmp/shot-%s-about.png' % t, full_page=False)
        links = pg.eval_on_selector_all('#eng-about .lnk', 'e=>e.length')
        pg.click('#eng-about .lnk'); opened = [c for c in pg.evaluate('__calls') if c.startswith('open:')]
        back = pg.evaluate('(window.Engine&&Engine.back())||(window.handleBack?!!handleBack():false)')
        closed = not pg.is_visible('#eng-about')
        res[t] = dict(errors=errs, initCheck='check:false' in calls, bar=bar, install=inst, progress=prog, about=about, links=links, opened=opened, backHandled=back, closed=closed)
        pg.close()
    b.close()
for k, v in res.items(): print(k, json.dumps(v, ensure_ascii=False))
