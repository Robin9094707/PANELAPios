#!/bin/bash
# Run from Companion/AdminSuite after build-real.py. Synthetic MCA process and Paper main.
set -eu
version=$(awk '/^version:/ {print $2; exit}' "$(dirname "$0")/../../src/main/resources/plugin.yml")
test -n "$version"
trap 'rm -rf "$work"' EXIT
work=$(mktemp -d)
d=$work
cp target/SimplexStart.jar "$d"
mkdir -p "$d/plugins/SimplexAdminSuite/world-trimmer/tools" "$d/world/region"
cp target/SimplexAdminSuite-${version}.jar "$d/plugins/"
cp tools/backup-tests/tests/Probe.java "$d"
cat >"$d/Mock.java" <<'JAVA'
public class Mock {public static void main(String[] args)throws Exception{
if(!java.util.Arrays.asList(args).contains("InhabitedTime < 1200"))throw new AssertionError();
System.out.println("50%");Thread.sleep(2600);}}
JAVA
java -jar target/build-deps/ecj*.jar -21 -proc:none "$d/Mock.java" "$d/Probe.java"
cd "$d"
mkdir META-INF
printf 'Manifest-Version: 1.0\r\nMain-Class: Probe\r\n\r\n' >META-INF/MANIFEST.MF
zip -q server.jar META-INF/MANIFEST.MF Probe.class
sed -i s/Probe/Mock/ META-INF/MANIFEST.MF
m=plugins/SimplexAdminSuite/world-trimmer/tools/mcaselector.jar
zip -q "$m" META-INF/MANIFEST.MF Mock.class
java -jar SimplexStart.jar
rm started
d=plugins/SimplexAdminSuite/backups
printf 'transport=proxy\nbind=127.0.0.1\nport=38014\n' >$d/monitor.properties
printf 'id=4cd96ca1-c374-4ade-89f9-1d0957fd388a\nticks=1200\ncount=1\nsnapshot=true\ndim0=world\nsha=%s\n' "$(sha256sum "$m"|cut -d' ' -f1)" >$d/trim.request
java -jar SimplexStart.jar nogui &
pid=$!
sleep 1.4
curl -fsS http://127.0.0.1:38014/v1/backups | grep '50%'
test ! -e started
wait "$pid"
grep nogui started
test ! -e $d/trim.request
test ! -e $d/BLOCKED
echo PASS
