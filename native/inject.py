import shutil, pathlib
root = pathlib.Path('android/app/src/main')
pkg = root / 'java/com/gargolayt/autotap'
pkg.mkdir(parents=True, exist_ok=True)
for f in pathlib.Path('native/java').glob('*.java'):
    shutil.copy(f, pkg / f.name)
(root / 'res/xml').mkdir(parents=True, exist_ok=True)
shutil.copy('native/res/autotap_config.xml', root / 'res/xml/autotap_config.xml')
shutil.copy('native/res/autotap_strings.xml', root / 'res/values/autotap_strings.xml')
m = root / 'AndroidManifest.xml'
s = m.read_text()
if 'AutoTapService' not in s:
    s = s.replace('</application>', pathlib.Path('native/res/service.xml').read_text() + '\n</application>')
perms = '    <uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />\n'
if 'REQUEST_IGNORE_BATTERY' not in s:
    s = s.replace('<application', perms + '    <application', 1)
m.write_text(s)
print('nativo inyectado')
