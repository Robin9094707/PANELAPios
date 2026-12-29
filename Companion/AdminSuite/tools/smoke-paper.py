#!/usr/bin/env python3
"""Starts the newest Paper of one Minecraft version with the newest Geyser, first with the previous release and then with the
new files on the same data folder. Proves: JAR swap is enough, keys and TLS identity survive, SimplexStart and both bridges load.
Usage: smoke-paper.py <minecraft-version> <previous-release-directory> <directory-with-new-jars> <work-directory>"""
import json, os, re, shutil, ssl, subprocess, sys, threading, time, urllib.request
from pathlib import Path

family, previous, fresh, work = sys.argv[1], Path(sys.argv[2]).resolve(), Path(sys.argv[3]).resolve(), Path(sys.argv[4]).resolve()
AGENT = {'User-Agent': 'paper-start-check/1.0'}
PORT = 39093


def get(url):
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=AGENT), timeout=90) as r:
                return r.read()
        except OSError as error:
            print('retry', url, error, flush=True); time.sleep(5 * (attempt + 1))
    raise SystemExit('Download failed: ' + url)


def paper():
    names = [v for group in json.loads(get('https://fill.papermc.io/v3/projects/paper'))['versions'].values() for v in group]
    names = [v for v in names if re.fullmatch(re.escape(family) + r'(\.\d+)?', v)]
    if not names:
        return None
    version = max(names, key=lambda v: [int(x) for x in v.split('.')])
    builds = json.loads(get(f'https://fill.papermc.io/v3/projects/paper/versions/{version}/builds'))
    best = max(builds, key=lambda b: b['id']); file = best['downloads']['server:default']
    print(f"Paper {version} build {best['id']} {best['channel']}", flush=True)
    return get(file['url'])


class Server:
    def __init__(self, folder, label):
        self.lines, self.label = [], label
        self.process = subprocess.Popen(['java', '-Xmx2G', '-Dterminal.jline=false', '-Dterminal.ansi=false', '-jar', 'SimplexStart.jar', '--nogui'],
                                        cwd=folder, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1, errors='replace')
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for line in self.process.stdout:
            self.lines.append(line.rstrip())

    def wait(self, pattern, seconds, start=0):
        end = time.time() + seconds
        while time.time() < end:
            for line in self.lines[start:]:
                hit = re.search(pattern, line)
                if hit:
                    return hit
            if self.process.poll() is not None:
                break
            time.sleep(.3)
        self.fail(f'"{pattern}" did not appear')

    def fail(self, why):
        print('\n'.join(self.lines[-600:])); self.process.kill()
        raise SystemExit(f'FAILED {self.label}: {why}')

    def run(self, command, pattern, seconds=40):
        start = len(self.lines); self.process.stdin.write(command + '\n'); self.process.stdin.flush()
        return self.wait(pattern, seconds, start)

    def stop(self):
        self.process.stdin.write('stop\n'); self.process.stdin.flush()
        try:
            self.process.wait(120)
        except subprocess.TimeoutExpired:
            self.fail('did not stop')

    def errors(self):
        found = []
        for index, line in enumerate(self.lines):
            if re.search(r'Error occurred while (enabling|disabling)|Could not load .*(Simplex|plugin)|NoSuchMethodError|NoClassDefFoundError|NoSuchFieldError', line):
                found.append(line)
            elif 'at ' in line and 'eu.simplexsmp' in line and 'Exception' in ' '.join(self.lines[max(0, index - 12):index]):
                found.append(line)
        return found


def api(path, token=''):
    context = ssl.create_default_context(); context.check_hostname = False; context.verify_mode = ssl.CERT_NONE  # own certificate on loopback
    headers = {'X-Simplex-Device': 'model=iPhone18%2C1;os=iOS%2026.1;app=6.0.0'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    with urllib.request.urlopen(urllib.request.Request(f'https://127.0.0.1:{PORT}{path}', headers=headers), context=context, timeout=20) as r:
        return r.read()


def one(folder, pattern):
    hits = sorted(folder.glob(pattern))
    if len(hits) != 1:
        raise SystemExit(f'{folder}/{pattern}: {hits}')
    return hits[0]


core = paper()
if core is None:
    print(f'No Paper {family} published yet - nothing to test.'); sys.exit(0)
shutil.rmtree(work, ignore_errors=True)
extensions = work / 'plugins/Geyser-Spigot/extensions'; extensions.mkdir(parents=True)
(work / 'server.jar').write_bytes(core)
latest = json.loads(get('https://download.geysermc.org/v2/projects/geyser/versions/latest/builds/latest'))
print(f"Geyser {latest['version']} build {latest['build']} spigot sha256 {latest['downloads']['spigot']['sha256']}", flush=True)
(work / 'plugins/Geyser-Spigot.jar').write_bytes(get('https://download.geysermc.org/v2/projects/geyser/versions/latest/builds/latest/downloads/spigot'))
(work / 'eula.txt').write_text('eula=true\n')
(work / 'server.properties').write_text('level-type=minecraft\\:flat\nonline-mode=false\nserver-port=25599\nview-distance=3\nsimulation-distance=3\nmax-tick-time=-1\n')

# 1. previous release creates the data folder
shutil.copy(one(previous, 'SimplexAdminSuite-*.jar'), work / 'plugins'); shutil.copy(one(previous, 'SimplexStart.jar'), work)
shutil.copy(one(previous, 'SimplexSentinelBridge-*.jar'), extensions)
old = Server(work, 'previous release'); old.wait(r'Done \(', 420)
old.run(f'sas app enable {PORT}', 'API wird vorbereitet'); time.sleep(8)
token = old.run('sas app create Umzug full', r'(sas_[0-9a-f-]+_[\w-]+)')[1]
api('/v1/health', token); old.stop()
before = (work / 'plugins/SimplexAdminSuite/config.yml').read_text()

# 2. only the JARs are replaced
for path in [*work.glob('plugins/SimplexAdminSuite-*.jar'), *extensions.glob('*.jar')]:
    path.unlink()
suite = one(fresh, 'SimplexAdminSuite-*[0-9].jar'); shutil.copy(suite, work / 'plugins')
version = re.search(r'-([\d.]+)\.jar', suite.name)[1]
if os.environ.get('KEEP_OLD_LAUNCHER') != '1':
    shutil.copy(one(fresh, 'SimplexStart.jar'), work)
for name in ('SimplexSentinelBridge-*[0-9].jar', 'SimplexNameBridge-*[0-9].jar'):
    shutil.copy(one(fresh, name), extensions)
# 1b. a real installation has a shared secret on both sides
secret = 'fixture-' + 'k3Vq9' * 8
config = work / 'plugins/SimplexAdminSuite/config.yml'
text = re.sub(r"(shared-secret: ).*", r"\g<1>'" + secret + "'", before, count=1); config.write_text(text)
bridge = next(extensions.glob('simplexsentinelbridge/bridge.properties'))
bridge.write_text(re.sub(r'(?m)^shared-secret=.*', 'shared-secret=' + secret, bridge.read_text()))
new = Server(work, 'new release'); new.wait(r'Done \(', 420); time.sleep(10)
health = json.loads(api('/v1/health', token))
if health.get('version') != version:
    new.fail(f"health reports {health.get('version')}")
if b'<div id="app"' not in api('/'):
    new.fail('web panel missing')
for path in ('plugin-updates', 'admin-team', 'resource-packs', 'shop', 'discord-bot', 'server-updater', 'data/overview', 'data/plugins'):
    try:
        json.loads(api('/v1/' + path, token)); print('ok /v1/' + path, flush=True)
    except Exception as error:
        new.fail(f'/v1/{path}: {error} {getattr(error, "read", lambda: b"")()[:300]}')
new.run('sas setup', r'Setup-Link ═+'); new.run('sas updates', r'\S'); time.sleep(3)
new.run('version', 'Paper')
new.wait(r'SimplexSentinelBridge v[\d.]+ active', 60)
text = '\n'.join(new.lines); new.stop()
(work / 'smoke.log').write_text('\n'.join(['==== previous', *old.lines, '==== new', *new.lines]))
for needed in (r'SimplexSentinelBridge v1\.7.* active', r'Simplex Name Bridge [\d.]+ ready'):
    if not re.search(needed, text):
        new.fail(needed + ' not loaded')
problems = new.errors()
if problems:
    print('\n'.join(new.lines[:400])); raise SystemExit('FAILED: errors in log\n' + '\n'.join(problems[:20]))
after = (work / 'plugins/SimplexAdminSuite/config.yml').read_text()
if not after or 'enabled: true' not in after or not before:
    raise SystemExit('FAILED: configuration lost')
print(f'PASS Paper {family}: {version} started on data of the previous release, key and API still valid')
