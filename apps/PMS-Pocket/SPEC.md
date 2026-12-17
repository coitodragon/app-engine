# PMS Pocket — SPEC

Офлайн-планер PMS для старшего помощника (LNG CLEAN PLANET, VMA vslid 622). Источник: выгрузка VMA Lover.

## Данные
- **Без VMA Lover (17.12):** закладка Firefox «PMS → телефон» (`pc/`) на открытой VMA скачивает `pms_jobs.tsv` того же формата (штамп `PMS Pocket bookmark 1`). Звёзды тогда только с телефона (planner.json не нужен).
- Импорт: «Выбрать файлы» → `pms_jobs.tsv` (VMA Lover → Planner → PMS → Read from VMA; `Data\Planner`) и `planner.json` (звёздочки `pms.key`, переносы `pms.rescheduled`). Можно оба сразу, порядок любой.
- **Автоподхват (17.12):** файл, присланный по Bluetooth, подхватывается сам. При открытии/возврате в приложение `Android.scanDownloads(autoMtime)` ищет в Download, Download/Bluetooth, Download/Quick Share, Download/Nearby Share, /Bluetooth самый новый `pms_jobs*.tsv` и `planner*.json` новее прошлого раза → `onAutoFiles`. TSV с тем же или более старым временем чтения VMA пропускается. Нужен доступ «All files access» (MANAGE_EXTERNAL_STORAGE, Android 11+), кнопка Allow на стартовом экране и в меню, выключатель там же (`ST.auto`). Без доступа — можно нажать на файл в уведомлении Bluetooth / My Files / «Поделиться»: intent VIEW/SEND/SEND_MULTIPLE (tsv, text/plain, json, octet-stream) → `onFilesPicked`.
- Хранится в localStorage: `pp.jobs` (строки без href/lastReport), `pp.meta` (дата чтения VMA), `pp.state` (★, переносы, план, часы, отметки «сделано», ранги, сводка). Копия состояния — Download/PMS Pocket/*.json.
- Реальные данные VMA в репозиторий не кладём.

## Правила
- due = lastDone + dueDays; окно с lastDone + warnDays; перенос из planner.json действует, пока lastDone не изменился.
- Weekly с самым частым общим lastDone = одна «пачка» (закрывать в VMA только пачкой). Отметка одной weekly — с предупреждением. Выбившиеся из пачки показываются отдельно.
- «Мои» = ранги из настроек (по умолчанию C/O, ACO) + все ★. IN QUEUE не считается просрочкой.
- Отметка «Сделано» на телефоне = список «внести в VMA»; снимается сама, когда новая выгрузка показывает новую дату.
- Интерфейс на английском (10.12, по просьбе пользователя); поиск понимает и русские слова.
- **Enclosed space entry** (замкнутое пространство): W.B.T, cofferdam, trunk tank, void space, chain locker, FPK/APK, duct keel, double bottom; любые танки с «internal»; не считаются vent/valve/pump/fan/motor/light/sounding/external/megger/alarm/sensor/gauge. На реальной выгрузке — 38 работ. Подсветка снаружи: фиолетовый ярлык ENCLOSED SPACE в списках и на доске, счётчик в шапке «Недели», раздел «Enclosed space entries · next 30 days», счётчик в колонке доски, фильтр в поиске, строка в утренней сводке за 14/3/0 дней, памятка в карточке (permit, ventilation, gas test, standby, terminal approval).
- **Permit to Work** (по handover «Safety Manual, CP11 и Permit to Work», SM Rev17 5.1): каждой работе по названию/типу присваиваются пермиты — P1 enclosed space (38 работ), P1A bow thruster room (9), P1b azipod (0 на этом судне), P4 electrical isolation (megger, breaker, switchboard, carbon brush, Electrical/ECR overhaul/clean — 496, у C/O 54), P5a work aloft (антенны, wind indicator, radar retracting mast, flame screens, mast whistle — 9), P5b overside, P7 diving, P8 pressurized system (pressure/hydrostatic/leak test, relief/safety valves — 67), P10 lifting (load tests — 6), P11 elevator (10), P12 system isolation для Critical с overhaul/open/replace (5, + CERA). Hot work (2A/2B), cold work (3), basket (9) автоматически не ставятся. Показ: цветные ярлыки P-кода в списках и на доске, счётчики пермитов в колонке доски, раздел «Permits to work · next 14 days» с чипами → поиск по пермиту, фильтр «Needs permit», в карточке — Authorization / Issued by / Company и общие правила 5.1.1, в утренней сводке «Permits today».
- Прочие пометки: порт/якорь, погода (Deck/Hull). Пометка «aloft» по словам crane/davit/radar убрана (заменена на P5a). Часы по типу работы, можно поправить в карточке.

- **Trello (17.12):** в карточке работы «→ Trello», на экране weekly-пачки «→ Trello (one card for the batch)». `Android.shareTrello(name,text)` → ACTION_SEND text/plain c EXTRA_SUBJECT/EXTRA_TEXT в пакет `com.trello` (окно «Add card», Trello хранит офлайн); нет Trello → общее меню «Поделиться». Отметка `ST.trello[id]` = дата, кнопка становится «Send to Trello again». **Отдельные карточки (17.12):** у разделов «Недели» (план на сегодня, просрочено, замкнутые, ★, 7 дней, моточасы) кнопка «→ Trello · N new cards», на экране пачки «a card for each job»: очередь `TQ` — Trello «Add card» по одной работе, после возврата в приложение (`onResumeApp` → `trResume`) через 1,5 с открывается следующая, синяя плашка «Trello k of N · Stop». Повторно: если часть уже отправлена — экран «Only new · k» / «All again · N» (`trelloMany` → `trStart`). На «Доске» у каждой колонки дня своя кнопка «→ Trello» (пачка на день). Trello на телефоне имеет 2 цели «Поделиться»: «Добавить карточку» (новая) и «Добавить на карточку» (комментарий в существующую — так вышло 17.12 21:07). `Android.trelloTargets()` (нужен `<queries>` com.trello в app.json) → JS выбирает новую карточку по имени/подписи (`TR_BAD`/`TR_GOOD`), `shareTrello(name,text,cls)` → setClassName; в меню блок TRELLO для ручного выбора (`ST.trelloCls`). Функция для пачки — `trelloBatch()` (не путать с `batchCard()` — карточка пачки на «Неделе»).

## Экраны
Неделя (просрочено, пачка weekly, ★ ≤30 дней, срок ≤7 дней, моточасы) · Доска (колонки: Просрочено + 14 дней; работа в колонке срока или плана) · Поиск (рус→англ синонимы, фильтры) · Мои ★ · карточка работы (окно, план на день, часы, ★, сделано) · меню (импорт, ранги, сводка, копия, стереть).

## Уведомление
Одна утренняя сводка (по умолчанию 07:30): страница считает тексты на 21 день вперёд → `Android.setDigests` → `DigestReceiver` (AlarmManager.setWindow, 15 мин окно, без точных будильников) + BOOT_COMPLETED.

## Сборка и обновление
Исходники в app-engine `apps/PMS-Pocket`. Репозиторий сборки `coitodragon/PMS-Pocket` (приватный): build.yml + PRIVACY.md (gen.py). APK публикуется в `coitodragon/coitodragon-apps`, релиз `pms-pocket` (секрет `RELEASES_TOKEN`), обновление читает `PMSPocket.apk.version` оттуда (app.json `releaseRepo`/`releaseTag`, движок 1.1.0).
Ссылка для установки: https://github.com/coitodragon/coitodragon-apps/releases/download/pms-pocket/PMSPocket.apk

## Дальше
- (сделано 17.12) Кнопки Firefox «PMS → телефон» и «PMS доска» (доска как Trello поверх VMA, клик → страница работы для Submit) — `pc/` (README там).
Авторазложение с предпросмотром, дни рейса (море/якорь/терминал), черновик переноса, моточасы (нужна страница VMA), запчасти (Spare Cases / Inventory).
