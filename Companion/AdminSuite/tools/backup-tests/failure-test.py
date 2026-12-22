import os,subprocess,tempfile,pathlib,time,socket,json
from pathlib import Path
plugin = Path(__file__).resolve().parents[2] / "src/main/resources/plugin.yml"
version = next(line.split(":",1)[1].strip() for line in plugin.read_text().splitlines() if line.startswith("version:"))
jar = Path(f"SimplexAdminSuite-{version}.jar").resolve()
with tempfile.TemporaryDirectory() as tmp:
 os.chdir(tmp)
 Path('repo').mkdir()
 Path('repo/.simplex-target').touch()
 Path('server/world').mkdir(parents=True)
 os.chdir('server')
 cmd=['java','-Xmx96m','-jar',str(jar)]
 def run(*args):
  return subprocess.check_output(cmd+list(args),text=True)
 run('init')
 d=Path('plugins/SimplexAdminSuite/backups')
 with open(d/'backup.properties','a') as f:
  f.write(f'\nbackend=mount\nmount={Path("../repo").resolve()}\nworlds=false\ninclude=world\npackMiB=1\nreadMiBps=2\nmaintenancePort=35393\nmaintenanceBind=127.0.0.1\ndiscord=discord.example\n')
 Path('world/region').write_bytes(os.urandom(5*1024*1024))
 p=subprocess.Popen(cmd+['full'])
 for i in range(150):
  if list(Path('../repo').glob('*.pack')):break
  time.sleep(.1)
 p.kill();p.wait()
 first=next(Path('../repo').glob('*.pack'))
 stamp=first.stat().st_mtime_ns
 assert not run('list').strip()
 print(run('backup'))
 assert first.stat().st_mtime_ns==stamp
 assert len(list(Path('../repo').glob('*.pack')))==5
 assert not (d/'transfer.tmp').exists()
 print('KILL, RESUME, TEMP CLEANUP PASS')
 (d/'BLOCKED').write_text('test')
 p=subprocess.Popen(cmd+['preflight'])
 try:
  time.sleep(2)
  def varint(i):
   return bytes([i]) if i<128 else bytes([(i&127)|128])+varint(i>>7)
  def readint(s):
   b=s.recv(1)[0]
   return b if b<128 else (b&127)+128*readint(s)
  for mode in [1,2]:
   with socket.create_connection(('127.0.0.1',35393),timeout=4) as sock:
    hello=b'\0'+varint(777)+b'\x01x\x63\xdd'+bytes([mode])
    sock.sendall(varint(len(hello))+hello+b'\x01\x00')
    size=readint(sock)
    assert readint(sock)==0
    data=json.loads(sock.recv(readint(sock)))
    assert 'discord.example' in str(data) and 'Fehler' in str(data)
    print('STATUS' if mode==1 else 'DISCONNECT','PASS')
 finally:p.terminate();p.wait()
