# Кнопки Firefox: «PMS → телефон» и «PMS доска»

Закладка-скрипт (bookmarklet) для судового ПК: из открытой вкладки VMA читает `ism/ism_pms?...&expandall=yes&viewby=time...` (тот же запрос, что VMA Lover `web/harvesters/pms.js`), разбирает страницу (`parse.js`) и скачивает `pms_jobs.tsv` в формате VMA Lover (`__VMA_PMS_JOBS__`, 19 полей). Штамп в шапке: `PMS Pocket bookmark 1`.

- `parse.js` — разбор: строка периода (`a[href^=ism_pmsper]`), строка машины (`tr bgcolor=lightgrey`: имя, место = 8-я ячейка, ранги = span 9-й ячейки), строка работы (`tr bgcolor=white` с `ism_pmsact?id=`): флаги по картинкам critical/navigational/class_stamp → C/N/K, IN QUEUE = `img[title="IN QUEUE"]`, note = текст ячейки Job кроме div, статус = цвет ячейки Last Done (#fe9c00 warn, #ff0000 alarm), rhStatus = цвет Running Hours, desc ≤ 300 символов (br → пробел).
- `fetch.js` — общий запрос (`ppFetch`) и скачивание (`ppDownload`); `main.js` — плашка «PMS → телефон». Если VMA не раскрыла всё (на странице остались expand.gif), второй запрос со всеми `explist=timeN` (17 разделов: 7…3652 дня).
- `python3 build.py` → `bookmarklet.js`, `bookmarklet.url`; ссылку вставить в HTML установки.
- Проверено 17.12.2026 на сохранённой странице пользователя (703 работы): все поля совпали с выгрузкой VMA Lover, кроме дат/статусов, изменившихся за 8 дней. Реальную страницу в репо не класть.

## «PMS доска» (17.12.2026)
`board.js`: по нажатию на открытой VMA читает тот же ISM PMS (`fetch.js` → `ppFetch`, со страховкой explist) и рисует поверх страницы доску как в Trello: Overdue / This week / Next week / Week N (по 7 дней до выбранного срока 7/14/30/60/90), колонка Running hours (rhStatus warn/alarm без даты). Фильтры: ранги (чипы из данных), срок, IN QUEUE, поиск по словам/id. Настройки и отметки «opened» — localStorage VMA (`ppBoard1`). Вид «By week» / «By day» (`S.view`): по дням — колонка на каждый день, выбор недели (This week, Next week, Week N, All N d; `S.wk`), клик по заголовку недели раскладывает её по дням. Карточка — ссылка `/vma/ism/<href>` (ism_pmsact, страница работы с Done) в новой вкладке; Submit пользователь делает сам. Weekly — одна тёмная карточка → `batchweekly?vslid=` (Batch Reporting of Weekly Jobs). ↻ Refresh перечитывает VMA, ⬇ For phone — pms_jobs.tsv. Esc/Close — закрыть.

Сборка: `python3 build.py` → `out-download.{js,url}`, `out-board.{js,url}`; `python3 install.py` → `PMS Pocket - knopki Firefox.html` (обе кнопки + код для ручной вставки). Выходные `out-*` в репо не кладутся.
