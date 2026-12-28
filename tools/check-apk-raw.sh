#!/bin/bash
# Checks a finished APK: every res/raw entry the resource table names exists in the zip and decodes.
APK=$1; ok=1
for path in $(aapt dump --values resources "$APK" 2>/dev/null | grep -o '"res/raw/[^"]*"' | tr -d '"'); do
  if ! unzip -l "$APK" "$path" >/dev/null 2>&1; then echo "MISSING in zip: $path"; ok=0; continue; fi
  head2=$(unzip -p "$APK" "$path" | head -c2 | od -An -tx1 | tr -d ' ')
  if [ "$head2" = "1f8b" ]; then n=$(unzip -p "$APK" "$path" | gzip -dc | wc -l); kind=gzip; else n=$(unzip -p "$APK" "$path" | wc -l); kind=plain; fi
  echo "$path: $kind, $n lines"; [ "$n" -gt 0 ] || ok=0
done
[ $ok = 1 ] && echo "APK raw resources OK" || { echo "APK raw resources FAILED"; exit 1; }
