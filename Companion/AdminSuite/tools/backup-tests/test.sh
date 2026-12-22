#!/bin/bash
set -eu
version=$(awk '/^version:/ {print $2; exit}' "$(dirname "$0")/../../src/main/resources/plugin.yml")
test -n "$version"
jar="$PWD/SimplexAdminSuite-${version}.jar"
work=$(mktemp -d)
echo "$work"
mkdir "$work"/{server,remote}
touch "$work/remote/.simplex-target"
cd "$work/server"
run(){ java -Xmx96m -jar "$jar" "$@"; }
run init
d=plugins/SimplexAdminSuite/backups
printf '\nbackend=mount\nmount=%s/remote\ninclude=world,plugins/Example\nworlds=false\nexclude=world/cache\npackMiB=1\nreadMiBps=0\n' "$work" >>"$d/backup.properties"
mkdir -p world/cache plugins/Example
echo foo >world/cache/skip
echo a >world/a
head -c 3600000 /dev/urandom >world/b
cp world/b world/c
touch world/empty
echo one > plugins/Example/config
run full
run backup
echo two >plugins/Example/config
rm world/c
echo new >world/d
run backup
id=$(run list |head -1 |cut -d' ' -f1)
run verify "$id"
run request "$id" CONFIRM
echo three >plugins/Example/config
echo other >world/cache/skip
touch world/extra
run preflight
grep two plugins/Example/config
grep other world/cache/skip
test ! -e world/extra
run request "$id" CONFIRM
for i in ../remote/*.pack; do echo corrupted >"$i";done
if run preflight;then exit 1;fi
test -e "$d/BLOCKED"
if run preflight;then exit 1;fi
grep two plugins/Example/config
echo PASS
