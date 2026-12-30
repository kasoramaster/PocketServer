#!/bin/sh
# Runs inside arm64 Alpine: collects MariaDB, its musl loader and libraries
set -e
ID=$1
apk add --no-cache mariadb mariadb-client zip >/dev/null
O=/src/db-out; mkdir -p $O/jni $O/assets
cp /lib/ld-musl-aarch64.so.1 $O/jni/libmy${ID}_ld.so
B=$(command -v mariadbd || command -v mysqld); C=$(command -v mariadb || command -v mysql); P=$(command -v mariadb-dump || command -v mysqldump)
cp "$B" $O/jni/libmy${ID}_d.so; cp "$C" $O/jni/libmy${ID}_cli.so; cp "$P" $O/jni/libmy${ID}_dump.so
n=0
for f in $(ldd "$B" "$C" "$P" | awk '/=>/ {print $3}' | sort -u); do
  case "$f" in */ld-musl*) continue ;; esac
  cp -L "$f" $O/jni/libmy${ID}_$n.so
  echo "$(basename $f) libmy${ID}_$n.so" >> $O/assets/my$ID.txt
  n=$((n+1))
done
cd /usr/share/mariadb && zip -qr $O/assets/my$ID.zip .
