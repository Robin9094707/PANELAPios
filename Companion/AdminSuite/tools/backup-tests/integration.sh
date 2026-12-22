#!/bin/bash
set -euo pipefail
version=$(awk '/^version:/ {print $2; exit}' "$(dirname "$0")/../../src/main/resources/plugin.yml")
test -n "$version"
base=$PWD
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/server/plugins" "$work/repo" "$work/classes/META-INF"
touch "$work/repo/.simplex-target"
cp SimplexStart.jar "$work/server/"
cp SimplexAdminSuite-${version}.jar "$work/server/plugins/"
java -jar build-deps/ecj*.jar -21 -proc:none -cp SimplexAdminSuite-${version}.jar -d "$work/classes" ../tools/backup-tests/tests/*.java
cd "$work/classes"
printf 'Manifest-Version: 1.0\r\nMain-Class: Probe\r\n\r\n' >META-INF/MANIFEST.MF
zip -q ../server/server.jar META-INF/MANIFEST.MF Probe.class
cd ../server
jar=plugins/SimplexAdminSuite-${version}.jar
run(){ java -jar "$jar" "$@"; }
stage(){ java -cp "../classes:$jar" eu.simplex.backups.Integration "$@"; }
run init
d=plugins/SimplexAdminSuite/backups
printf '\nbackend=mount\nmount=%s/repo\nworlds=false\ninclude=world\npackMiB=1\nreadMiBps=0\n' "$work" >>"$d/backup.properties"
mkdir world
head -c 3100000 /dev/urandom >world/reg
echo a >world/item
if test -n "${OLD_JAR:-}";then java -jar "$OLD_JAR" full;else run full;fi
old=$(run list | cut -d' ' -f1)
echo middle >world/item
run backup
mid=$(run list|head -1|cut -d' ' -f1)
echo current >world/item
run backup
last=$(run list|head -1|cut -d' ' -f1)
peer=$(find ../repo -name "$mid*.sxb")
cp "$peer" ../manifest
echo bad >"$peer"
if run delete "$old" CONFIRM 2>/dev/null;then exit 1;fi
test -e "$(find ../repo -name "$old*.sxb")"
cp ../manifest "$peer"
run delete "$mid" CONFIRM
test ! -e "$peer"
run verify "$old"
run verify "$last"
run delete "$old" CONFIRM
run verify "$last"
echo 'PASS individual deletes with shared packs and damaged peer'
echo newer >world/item
stage cancel
stage countdown
grep newer world/item
stage prepare
mv ../repo ../repo-offline
java -jar SimplexStart.jar nogui --port 25565
grep nogui started
grep current world/item
grep newer .simplex-suite-restore/*/old/world/item
echo 'PASS launcher without storage connection'
mv ../repo-offline ../repo
rm started
echo latest >world/item
stage prepare
echo tamper >.simplex-suite-restore/download-*/new/world/item
if java -jar SimplexStart.jar 2>../err; then exit 1;fi
grep 'Invalid staged file' ../err
test ! -e started
test -e "$d/BLOCKED"
grep latest world/item
echo 'PASS staging tampering blocks startup'
