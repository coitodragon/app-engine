#!/usr/bin/env python3
"""app-engine generator: apps/<app>/app.json + apps/<app>/files + engine/ -> one build.yml (+ PRIVACY.md).

usage: python3 tools/gen.py <app-dir> <out-repo-dir>        # writes .github/workflows/build.yml and PRIVACY.md
       python3 tools/gen.py <app-dir> <out-dir> --tree       # writes the plain project tree (for checks)
"""
import json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ENGINE = os.path.join(ROOT, 'engine')
VERSION = open(os.path.join(ROOT, 'VERSION')).read().strip()
IND = ' ' * 10


def read(p):
    with open(p, encoding='utf-8') as f:
        return f.read()


def fill(s, m):
    for k, v in m.items():
        s = s.replace('{{' + k + '}}', v)
    left = re.findall(r'\{\{[A-Z_]+\}\}', s)
    if left:
        raise SystemExit('unfilled placeholders: %s' % left)
    return s


def xml_esc(s):
    return s.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;').replace('"', '&quot;')


def project(app_dir):
    cfg = json.loads(read(os.path.join(app_dir, 'app.json')))
    pkg = cfg['package']
    jdir = 'app/src/main/java/' + pkg.replace('.', '/') + '/'
    files = {}

    # 1. the app's own files, verbatim
    fdir = os.path.join(app_dir, 'files')
    for base, _, names in os.walk(fdir):
        for n in names:
            p = os.path.join(base, n)
            files[os.path.relpath(p, fdir).replace(os.sep, '/')] = read(p)

    # 2. engine Java (package substituted)
    for n in sorted(os.listdir(os.path.join(ENGINE, 'java'))):
        files[jdir + n] = read(os.path.join(ENGINE, 'java', n)).replace('__PKG__', pkg)

    # 3. engine.js + config, injected into index.html right after <head>
    ip = 'app/src/main/assets/index.html'
    html = files[ip]
    conf = {k: cfg[k] for k in ('name', 'lang', 'tagline', 'data', 'permissions', 'author', 'email', 'color') if k in cfg}
    conf['color'] = cfg.get('color', cfg['barColor'])
    conf['permissions'] = [{'name': x['name'], 'why': x['why'], **({'github': True} if x.get('github') else {})}
                           for x in cfg['permissions']]
    js = read(os.path.join(ENGINE, 'web', 'engine.js'))
    inject = ('<script>/* app-engine %s */window.APP_CONFIG=%s;</script>\n<script>\n%s</script>\n'
              % (VERSION, json.dumps(conf, ensure_ascii=False), js))
    if '</script' in json.dumps(conf):
        raise SystemExit('config must not contain </script')
    m = re.search(r'<head[^>]*>\n?', html)
    if not m:
        raise SystemExit('index.html has no <head>')
    files[ip] = html[:m.end()] + inject + html[m.end():]

    # 4. gradle + manifest + resources
    T = lambda n: read(os.path.join(ENGINE, 'templates', n))
    files['build.gradle'] = T('build.gradle')
    files['gradle.properties'] = T('gradle.properties')
    files['settings.gradle'] = fill(T('settings.gradle'), {'ROOT_PROJECT': cfg['rootProject']})
    files['app/build.gradle'] = fill(T('app.build.gradle'), {'PKG': pkg, 'VERSION_PREFIX': cfg['versionPrefix']})
    # Optional: publish the APK to a shared public downloads repo (one fixed release tag per app),
    # so the source repo can stay private. The updater then reads <apk>.version from that release.
    if cfg.get('releaseTag'):
        rr, rt = release_target(cfg)
        g = files['app/build.gradle']
        line = "resValue 'string', 'gh_repo', (System.getenv('GITHUB_REPOSITORY') ?: '')"
        if line not in g:
            raise SystemExit('app.build.gradle: gh_repo line not found')
        files['app/build.gradle'] = g.replace(line, "resValue 'string', 'gh_repo', '%s'\n        resValue 'string', 'release_tag', '%s'" % (rr, rt))
    perms = []
    for x in cfg['permissions']:
        if x.get('github') or not x.get('perm'):
            continue  # INTERNET / installer are in the template
        extra = ' android:maxSdkVersion="%d"' % x['maxSdk'] if x.get('maxSdk') else ''
        perms.append('    <uses-permission android:name="%s"%s />' % (x['perm'], extra))
    for p in cfg.get('extraPermissions', []):
        extra = ' android:maxSdkVersion="%d"' % p['maxSdk'] if p.get('maxSdk') else ''
        perms.append('    <uses-permission android:name="%s"%s />' % (p['perm'], extra))
    files['app/src/main/AndroidManifest.xml'] = fill(T('AndroidManifest.xml'), {
        'PERMISSIONS': '\n'.join(perms),
        'QUERIES': cfg.get('queriesXml', ''),
        'LABEL': xml_esc(cfg['name']),
        'ICON': cfg.get('icon', '@mipmap/ic_launcher'),
        'APP_ATTRS': ''.join('        android:%s="%s"\n' % (k, v) for k, v in cfg.get('appAttrs', {}).items()),
        'INTENT_FILTERS': cfg.get('intentFiltersXml', ''),
        'APP_XML': cfg.get('appXml', ''),
    })
    files['app/src/play/AndroidManifest.xml'] = T('play.AndroidManifest.xml')
    files['app/src/main/res/values/engine.xml'] = fill(T('engine.xml'), {'BAR_COLOR': cfg['barColor'], 'APK': cfg['apk']})
    return cfg, files


def release_target(cfg):
    rr = cfg.get('releaseRepo', 'coitodragon/coitodragon-apps')
    rt = cfg['releaseTag']
    if not re.match(r'^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$', rr) or not re.match(r'^[a-z0-9][a-z0-9-]{0,40}$', rt):
        raise SystemExit('bad releaseRepo / releaseTag')
    return rr, rt


PUBLISH = '''
      - name: Publish to {{REL_REPO}} (release {{REL_TAG}})
        env:
          GH_TOKEN: ${{ secrets.RELEASES_TOKEN }}
          REL_REPO: {{REL_REPO}}
          REL_TAG: {{REL_TAG}}
          RUN: ${{ github.run_number }}
        run: |
          if [ -z "$GH_TOKEN" ]; then
            echo "::error::Secret RELEASES_TOKEN is missing (fine-grained token with Contents read/write on $REL_REPO). GitHub: Settings -> Secrets and variables -> Actions."
            exit 1
          fi
          printf '%s\\n' "$RUN" > "$APK.version"
          if ! gh release view "$REL_TAG" -R "$REL_REPO" > /dev/null 2>&1; then
            gh release create "$REL_TAG" -R "$REL_REPO" --title "{{NAME}}" --notes "{{NAME}}" --latest=false
          fi
          # APK and checksum first, the version file last: phones see the new number only when the files are there
          gh release upload "$REL_TAG" -R "$REL_REPO" "$APK" "$APK.sha256" --clobber
          gh release upload "$REL_TAG" -R "$REL_REPO" "$APK.version" --clobber
          gh release edit "$REL_TAG" -R "$REL_REPO" --title "{{NAME}}" --notes "{{NAME}} build $RUN. Download: https://github.com/$REL_REPO/releases/download/$REL_TAG/$APK"
          echo "Published: https://github.com/$REL_REPO/releases/download/$REL_TAG/$APK (build $RUN)"
'''


def heredoc_tag(path):
    return 'EOF_' + re.sub(r'[^A-Z0-9]', '_', path.upper())


def build_yml(cfg, files):
    dirs = sorted({os.path.dirname(p) for p in files if os.path.dirname(p)})
    out = [IND + 'mkdir -p ' + ' '.join(dirs)]
    for p in sorted(files):
        tag = heredoc_tag(p)
        body = files[p]
        if not body.endswith('\n'):
            body += '\n'
        if re.search(r'^\s*' + tag + r'\s*$', body, re.M):
            raise SystemExit('heredoc tag inside ' + p)
        out.append(IND + "cat > %s <<'%s'" % (p, tag))
        out.extend((IND + l) if l.strip() else '' for l in body[:-1].split('\n'))
        out.append(IND + tag)
    apk = cfg['apk']
    y = fill(read(os.path.join(ENGINE, 'templates', 'build.yml')).replace('{{FILES}}', '@@FILES@@').replace('{{REPO_ASSETS}}', '@@REPO_ASSETS@@'), {
        'NAME': cfg['workflowName'], 'ENGINE_VERSION': VERSION, 'APK': apk, 'AAB': apk[:-4] + '.aab',
        'KEY_ALIAS': cfg['keyAlias'], 'EXPECTED_CERT': cfg['expectedCert'], 'ARTIFACT': apk[:-4],
    })
    y = y.replace('@@FILES@@', '\n'.join(out)).replace('@@REPO_ASSETS@@', '{{REPO_ASSETS}}')
    # Large data files (over the 500 KB workflow limit) live in the app repository and are copied into the project.
    ra = cfg.get('repoAssets') or []
    step = ''
    if ra:
        step = ('\n      - uses: actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683 # v4.2.2\n'
                '        with:\n          path: _repo\n\n'
                '      - name: Copy data files from the repository\n        run: |\n')
        for x in ra:
            step += IND + 'mkdir -p "$(dirname %s)" && cp "_repo/%s" "%s" && ls -l "%s"\n' % (x['to'], x['from'], x['to'], x['to'])
        step += IND + 'rm -rf _repo\n'
    y = y.replace('{{REPO_ASSETS}}', step)
    if cfg.get('releaseTag'):
        rr, rt = release_target(cfg)
        y = y.rstrip('\n') + '\n' + fill(PUBLISH, {'REL_REPO': rr, 'REL_TAG': rt, 'NAME': cfg['workflowName']})
    return y


def privacy_md(cfg):
    ru = cfg.get('lang') == 'ru'
    L = []
    if ru:
        L += ['# Политика конфиденциальности — %s' % cfg['name'], '',
              'Разработчик: %s. Приложение сделано по принципам app-engine: данные на устройстве, без рекламы и трекеров.' % cfg['author'], '',
              '## Что собирается', '', 'Ничего. Нет аккаунтов, рекламы, аналитики, трекеров. Мы не получаем, не храним и не продаём ваши данные.', '',
              '## Где ваши данные', '']
    else:
        L += ['# Privacy policy — %s' % cfg['name'], '',
              'Developer: %s. Built on app-engine principles: data stays on the device, no ads, no trackers.' % cfg['author'], '',
              '## What is collected', '', 'Nothing. No accounts, ads, analytics or trackers. We do not receive, store or sell your data.', '',
              '## Where your data lives', '']
    L += ['- ' + d for d in cfg['data']] + ['']
    L += ['## Разрешения' if ru else '## Permissions', '']
    L += ['- **%s** — %s' % (x['name'], x['why']) for x in cfg['permissions']] + ['']
    if ru:
        L += ['## Интернет', '', 'Версия с GitHub обращается только к github.com, чтобы проверить и скачать обновление. Версия для Google Play интернетом не пользуется.', '',
              '## Удаление данных', '', 'Удаление приложения стирает его данные с телефона. Фото и файлы в общих папках (Pictures, Download, Music) остаются, их можно удалить вручную.', '',
              '## Связь', '', 'Вопросы и идеи: раздел Issues этого репозитория.', '']
    else:
        L += ['## Internet', '', 'The GitHub build contacts only github.com to check for and download updates. The Google Play build does not use the internet.', '',
              '## Deleting data', '', 'Uninstalling erases the app data on the phone. Photos and files in shared folders (Pictures, Download, Music) stay; delete them manually if needed.', '',
              '## Contact', '', 'Questions and ideas: the Issues section of this repository.', '']
    return '\n'.join(L)


def main():
    app_dir, out = sys.argv[1], sys.argv[2]
    cfg, files = project(app_dir)
    if '--tree' in sys.argv:
        for p, s in files.items():
            fp = os.path.join(out, p)
            os.makedirs(os.path.dirname(fp), exist_ok=True)
            with open(fp, 'w', encoding='utf-8') as f:
                f.write(s)
        print('tree:', len(files), 'files')
        return
    os.makedirs(os.path.join(out, '.github/workflows'), exist_ok=True)
    y = build_yml(cfg, files)
    with open(os.path.join(out, '.github/workflows/build.yml'), 'w', encoding='utf-8') as f:
        f.write(y)
    with open(os.path.join(out, 'PRIVACY.md'), 'w', encoding='utf-8') as f:
        f.write(privacy_md(cfg))
    print('%s: build.yml %d bytes, %d files' % (cfg['name'], len(y.encode()), len(files)))


if __name__ == '__main__':
    main()
