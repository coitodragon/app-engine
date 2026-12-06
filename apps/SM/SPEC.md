# LNG Loadicator — SPEC

Android-приложение на app-engine (`apps/SM` в coitodragon/app-engine). Репозиторий `coitodragon/SM`, пакет `com.coito.lngload`, APK `LNGLoadicator.apk`.

## Задача
Резервный лодикатор LNGC CLEAN PLANET на телефоне: если CTMS/IAS/ShipManager недоступны или нужно быстро проверить цифры — уровни/замеры или кондиция SM (.LDP) → объёмы и массы, осадки, остойчивость (IS Code 2008) и прочность (SF/BM). Без интернета.

## Данные
- Таблицы — из ShipManager-88 судна (`INITDATA`), лежат в `app-data/ships.js` (repoAssets, 3.4 МБ).
- `ships.js` → `SHIPS_DATA[cp_sm].stab`: 48 танков (объём → LCG/TCG/VCG/инерция/замер, AE/FE, Imax, режим FSM), гидростатика 8 дифф. × 287 осадок, KN 9 × 55 × 8 углов, угол заливания, 322 шпангоута, накопленный вес порожнего, Бонжан 53 × 322, допускаемые SF/BM (15 переборок × море/порт), константы. Собирается `tools/build_stab.py <INITDATA> app-data/ships.js` (смещения — в handover проекта).
- Второй набор: CLEAN OCEAN по печатным таблицам (SGS 00061, H1 TMS FG-10) — только объёмы/массы.

## Метод (как SM, сверено с распечатками)
- Кондиция: вес = V·SG; ЦТ и инерция — по объёму из tank.tms. FSM по режиму из .LDP (@828, по умолчанию A): A = инерция·SG (0 пустой/100 %), M = Imax·SG всегда (даже пустой), Z = 0.
- Посадка — буклет стр.12: LCG = LCB(t) − t/LBP·(KG − KB(t)); Eq = осадка блока 0 при De = Δ·1.025/ρ. Крен = atan(TCG/GoM).
- GZ = KN − (KG+GGo)·sinθ − |TCG|·cosθ, сплайн; площади 0–30 Симпсон 3/8, 0–40/θf Симпсон 1/3.
- Погода IS 2.3 (A, Z, LWL из vessel.tms @63849; r по сплошному KG, T по GoM).
- Прочность: MAX(Num.) и MAX(Per.) по всем шпангоутам, допускаемые — интерполяция между переборками.
- Совпадает с SM (Huelva anch 06.12, Cond 06/22/39/85): веса, ЦТ, FSM всех 48 танков, осадки, KG, GoM, крен, GZ, критерии, погода (~0.5 % по площадям). SF у носа до ~150 т, BM у носа до ~5 % допускаемого — остаток.

## Экраны v3 (макет: https://claude.ai/artifact/WBqpbndR2z9PmYyuiby9D4)
Интерфейс на английском, русский — в Settings. Нижнее меню: Overview · Tanks · Radar · Report · Plan; ☰: Change log, Settings (язык, тема, копия, самопроверка), About.
- Overview: Draft & heel (Aft/Mean/Fore, Trim, Heel, Eq, Propeller %), Intact stability (GoM, KMT, KG, GM, GGo, LCG, TCG, IS ✓, weather ✓), Strength море/порт (SF/BM % и шп.), Displacement по группам SM, DWT reserve; детали — GZ, критерии, погода, таблица SF/BM с MAX(Num./Per.).
- Tanks: все 48 танков в группах SM (COT, WBT, FOT, DOT, GOT, LOT, FWT, ETC) + константы + ρ. Одна кнопка единиц на все танки: Volume m³ (по умолчанию) / Sounding m. Trim/Heel Corr с кнопкой-судном (BS/BH, P/S). SG — один раз на группу, у танка своя (янтарная). Невозможное (больше ёмкости, SG вне диапазона, замер вне таблицы) не принимается. Стрелка «назад» у поля — прежнее значение.
- Radar: дифферент/крен (кнопки-судна, «From condition»), уровни радара в мм → м³ с поправками, итог, «Apply volumes to the condition». Уровнемер Radar (CN) / Float (CF).
- Report: шапка Voy/From/To/By; PDF как у SM (Loading Plan I/II, Summary, GZ, Weather, SF/BM с графиками); Share; Save .LDP для SM; Open .LDP; груз до/после; сохранённые кондиции.
- Plan: несколько .LDP со статусом, таблица для Cargo Plan, «Open» = полная замена кондиции.

## Решения
- Тёмная тема по умолчанию (CCR ночью), светлая — в настройках.
- Предел налива 99 % — груз и балласт (пользователь, 06.12.2026).
- Дифферент: + на нос, − на корму; крен − на левый борт (как SM).
- Основа ввода — м³ (пользователь, трижды). Радар — мм.
- «Open» .LDP заменяет всю кондицию: объёмы, SG, FSM, константы, ρ, Trim/Heel Corr, Voy/From/To/By.
- Запись .LDP: шаблон 6 396 байт, меняются строки, FSM, SG, объёмы, константы (4-я группа), флаги V/N, ρ, Trim/Heel Corr. Круговая проверка: байт-в-байт, кроме флагов S→V. Первый файл проверить в SM на борту.
- Значения SG по группам: COT 0.40–0.50, WBT 1.000–1.030, FOT 0.85–1.01, DOT/GOT 0.80–0.92, LOT 0.85–0.95, FWT 0.99–1.03, ETC 0.80–1.10.
- Любое изменение — в журнал, стрелка «назад», отмена.
- PDF — встроенный генератор (без интернета), Download/LNG Loadicator.

## Не сделано
- Остаток прочности у носа (SF до ~150 т, BM ~5 %), max GZ 6.185 против 6.187.
- Прогиб корпуса (HOG) и Air draft. Damage stability (в SM пустая).
