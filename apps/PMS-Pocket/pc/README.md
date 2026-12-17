# Кнопка Firefox «PMS → телефон»

Закладка-скрипт (bookmarklet) для судового ПК: из открытой вкладки VMA читает `ism/ism_pms?...&expandall=yes&viewby=time...` (тот же запрос, что VMA Lover `web/harvesters/pms.js`), разбирает страницу (`parse.js`) и скачивает `pms_jobs.tsv` в формате VMA Lover (`__VMA_PMS_JOBS__`, 19 полей). Штамп в шапке: `PMS Pocket bookmark 1`.

- `parse.js` — разбор: строка периода (`a[href^=ism_pmsper]`), строка машины (`tr bgcolor=lightgrey`: имя, место = 8-я ячейка, ранги = span 9-й ячейки), строка работы (`tr bgcolor=white` с `ism_pmsact?id=`): флаги по картинкам critical/navigational/class_stamp → C/N/K, IN QUEUE = `img[title="IN QUEUE"]`, note = текст ячейки Job кроме div, статус = цвет ячейки Last Done (#fe9c00 warn, #ff0000 alarm), rhStatus = цвет Running Hours, desc ≤ 300 символов (br → пробел).
- `main.js` — запрос, плашка, скачивание. Если VMA не раскрыла всё (на странице остались expand.gif), второй запрос со всеми `explist=timeN` (17 разделов: 7…3652 дня).
- `python3 build.py` → `bookmarklet.js`, `bookmarklet.url`; ссылку вставить в HTML установки.
- Проверено 17.12.2026 на сохранённой странице пользователя (703 работы): все поля совпали с выгрузкой VMA Lover, кроме дат/статусов, изменившихся за 8 дней. Реальную страницу в репо не класть.
