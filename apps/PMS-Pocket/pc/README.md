# Кнопки Firefox: «PMS → телефон» и «PMS доска»

Закладка-скрипт (bookmarklet) для судового ПК: из открытой вкладки VMA читает `ism/ism_pms?...&expandall=yes&viewby=time...` (тот же запрос, что VMA Lover `web/harvesters/pms.js`), разбирает страницу (`parse.js`) и скачивает `pms_jobs.tsv` в формате VMA Lover (`__VMA_PMS_JOBS__`, 19 полей). Штамп в шапке: `PMS Pocket bookmark 1`.

- `parse.js` — разбор: строка периода (`a[href^=ism_pmsper]`), строка машины (`tr bgcolor=lightgrey`: имя, место = 8-я ячейка, ранги = span 9-й ячейки), строка работы (`tr bgcolor=white` с `ism_pmsact?id=`): флаги по картинкам critical/navigational/class_stamp → C/N/K, IN QUEUE = `img[title="IN QUEUE"]`, note = текст ячейки Job кроме div, статус = цвет ячейки Last Done (#fe9c00 warn, #ff0000 alarm), rhStatus = цвет Running Hours, desc ≤ 300 символов (br → пробел).
- `fetch.js` — общий запрос (`ppFetch`) и скачивание (`ppDownload`); `main.js` — плашка «PMS → телефон». Если VMA не раскрыла всё (на странице остались expand.gif), второй запрос со всеми `explist=timeN` (17 разделов: 7…3652 дня).
- `python3 build.py` → `bookmarklet.js`, `bookmarklet.url`; ссылку вставить в HTML установки.
- Проверено 17.12.2026 на сохранённой странице пользователя (703 работы): все поля совпали с выгрузкой VMA Lover, кроме дат/статусов, изменившихся за 8 дней. Реальную страницу в репо не класть.

## «PMS доска» (17.12.2026)
`board.js`: по нажатию на открытой VMA читает тот же ISM PMS (`fetch.js` → `ppFetch`, со страховкой explist) и рисует поверх страницы доску как в Trello: Overdue / This week / Next week / Week N (по 7 дней до выбранного срока 7/14/30/60/90), колонка Running hours (rhStatus warn/alarm без даты). Фильтры: ранги (чипы из данных), срок, IN QUEUE, поиск по словам/id. Настройки и отметки «opened» — localStorage VMA (`ppBoard1`). Вид «By week» / «By day» (`S.view`): по дням — колонка на каждый день, выбор недели (This week, Next week, Week N, All N d; `S.wk`), клик по заголовку недели раскладывает её по дням. Карточка — ссылка `/vma/ism/<href>` (ism_pmsact, страница работы с Done) в новой вкладке; Submit пользователь делает сам. Weekly — одна тёмная карточка → `batchweekly?vslid=` (Batch Reporting of Weekly Jobs). ↻ Refresh перечитывает VMA, ⬇ For phone — pms_jobs.tsv. Esc/Close — закрыть.

Сборка: `python3 build.py` → `out-download.{js,url}`, `out-board.{js,url}`; (`install.py` — старая страница без пароля, больше не выдаётся.) Выходные `out-*` в репо не кладутся.

## Закладки только с паролем (правило с 17.12.2026, просьба пользователя: «все закладки на будущее с паролем»)
- Пользователю выдаётся **только** `VMA - zakladki s parolem.html` (до 17.12 23:30 называлась «PMS Pocket - zakladki s parolem.html») (страница-замок). Голые `javascript:`-закладки и «kod knopki.txt» больше не выдавать. Новая закладка в будущем = добавить её в список `bms` в `lock/build_lock.py`.
- Как устроено (`lock/`): VMA по http → `crypto.subtle` нет, поэтому свой SHA-256 на чистом JS (`crypt.js`, сверен с hashlib). Ключ = SHA-256(соль‖пароль), затем 20000 раз SHA-256(ключ‖соль); проверка пароля = SHA-256(ключ‖"chk")[0..16]; шифр = XOR с SHA-256(ключ‖счётчик). Закладка (`stub.js`) показывает окно «Password», при верном пароле расшифровывает и выполняет код, при неверном — «Wrong password».
- Страница-замок шифрует в браузере пользователя (соль `crypto.getRandomValues`), пароль никуда не уходит. В ней лежит открытый код закладок, поэтому на судовом ПК её не оставлять.
- Сборка: `python3 build.py` (out-*.js) → `cd lock && python3 build_lock.py`.
- Ограничения: удаление закладки Firefox не запрещает (только политики администратора Windows). Исходники в публичном app-engine — пароль защищает закладку на ПК, а не секретность кода.

## «Work/Rest» (17.12.2026, v1 — только просмотр)
`workrest.js`: на открытой VMA рисует на весь экран часы работы и отдыха **всего экипажа за день** (число людей — из VMA, любое). Читает только GET `wrktme/crew_work_entries?when=YYYYMMDD&restrict_to=ok|notok|notcompleted` (список, ранг = первый td, розовая ссылка = не заполнено) и `wrktme/work_entry?showMessage=false&date_entry=…&marinerid=…&work_type=s|p` (`workhour[0..47]`, `#hasData`, `#date_entry`, `#marinerid`, `#comment`, `#isHoliday`, `workTypeSelection` + лимиты 270/300/320). 3 запроса параллельно, таймаут 45 с, один повтор. Другие адреса код не запрашивает (проверка в `get`). Ничего не пишет.
- Кнопки: ‹ дата ›, Sea/Port (каким VMA показывает пустые дни), ↻, «7 дней» (6 прошлых дней каждого → отдых за 7 дней), фильтры Все / Не заполнены / С замечаниями / Ошибки, имя → день человека в VMA (новая вкладка), Закрыть/Esc. Настройки — localStorage `wrz1`.
- Правила: отдых ≥ 10 ч/24 ч, ≥ 77 ч/7 дн, ≤ 2 периодов и один ≥ 6 ч (полночь склеивается), OPA 90 работа ≤ 15 ч, месяц ≥ 270 ч, праздник без «Holiday OT».
- Тест: `python3 build.py && python3 tests/test_workrest.py` (выдуманный экипаж 34/5/41 человек); `--real DIR` — на сохранённых страницах пользователя (только локально; проверено 17.12: 34 человека, часы ACO совпали).
- Дальше (v2): запись — POST `/vma/worktime/handle_work_time.jsp` (action=check → save, hours, type=entry, date_entry, work_type, comment, marinerid, msid, vslid, hasMLCViolations), после save перечитать день, ✓ только при совпадении; save вслепую не повторять.
