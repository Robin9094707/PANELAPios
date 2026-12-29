#!/usr/bin/env python3
"""Build against the genuine Geyser distribution that is pinned for the Sentinel bridge, never against stubs."""
import argparse,hashlib,json,os,shutil,subprocess,urllib.request,zipfile
from pathlib import Path
root=Path(__file__).resolve().parent; sentinel=root.parents[1]/'SentinelBridge'
args=argparse.ArgumentParser();args.add_argument('--offline',action='store_true');args=args.parse_args()
cache=sentinel/'target/build-deps';cache.mkdir(parents=True,exist_ok=True)
paths=[]
for item in json.loads((sentinel/'tools/build-dependencies.json').read_text()):
 path=cache/item['name']
 if not path.exists() or hashlib.sha256(path.read_bytes()).hexdigest()!=item['sha256']:
  if args.offline:raise SystemExit('Missing verified dependency: '+item['name'])
  data=urllib.request.urlopen(item['url'],timeout=90).read()
  if hashlib.sha256(data).hexdigest()!=item['sha256']:raise SystemExit('Checksum mismatch: '+item['name'])
  path.write_bytes(data)
 paths.append(path)
geyser=next(p for p in paths if p.name.startswith('Geyser'));compiler=next(p for p in paths if p.name.startswith('ecj'))
classes=root/'target/classes'
if classes.exists():shutil.rmtree(classes)
classes.mkdir(parents=True)
subprocess.run([os.environ.get('JAVA','java'),'-jar',str(compiler),'-17','-encoding','UTF-8','-warn:none','-cp',str(geyser),'-d',str(classes),*[str(p) for p in (root/'src/main/java').rglob('*.java')]],check=True)
version=next(l.split(':',1)[1].strip() for l in (root/'src/main/resources/extension.yml').read_text().splitlines() if l.startswith('version:'))
jar=root/f'target/SimplexNameBridge-{version}.jar'
with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as out:
 out.writestr('META-INF/MANIFEST.MF',f'Manifest-Version: 1.0\r\nImplementation-Version: {version}\r\nBuilt-Against: {geyser.stem}\r\n\r\n')
 for base in [classes,root/'src/main/resources']:
  for path in sorted(base.rglob('*')):
   if path.is_file():out.write(path,path.relative_to(base).as_posix())
# The adapter relies on these Geyser internals. A missing one fails the build instead of the server.
with zipfile.ZipFile(geyser) as z:
 names=set(z.namelist())
 for needed in ['org/geysermc/geyser/skin/SkinManager.class','org/geysermc/geyser/session/cache/EntityCache.class','org/cloudburstmc/protocol/bedrock/packet/PlayerListPacket.class']:
  if needed not in names:raise SystemExit('Geyser internals changed: '+needed)
print('Built:',jar);print('SHA256:',hashlib.sha256(jar.read_bytes()).hexdigest())
