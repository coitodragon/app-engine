# SPEC: Интервальный таймер (Android, app-engine)

## Что делает
Тот же таймер, что сайт https://coitodragon.github.io/Timer/, но приложением: пресеты, раунды/сеты, упражнения по раундам, история, «Продолжить тренировку» после вылета.

## Решения (06.12.2026)
- Один репозиторий `Timer`: сайт (index.html, sw.js — GitHub Pages) + `.github/workflows/build.yml` (APK/AAB, Release build-N).
- Страница приложения = index.html сайта без Google Fonts, manifest и иконок: `python3 apps/Timer/sync.py ../Timer/index.html`, затем `tools/gen.py apps/Timer ../Timer`. Шрифт в приложении — системный Roboto Condensed (без запросов в интернет).
- Голос — системный синтезатор Android (TTS, русский), `Android.speak/stop`. Звуки — WebAudio, без жеста (`setMediaPlaybackRequiresUserGesture(false)`). Громкость кнопками — медиа.
- Экран не гаснет, пока идёт тренировка (`Android.keepScreen`). При выключенном экране таймер не работает (нет фоновой службы) — по часам догоняет при возврате.
- «Назад»: во время тренировки — пауза, ещё раз — закрыть экран тренировки, на главном — выход.
- Данные: localStorage (`it.cfg`, `it.presets`, `it.hist`, `it.opt`, `it.live`). Копия «Сохранить/Загрузить копию» → Download/Timer/*.json; та же копия переносит пресеты и историю с сайта в приложение (история сливается).
- Пакет `com.coito.timer`, ключ `timer`, иконка: фон #111111, салатовое кольцо #B6F23A, белые стрелки.
