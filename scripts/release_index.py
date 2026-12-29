#!/usr/bin/env python3
"""Writes update.json (read by the Admin Suite and the app) and source.json (Feather/AltStore/SideStore source)
from the verified files of one release. Usage: release_index.py <directory> <owner/repo> <tag> <notes.md> <app-build>"""
import datetime, hashlib, json, re, sys, zipfile
from pathlib import Path

folder, repo, tag, notes, build = Path(sys.argv[1]), sys.argv[2], sys.argv[3], Path(sys.argv[4]), sys.argv[5]
base = f'https://github.com/{repo}/releases/download/{tag}/'
MINIMUM_APP = '6.0.0'  # older apps are asked to update; keep in step with app-api.minimum-app-version


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def one(pattern):
    hits = sorted(folder.glob(pattern))
    if len(hits) != 1:
        raise SystemExit(f'{pattern}: expected one file, found {[h.name for h in hits]}')
    return hits[0]


def manifest_version(path):
    text = zipfile.ZipFile(path).read('META-INF/MANIFEST.MF').decode()
    return re.search(r'^Implementation-Version: *(\S+)', text, re.M)[1]


def component(path, version):
    return {'version': version, 'file': path.name, 'sha256': digest(path)}


ipa = one('Simplex-Panel-*-unsigned.ipa')
version = re.fullmatch(r'Simplex-Panel-(\d+\.\d+\.\d+)-unsigned\.ipa', ipa.name)[1]
if tag != 'app-v' + version:
    raise SystemExit('Tag and IPA version differ')
parts = {'suite': one('SimplexAdminSuite-*.jar'), 'launcher': one('SimplexStart.jar'),
         'sentinel-bridge': one('SimplexSentinelBridge-*.jar'), 'name-bridge': one('SimplexNameBridge-*.jar')}
components = {}
for key, path in parts.items():
    named = re.search(r'-(\d+\.\d+\.\d+)\.jar$', path.name)
    components[key] = component(path, named[1] if named else manifest_version(path))
text = notes.read_text().strip()
today = datetime.datetime.now(datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ')
(folder / 'update.json').write_text(json.dumps({
    'schema': 1, 'published': today,
    'app': {'version': version, 'build': build, 'minimum': MINIMUM_APP, 'file': ipa.name, 'sha256': digest(ipa), 'size': ipa.stat().st_size, 'url': base + ipa.name, 'notes': text},
    'components': components}, ensure_ascii=False, indent=2) + '\n')
icon = f'https://raw.githubusercontent.com/{repo}/{tag}/docs/app-icon.png'
entry = {'version': version, 'buildVersion': build, 'date': today, 'localizedDescription': text, 'downloadURL': base + ipa.name, 'size': ipa.stat().st_size, 'sha256': digest(ipa), 'minOSVersion': '26.0'}
app = {'name': 'Simplex Panel', 'bundleIdentifier': 'eu.simplexsmp.panel', 'developerName': 'Simplex', 'subtitle': 'Minecraft-Server und Admin Suite verwalten',
       'localizedDescription': 'Verwaltet Pterodactyl-Server, Plugins, Welten und die Simplex Admin Suite.', 'iconURL': icon, 'tintColor': '#22c8ee', 'category': 'utilities',
       'versions': [entry], 'version': version, 'versionDate': today, 'versionDescription': text, 'downloadURL': base + ipa.name, 'size': ipa.stat().st_size,
       'appPermissions': {'entitlements': [], 'privacy': {'NSFaceIDUsageDescription': 'Entsperrt gespeicherte Panel-Zugänge.', 'NSMicrophoneUsageDescription': 'Sprachnachrichten im Staff-Chat und KI-Chat.'}}}
(folder / 'source.json').write_text(json.dumps({'name': 'Simplex Panel', 'identifier': 'eu.simplexsmp.panel.source', 'subtitle': 'Updates der App Simplex Panel', 'iconURL': icon,
                                                'website': f'https://github.com/{repo}', 'tintColor': '#22c8ee', 'apps': [app], 'news': []}, ensure_ascii=False, indent=2) + '\n')
print('update.json and source.json written for', version)
