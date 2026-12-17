import html
dl=open('out-download.url').read();bd=open('out-board.url').read()
def btn(u,label,color):return '<a class="btn" style="background:'+color+'" href="'+html.escape(u,quote=True)+'" onclick="alert(\'Не нажимайте здесь, а перетащите кнопку на панель закладок Firefox.\');return false;">'+label+'</a>'
def code(id,u):return '<textarea id="'+id+'" readonly>'+html.escape(u)+'</textarea><button onclick="var t=document.getElementById(\''+id+'\');t.select();document.execCommand(\'copy\');this.textContent=\'Скопировано\'">Скопировать код</button>'
page='''<!DOCTYPE html>
<html lang="ru"><head><meta charset="utf-8"><title>PMS Pocket — кнопки для Firefox</title>
<style>
body{font:16px/1.5 Arial,sans-serif;max-width:760px;margin:32px auto;padding:0 20px;color:#14202E;background:#F4F6F9}
h1{font-size:26px;margin:0 0 6px}.sub{color:#5B6675;margin:0 0 24px}
.card{background:#fff;border:1px solid #DDE3EA;border-radius:10px;padding:18px 22px;margin:16px 0}
.btn{display:inline-block;color:#fff;font-weight:bold;padding:12px 22px;border-radius:8px;text-decoration:none;font-size:18px;cursor:grab}
ol{padding-left:22px;margin:8px 0}li{margin:6px 0}
textarea{width:100%;height:70px;font:12px monospace;box-sizing:border-box;margin-top:8px}
button{font:15px Arial;padding:8px 16px;border-radius:6px;border:1px solid #9AA5B1;background:#fff;cursor:pointer}
.small{color:#5B6675;font-size:14px}.c{text-align:center;margin:16px 0}
</style></head><body>
<h1>PMS Pocket — кнопки для Firefox</h1>
<p class="sub">Две закладки для работы с VMA. Перетащите обе кнопки мышкой на панель закладок Firefox (не видно панели — <b>Ctrl+Shift+B</b>).</p>

<div class="card"><b>1. PMS доска — найти работу и закрыть её в VMA</b>
<p class="c">'''+btn(bd,'PMS доска','#0C66E4')+'''</p>
<ol><li>Откройте VMA (любая страница, вы в системе) и нажмите <b>PMS доска</b>.</li>
<li>Поверх VMA откроется доска как в Trello: <b>Overdue</b>, <b>This week</b>, <b>Next week</b>, дальше по неделям.</li>
<li>Сверху выберите ранги (C/O, 2/O, ACO…) и срок (7/14/30/60/90 дней), можно искать по словам или номеру работы. Выбор запоминается.</li>
<li>Нажмите на работу — её страница VMA откроется в новой вкладке, там вы делаете Done / Submit как обычно. Карточка на доске станет бледной с меткой «opened».</li>
<li>Weekly показаны одной тёмной карточкой — она ведёт на <b>Batch Reporting of Weekly Jobs</b>, чтобы закрыть пачкой.</li>
<li>Закрыли работы — нажмите <b>↻ Refresh</b>, доска перечитает VMA. <b>⬇ For phone</b> — сразу файл для телефона. Закрыть доску — <b>Close</b> или Esc.</li></ol>
<p class="small">Доска только читает VMA. Нажимать Submit вы будете сами на странице работы.</p>
<details><summary class="small">Код для ручной вставки</summary>'''+code('c1',bd)+'''</details>
</div>

<div class="card"><b>2. PMS → телефон — файл для PMS Pocket</b>
<p class="c">'''+btn(dl,'PMS → телефон','#8C2F39')+'''</p>
<ol><li>На VMA нажмите <b>PMS → телефон</b>: в «Загрузках» появится <b>pms_jobs.tsv</b>.</li>
<li>Правый клик по файлу → «Отправить» → «Устройство Bluetooth» → телефон. Откройте PMS Pocket — файл загрузится сам.</li></ol>
<details><summary class="small">Код для ручной вставки</summary>'''+code('c2',dl)+'''</details>
</div>

<div class="card small">Не перетаскивается? Правый клик по панели закладок → «Добавить закладку…», имя — как на кнопке, в «Адрес» вставьте код (раскройте «Код для ручной вставки»). Обе кнопки только читают страницу ISM PMS Reports и ничего не меняют в VMA.</div>
</body></html>
'''
open('PMS Pocket - knopki Firefox.html','w',encoding='utf-8').write(page)
open('/home/claude/out/PMS Pocket - kod knopki.txt','w',newline='').write(dl+'\r\n')
open('/home/claude/out/PMS doska - kod knopki.txt','w',newline='').write(bd+'\r\n')
