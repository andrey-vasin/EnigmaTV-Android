"""Transition from debug to release signing without uninstalling or losing settings.

    python tools/sign.py <app-release.apk> <output.apk>

Android 9+ accepts key rotation when the new APK includes a lineage signed with the previous key.
Use once per device with a debug-signed version, then switch to regular releases.
Read passwords from the installer build (see signing in app/build.gradle) and pass via environment without storing them here.
"""
from pathlib import Path
import glob
import os
import re
import subprocess
import sys

SIGN = str(Path(__file__).resolve().parents[3] / 'Installers/installer/app/build.gradle')
KS = str(Path(__file__).resolve().parents[3] / 'Installers/installer/keystore/omoda-release.jks')
DEBUG = os.path.expanduser('~/.android/debug.keystore')

src, out = sys.argv[1:3]
tool = sorted(glob.glob(os.path.expanduser('~/AppData/Local/Android/Sdk/build-tools/*/apksigner.bat')))[-1]
text = open(SIGN, encoding='utf-8').read()


def secret(k):
    return re.search(k + r'''\s*=?\s*["']([^"']+)''', text).group(1)


env = dict(os.environ, E2_OLD='android', E2_KS=secret('storePassword'), E2_KEY=secret('keyPassword'))
old = ['--ks', DEBUG, '--ks-key-alias', 'androiddebugkey', '--ks-pass', 'env:E2_OLD', '--key-pass', 'env:E2_OLD']
new = ['--ks', KS, '--ks-key-alias', secret('keyAlias'), '--ks-pass', 'env:E2_KS', '--key-pass', 'env:E2_KEY']
line = out + '.lineage'
run = lambda *a: subprocess.run([tool, *a], env=env, check=True)
run('rotate', '--out', line, '--old-signer', *old, '--new-signer', *new)
run('sign', '--rotation-min-sdk-version', '28', '--lineage', line, '--out', out, *old, '--next-signer', *new, src)
for f in (line, out + '.idsig'):
    if os.path.exists(f):
        os.remove(f)
run('verify', '--print-certs', out)
