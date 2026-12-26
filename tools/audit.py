"""Audit skins on E2TV emulator (port 5570) via python tools/audit.py <output> [skins|*] [size indices 0..6 = 70..130 %] [windows|*] [images 0|1|2 for large tools/previews.py captures]

Requires a debug build with the channel list open. Print summary and write details to <output>/report.txt.
"""
import collections, os, shutil, subprocess, sys, time
sys.stdout.reconfigure(encoding='utf-8')
out = sys.argv[1]; spec = ';'.join((sys.argv[2:] + ['*', '1,3,5', '*', '1'][len(sys.argv) - 2:])[:4])
ADB = [os.path.expanduser('~/AppData/Local/Android/Sdk/platform-tools/adb.exe'), '-s', 'emulator-5570']
D = '/sdcard/Android/data/ru.e2tv/files/audit'
sh = lambda *a: subprocess.run(ADB + list(a), capture_output=True, text=True, encoding='utf-8', errors='replace').stdout
sh('shell', 'rm', '-rf', D); sh('shell', 'am', 'force-stop', 'ru.e2tv')
sh('shell', 'am start -n ru.e2tv/.MainActivity --es audit \'' + spec + '\'')
t = time.time()
while time.time() - t < 1500 and '/done' not in sh('shell', 'ls', D + '/done'):
    time.sleep(3)
    if not sh('shell', 'pidof', 'ru.e2tv').strip():
        print('упала:', sh('logcat', '-d', '-s', 'AndroidRuntime:E')[-900:]); break
shutil.rmtree(out, ignore_errors=True); sh('pull', D, out)
n = collections.Counter(); by = collections.defaultdict(collections.Counter)
for l in open(os.path.join(out, 'report.txt'), encoding='utf-8'):
    p = l.rstrip('\n').split('\t'); n[p[0]] += 1; by[p[1]][p[0]] += 1
print(f'{time.time() - t:.0f} с', dict(n))
for s, c in sorted(by.items(), key=lambda x: -sum(x[1].values())): print('%-24s' % s, dict(c))
