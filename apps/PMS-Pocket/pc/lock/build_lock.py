import re,json,zlib,base64
def strip(s):
    s=re.sub(r'/\*.*?\*/','',s,flags=re.S)
    return '\n'.join(l.strip() for l in s.split('\n') if l.strip())
crypt=strip(open('crypt.js').read())
stub=strip(open('stub.js').read())
# the lock code that goes into every bookmark: crypt functions + stub (placeholders filled by the page)
lock='(function(){'+crypt+'\n'+stub+'\n})();'
bms=[{'name':'Work/Rest','color':'#00007F','code':open('../out-workrest.js').read(),
      'how':'Откройте VMA и нажмите <b>Work/Rest</b> → пароль → часы всего экипажа за день. Отметьте людей (1. Кому), выберите что (2) и когда (3) → «Протянуть отмеченным», или кликайте/тяните мышью по клеткам — красится всем отмеченным. «Из расписания VMA» работает и для уже записанных дней. Черновик хранится в браузере; в VMA пишется только кнопкой «Проверить и записать» → VMA проверяет каждого → комментарий и галочки, где нужно → «Записать в VMA» → каждый день перечитывается, ✓ только при совпадении.'},
     {'name':'Cases','color':'#1F845A','code':open('../out-cases.js').read(),
      'how':'Откройте VMA (лучше сразу список Supply Cases) и нажмите <b>Cases</b> → пароль → поиск по всем Supply и Spare cases сразу: по номеру, порту, поставщику, комментарию и <b>позициям внутри</b>. Первый раз читает все кейсы несколько минут (дальше только новые и открытые). Клик по номеру — кейс в VMA в новой вкладке, клик по строке — все позиции кейса здесь же. Если Spare помечен ⚠ — откройте один раз список Spare Cases в VMA и нажмите Cases там.'},
     {'name':'PMS доска','color':'#0C66E4','code':open('../out-board.js').read(),
      'how':'Откройте VMA и нажмите <b>PMS доска</b> → пароль → доска как в Trello поверх VMA (By week / By day, ранги, срок, поиск). Нажатие на работу открывает её страницу VMA для Done / Submit.'},
     {'name':'PMS → телефон','color':'#8C2F39','code':open('../out-download.js').read(),
      'how':'На VMA нажмите <b>PMS → телефон</b> → пароль → <b>pms_jobs.tsv</b> в «Загрузках» → правый клик → Отправить → Bluetooth → телефон.'}]
bms.append({'name':'Шаблоны (админ)','color':'#5E4DB2','code':open('../out-admin.js').read(),
      'how':'Откройте VMA и нажмите <b>Шаблоны</b> → пароль → шаблоны расписаний всех моряков (как admin в VMA), Sea / Port. Отметьте людей, протяните часы (Rest / Regular work / Watch keeping), или «Взять часы дня», «Port → Sea», «Как у…» → «Записать шаблоны» → каждый перечитывается, ✓ / ✗. Записанные дни не меняются.'})
bms.append({'name':'Maintenance report','color':'#B54708','code':open('../out-maint.js').read(),
      'how':'Откройте VMA и нажмите <b>Maintenance report</b> → пароль → письмо Weekly Maintenance Report: неделя и дата сами, справа дефекты VMA, Work plan за неделю и прошлое письмо — добавляйте в BB / CC / DD, правьте текст → «Копировать письмо». «Статус для VMA» — блок для Remarks дефекта (вставить в VMA вручную). В VMA закладка ничего не пишет.'})
bms.append({'name':'Фото в PMS','color':'#12355B','code':open('../out-photos.js').read(),
      'how':'Откройте VMA и нажмите <b>Фото в PMS</b> → пароль. «Выбрать папку с фото» (или фото пачкой) → фото сами раскладываются по работам Mooring Fittings по ключу в имени файла (S/N работы, например MF-A02; ключ можно вписать руками, запоминается). Дата, комментарий → «Тест» (первая работа без Submit) → «Отправить N отчётов»: для каждой работы — Manage Attachments, загрузка фото с проверкой, Done = Yes, дата, Submit, проверка. Как Photo reports в VMA Lover.'})
bms.append({'name':'Заказ','color':'#1B3A2F','code':open('../out-order.js').read(),
      'how':'Откройте в VMA общий supply case → Update (или новый кейс после «inserted successfully») и нажмите <b>Заказ</b> → пароль. Слева — база прошлых заказов: выберите категории → «Копировать для Claude» → в Claude: «stationary на 6 месяцев». Ответ с блоком ЗАКАЗ v1 вставьте справа → «Проверить заказ» → позиции находятся в каталоге VMA, уже имеющиеся в кейсе не берутся → «Добавить N строк». Пишет только как кнопка Add; Send, шапку и чужие строки не трогает.'})
bms.append({'name':'PMS поиск','color':'#0B1422','code':open('../out-pmsfind.js').read(),
      'how':'Откройте VMA и нажмите <b>PMS поиск</b> → пароль. Ищет по всем работам PMS любого ранга и срока — и сделанным, и просроченным: название, механизм, что делать, район, последний отчёт, номер; опечатка не страшна. Фильтры: Просрочено, Скоро, IN QUEUE, Сделано за 30 дн / за год, моточасы, ранги, периодичность. Справа карточка работы и история выполнения со страницы работы VMA, кнопка «Открыть в VMA». Ничего не записывает.'})
bms.append({'name':'Почта (поиск)','color':'#00007F','code':open('../out-mail.js').read(),
      'how':'Откройте VMA и нажмите <b>Почта (поиск)</b> → пароль. Первый раз закладка долго читает все папки и тексты писем (самые новые первыми) — можно закрыть и продолжить потом. Дальше только новые. Ищет по теме, тексту, отправителю и вложениям, все слова сразу, опечатка не страшна. Письма собраны в переписки с меткой «похоже, привезли / ждём ответа / просят наш ответ» и статусом кейса из VMA. «Для ИИ» — выжимка найденного с вопросом. Непрочитанные письма не открывает, ничего не удаляет и не отправляет.'})
# code is compressed here (raw DEFLATE), the bookmark inflates it after the password: Firefox refuses bookmarks
# longer than 65536 characters (Work/Rest alone was 85532 on 21.12.2026 uncompressed)
for bm in bms:
    co=zlib.compressobj(9,zlib.DEFLATED,-15);bm['z']=base64.b64encode(co.compress(bm['code'].encode('utf-8'))+co.flush()).decode();del bm['code']
J=lambda x:json.dumps(x,ensure_ascii=False).replace('</','<\\/')
page='''<!DOCTYPE html>
<html lang="ru"><head><meta charset="utf-8"><title>VMA — закладки с паролем</title>
<style>
body{font:16px/1.5 Arial,sans-serif;max-width:760px;margin:32px auto;padding:0 20px;color:#14202E;background:#F4F6F9}
h1{font-size:26px;margin:0 0 6px}.sub{color:#5B6675;margin:0 0 20px}
.card{background:#fff;border:1px solid #DDE3EA;border-radius:10px;padding:18px 22px;margin:16px 0}
.btn{display:inline-block;color:#fff;font-weight:bold;padding:12px 22px;border-radius:8px;text-decoration:none;font-size:18px;cursor:grab}
input{font-size:16px;padding:9px 10px;border:1px solid #9AA5B1;border-radius:6px;width:260px;margin:4px 0}
button{font:15px Arial;padding:9px 16px;border-radius:6px;border:1px solid #9AA5B1;background:#fff;cursor:pointer}
button.go{background:#0C66E4;color:#fff;border:0;font-weight:bold}
textarea{width:100%;height:60px;font:11px monospace;box-sizing:border-box;margin-top:8px}
.small{color:#5B6675;font-size:14px}.err{color:#AE2E24}.c{text-align:center;margin:14px 0}
</style></head><body>
<h1>&#128274; Закладки VMA с паролем</h1>
<p class="sub">Код закладок шифруется вашим паролем прямо на этой странице. Пароль никуда не отправляется и нигде не хранится. Без пароля закладка ничего не делает, а её код не прочитать.</p>
<div class="card"><b>1. Придумайте пароль</b><br>
<input id="p1" type="password" placeholder="Пароль" autocomplete="new-password"><br>
<input id="p2" type="password" placeholder="Ещё раз" autocomplete="new-password"><br>
<button class="go" id="mk">Сделать закладки</button> <span id="msg" class="small"></span>
<p class="small">Не короче 6 символов. Забыли пароль — откройте эту страницу снова и сделайте закладки с новым паролем (старые удалите).</p></div>
<div id="out"></div>
<div class="card small"><b>Важно.</b> Удалить закладку из Firefox может любой, кто сидит за компьютером (это Firefox не запрещает), но без пароля она бесполезна, а вернуть её можно с этой страницы.
Эта страница сама может сделать закладки с любым паролем, поэтому <b>не оставляйте её на судовом ПК</b>: сделали закладки — удалите файл (копия лежит у вас на Google Drive). Старые закладки без пароля и файлы «kod knopki.txt» тоже удалите.</div>
<script>
var LOCK='''+J(lock)+''';
var BMS='''+J(bms)+''';
var IT=20000;
'''+crypt+'''
function esc(s){return String(s).replace(/[&<>"]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]})}
document.getElementById('mk').onclick=function(){
  var a=document.getElementById('p1').value,b=document.getElementById('p2').value,m=document.getElementById('msg');
  if(a.length<6){m.className='err';m.textContent='Пароль короче 6 символов';return}
  if(a!==b){m.className='err';m.textContent='Пароли не совпадают';return}
  m.className='small';m.textContent='Шифрую…';
  setTimeout(function(){
    var h='';
    BMS.forEach(function(bm,ix){
      var salt=crypto.getRandomValues(new Uint8Array(16)),k=ppKey(a,salt,IT);
      var ct=ppXor(k,ppUnB64(bm.z));
      var code=LOCK.replace('__NAME__','""').replace('__SALT__',JSON.stringify(ppB64(salt))).replace('__CHK__',JSON.stringify(ppB64(ppChk(k)))).replace('__CT__',JSON.stringify(ppB64u(ct))).replace('__IT__',String(IT));
      var url='javascript:'+encodeURIComponent(code);
      if(url.length>65000)alert('Закладка «'+bm.name+'» слишком длинная для Firefox ('+url.length+' символов) — сообщите разработчику');
      h+='<div class="card"><b>'+(ix+2)+'. '+esc(bm.name)+' — на панели будет называться «Tool '+(ix+1)+'»</b><p class="c"><a class="btn" style="background:'+bm.color+'" href="'+esc(url)+'" onclick="alert(\\'Не нажимайте здесь — перетащите кнопку на панель закладок Firefox.\\');return false;">Tool '+(ix+1)+'</a></p>'+
        '<p class="small">Перетащите кнопку на панель закладок (не видно — Ctrl+Shift+B). '+bm.how+'</p>'+
        '<details><summary class="small">Код для ручной вставки</summary><textarea readonly id="t'+ix+'">'+esc(url)+'</textarea><button onclick="var t=document.getElementById(\\'t'+ix+'\\');t.select();document.execCommand(\\'copy\\');this.textContent=\\'Скопировано\\'">Скопировать код</button></details></div>';
    });
    document.getElementById('out').innerHTML=h;
    document.getElementById('p1').value='';document.getElementById('p2').value='';
    m.textContent='Готово. Перетащите кнопки ниже на панель закладок.';
  },30);
};
</script>
</body></html>
'''
open('VMA - zakladki s parolem.html','w',encoding='utf-8').write(page)
print(len(page))
