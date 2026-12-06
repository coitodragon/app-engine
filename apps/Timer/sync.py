"""Timer page for the app = the site's index.html (repo Timer) without Google Fonts, web manifest and icons.
Run: python3 apps/Timer/sync.py ../Timer/index.html   (then tools/gen.py apps/Timer ../Timer)"""
import re, sys, pathlib
src = pathlib.Path(sys.argv[1]).read_text(encoding='utf-8')
out = []
for line in src.split('\n'):
    if re.search(r'fonts\.(googleapis|gstatic)\.com|rel="(manifest|icon|apple-touch-icon)"', line):
        continue
    out.append(line)
dst = pathlib.Path(__file__).parent / 'files/app/src/main/assets/index.html'
dst.write_text('\n'.join(out), encoding='utf-8')
print('synced', dst)
