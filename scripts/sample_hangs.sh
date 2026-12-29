#!/bin/bash
# Simulator tests only: when the app keeps a CPU core busy, print where the main thread is stuck.
count=0; busy=0
while [ "$count" -lt 5 ]; do
  sleep 8
  pid=$(pgrep -f 'Panel.app/Panel( |$)' | head -1)
  if [ -z "$pid" ]; then busy=0; continue; fi
  cpu=$(ps -o %cpu= -p "$pid" | tr -d ' ' | cut -d. -f1 | cut -d, -f1)
  if [ "${cpu:-0}" -lt 85 ]; then busy=0; continue; fi
  busy=$((busy + 1))
  if [ "$busy" -lt 3 ]; then continue; fi
  busy=0; count=$((count + 1)); file="build/hang-$count.txt"
  sample "$pid" 2 -file "$file" > /dev/null 2>&1 || continue
  echo "HANG SAMPLE $count (pid $pid, $cpu % CPU)"
  grep -E '\(in Panel' "$file" | cut -c1-240 | head -40
  sed -n '/Sort by top of stack/,/Binary Images/p' "$file" | cut -c1-200 | head -30
  echo "HANG SAMPLE END"
done
