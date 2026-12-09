# PMS Pocket — SPEC

Офлайн-планер PMS для старшего помощника (LNG CLEAN PLANET, VMA vslid 622). Источник: выгрузка VMA Lover.

## Данные
- Импорт: «Выбрать файлы» → `pms_jobs.tsv` (VMA Lover → Planner → PMS → Read from VMA; `Data\Planner`) и `planner.json` (звёздочки `pms.key`, переносы `pms.rescheduled`). Можно оба сразу, порядок любой.
- Хранится в localStorage: `pp.jobs` (строки без href/lastReport), `pp.meta` (дата чтения VMA), `pp.state` (★, переносы, план, часы, отметки «сделано», ранги, сводка). Копия состояния — Download/PMS Pocket/*.json.
- Реальные данные VMA в репозиторий не кладём.

## Правила
- due = lastDone + dueDays; окно с lastDone + warnDays; перенос из planner.json действует, пока lastDone не изменился.
- Weekly с самым частым общим lastDone = одна «пачка» (закрывать в VMA только пачкой). Отметка одной weekly — с предупреждением. Выбившиеся из пачки показываются отдельно.
- «Мои» = ранги из настроек (по умолчанию C/O, ACO) + все ★. IN QUEUE не считается просрочкой.
- Отметка «Сделано» на телефоне = список «внести в VMA»; снимается сама, когда новая выгрузка показывает новую дату.
- Интерфейс на английском (10.12, по просьбе пользователя); поиск понимает и русские слова.
- **Enclosed space entry** (замкнутое пространство): W.B.T, cofferdam, trunk tank, void space, chain locker, FPK/APK, duct keel, double bottom; любые танки с «internal»; не считаются vent/valve/pump/fan/motor/light/sounding/external/megger/alarm/sensor/gauge. На реальной выгрузке — 38 работ. Подсветка снаружи: фиолетовый ярлык ENCLOSED SPACE в списках и на доске, счётчик в шапке «Недели», раздел «Enclosed space entries · next 30 days», счётчик в колонке доски, фильтр в поиске, строка в утренней сводке за 14/3/0 дней, памятка в карточке (permit, ventilation, gas test, standby, terminal approval).
- Прочие пометки: наверху, порт/якорь, погода (Deck/Hull). Часы по типу работы, можно поправить в карточке.

## Экраны
Неделя (просрочено, пачка weekly, ★ ≤30 дней, срок ≤7 дней, моточасы) · Доска (колонки: Просрочено + 14 дней; работа в колонке срока или плана) · Поиск (рус→англ синонимы, фильтры) · Мои ★ · карточка работы (окно, план на день, часы, ★, сделано) · меню (импорт, ранги, сводка, копия, стереть).

## Уведомление
Одна утренняя сводка (по умолчанию 07:30): страница считает тексты на 21 день вперёд → `Android.setDigests` → `DigestReceiver` (AlarmManager.setWindow, 15 мин окно, без точных будильников) + BOOT_COMPLETED.

## Сборка и обновление
Исходники в app-engine `apps/PMS-Pocket`. Репозиторий сборки `coitodragon/PMS-Pocket` (приватный): build.yml + PRIVACY.md (gen.py). APK публикуется в `coitodragon/coitodragon-apps`, релиз `pms-pocket` (секрет `RELEASES_TOKEN`), обновление читает `PMSPocket.apk.version` оттуда (app.json `releaseRepo`/`releaseTag`, движок 1.1.0).
Ссылка для установки: https://github.com/coitodragon/coitodragon-apps/releases/download/pms-pocket/PMSPocket.apk

## Дальше
Авторазложение с предпросмотром, дни рейса (море/якорь/терминал), черновик переноса, моточасы (нужна страница VMA), запчасти (Spare Cases / Inventory).
