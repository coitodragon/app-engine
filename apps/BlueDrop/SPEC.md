# BlueDrop — SPEC

Файлы по Bluetooth между своим телефоном (Android, Samsung) и своим ПК (Windows), в обе стороны, без интернета.
Репозиторий релизов: `coitodragon/BlueDrop`. Пакет `com.coito.bluedrop`, ключ `bluedrop`, цвет `#1F4FD1`.

## Что делает
- Телефон → ПК: «Отправить на ПК», «Фото и видео», «Поделиться → BlueDrop» из любого приложения.
- ПК → телефон: перетащить файлы в окно (или выбрать). Телефон принимает при погасшем экране.
- Полученное: телефон — `Download/BlueDrop`, ПК — `Загрузки\BlueDrop` (одинаковые имена → «имя (2)»).
- Только свои устройства: первый раз 6-значный код с экрана ПК (2 мин, 5 попыток), дальше ключ пары. Чужие соединения закрываются до данных.

## Протокол v1 (Proto.java = desktop/helper/Proto.cs)
- RFCOMM, UUID `f6c85c48-9a01-44b9-b579-eb4f8834fbf6`, имя SDP «BlueDrop». Кадр: u32 BE длина + тело (≤ 256 КБ).
- Сопряжение (телефон — клиент, ПК показывает код): ECDH P-256 (SPKI), Z = SHA-256(raw secret), salt = nc‖ns;
  подтверждение HMAC(HKDF(Z,"BlueDrop confirm v1"), "C"/"S"‖код‖pubC‖pubS‖idC‖idS); ключ пары K = HKDF(Z,"BlueDrop pair v1").
  Отпечаток = SHA-256("BlueDrop fp"‖K)[0..8], показывается на обоих устройствах.
- Сессия: hello(nc) → chal(ns, HMAC_K "S1") → auth(HMAC_K "C1") → ключи по направлениям HKDF(K, nc‖ns, "BlueDrop session v1", 64),
  AES-256-GCM, nonce = счётчик. Отправитель всегда клиент: files → file → go → данные (48 КБ) → end → got … bye.
- Проверено: Java ↔ C# (сопряжение, неверный код, передача в обе стороны, чужой ключ отклонён), helper целиком через TCP-режим.

## Android
- `BlueService` — foreground `connectedDevice`, сервер RFCOMM (secure, только сопряжённые), задачи отправки/сопряжения, partial wakelock на время передачи, уведомления (фон / прогресс + «Остановить» / «Получено»).
- `Store` — id устройства, доверенные ПК (ключ зашифрован Android Keystore AES-GCM), настройки, последние 40 файлов.
- `BootReceiver` — после перезагрузки/обновления снова включает приём.
- Сопряжение ОС (Windows «Добавить устройство») нужно один раз; поиск устройств не используется (нет BLUETOOTH_SCAN).

## Windows
- Electron (`desktop/main.js`, `preload.js`) + `BlueDropHelper.exe` (.NET 8, self-contained): Winsock AF_BTH, SDP через WSASetService, ключи через DPAPI (`%APPDATA%\BlueDrop\bluedrop.json`).
- Трей, автозапуск со свёрнутым окном, «Работать при выключенном мониторе» = запрет сна (powerSaveBlocker); во время передачи сон запрещён всегда.
- Сборка: gen.py с `"desktop"` в app.json → jobs build + windows + release (один релиз: APK, AAB, Setup.exe, Portable.exe).

## Решения без пользователя
- «Спрашивать перед приёмом» не сделано: принимают только от доверенных, без вопроса (как Quick Save у LocalSend).
- Пара — между одним телефоном и несколькими ПК (и наоборот); «основное» устройство выбирается.
- Без подписи кода на Windows → SmartScreen: «Подробнее» → «Выполнить в любом случае».

## Не сделано / идеи
- Автообновление ПК-версии; отмена одного файла из пачки; передача папок.
