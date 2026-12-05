# app-engine

Общий движок Android-приложений (WebView + один `build.yml`). Правка один раз → все приложения.

## Что даёт движок
- **Защита**: WebView только локальная страница, без доступа к файлам и content://, ссылки https открываются в браузере; release-подпись из Secrets, проверка EXPECTED_CERT, actions на SHA, ключ удаляется после сборки.
- **Автообновление** (схема не менялась): `Updater.java` + `ApkProvider.java`, Release `build-N`, SHA-256, проверка пакета/версии/подписи, системный установщик.
- **Плашка обновления, тосты, экран «О приложении»** (`engine/web/engine.js`): принципы, конфиденциальность, разрешения с объяснением, версия, связь, кнопка «Проверить обновления».
- **targetSdk 36 / compileSdk 36**, AGP 8.10.1, Gradle 8.11.1, Java 17. Edge-to-edge (Android 15+) и новая кнопка «Назад» (Android 16) в `EngineActivity`.
- **Две сборки за раз**: `github` — APK с автообновлением; `play` — AAB для Google Play (без автообновления, без интернета и разрешения на установку).
- `PRIVACY.md` в каждом репозитории — ссылка для карточки магазина.

## Устройство
```
engine/java/       EngineActivity, Updater, ApkProvider (package подставляется)
engine/web/        engine.js (вставляется в начало <head> index.html)
engine/templates/  gradle, манифест, build.yml
apps/<repo>/       app.json (имя, пакет, ключ, политика, разрешения) + files/ (index.html, MainActivity, иконки)
tools/gen.py       сборщик: apps/<repo> → <repo>/.github/workflows/build.yml + PRIVACY.md
```

## Приложение на движке
- `MainActivity extends EngineActivity`, `createBridge()` возвращает `class Bridge extends EngineBridge` со своими методами.
- В странице: `Engine.about()`, `Engine.toast(t)`, `Engine.checkUpdate(true)`, `Engine.build()`. Своё `window.handleBack()` по-прежнему работает.

## Обновить движок во всех приложениях
```
python3 tools/gen.py apps/Lifting-gear ../Lifting-gear   # и так для каждого
tools/javacheck.sh <tree> <package>   # Java против заглушек (tree: gen.py ... --tree)
python3 tools/jscheck.py <index.html> # node --check
```
Затем коммит build.yml в репозиторий приложения → Actions → Release → плашка на телефонах.
Версия движка — файл `VERSION`, пишется в шапку build.yml.
