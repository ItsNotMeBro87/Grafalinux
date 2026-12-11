#!/bin/sh
# Deletes every file named in DELETE_LIST.txt. Safe: ignores comments, absolute paths and "..".
cd "$(dirname "$0")/.." || exit 1
removed=0
while IFS= read -r line; do
  case "$line" in ''|\#*) continue ;; /*|*..*) echo "skipped unsafe path: $line"; continue ;; esac
  if [ -e "$line" ]; then rm -rf -- "$line" && echo "removed: $line" && removed=$((removed+1)); fi
done < DELETE_LIST.txt
echo "$removed file(s) removed."
