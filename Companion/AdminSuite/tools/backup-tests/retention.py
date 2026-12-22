from pathlib import Path
import os,subprocess,tempfile,time,hashlib,hmac,gzip,json
plugin = Path(__file__).resolve().parents[2] / "src/main/resources/plugin.yml"
version = next(line.split(":",1)[1].strip() for line in plugin.read_text().splitlines() if line.startswith("version:"))
jar = Path(f"SimplexAdminSuite-{version}.jar").resolve()
with tempfile.TemporaryDirectory() as tmp:
 os.chdir(tmp)
 Path('repo').mkdir()
 Path('repo/.simplex-target').touch()
 Path('server/world').mkdir(parents=True)
 os.chdir('server')
 def run(*args,ok=True):
  p=subprocess.run(['java','-Xmx96m','-jar',str(jar),*args],capture_output=True,text=True)
  assert ok==(p.returncode==0),p.stderr
  return p.stdout
 d=Path('plugins/SimplexAdminSuite/backups')
 run('init')
 repo=Path('../repo').resolve()
 with open(d/'backup.properties','a') as f:f.write(f'\nbackend=mount\nmount={repo}\nworlds=false\ninclude=world\nrehashAll=true\n')
 f=Path('world/file')
 f.write_text('aaa');stamp=f.stat().st_mtime_ns
 run('full')
 f.write_text('bbb');os.utime(f,ns=(stamp,stamp))
 assert 'reused=0' in run('backup')
 old=next(repo.glob('*.sxb'))
 original=json.loads(gzip.decompress(old.read_bytes()))
 key=bytes.fromhex((d/'integrity.key').read_text())
 now=int(time.time()*1000)
 def synthetic(g,t):
  meta=original.copy()
  meta.update(time=t,generation=g)
  meta['packs']=[str(g)+p[13:] for p in original['packs']]
  for a,b in zip(original['packs'],meta['packs']):(repo/b).write_bytes((repo/a).read_bytes())
  raw=gzip.compress(json.dumps(meta).encode())
  sig=hmac.new(key,raw,hashlib.sha256).hexdigest()
  (repo/f'{t}-{g}-{sig}.sxb').write_bytes(raw)
 dead=now-10*86400000
 live=now-8*86400000
 synthetic(dead,dead);synthetic(live,live);synthetic(live,now-6*86400000)
 run('full')
 assert not list(repo.glob(f'{dead}-*'))
 assert not list(repo.glob(f'{live}-*.sxb'))
 assert list(repo.glob(f'{live}-*.pack'))
 run('verify',str(now-6*86400000))
 latest=sorted(repo.glob('*.sxb'))[-1]
 latest.write_bytes(b'wrong')
 run('verify',latest.name[:13],ok=False)
 print('RETENTION, SHARED PACKS, CHANGED CONTENT WITH SAME MTIME, SIGNATURE PASS')
