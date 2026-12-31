#!/bin/sh
# Runs inside arm64 Alpine: builds static php and php-fpm for one version
set -e
V=$1
ID=$(echo "$V" | cut -d. -f1,2 | tr . _)
apk add --no-cache build-base autoconf bison re2c pkgconf zlib-dev linux-headers curl >/dev/null
apk add --no-cache zlib-static >/dev/null 2>&1 || true
curl -fsSL "https://www.php.net/distributions/php-$V.tar.gz" | tar xz -C /tmp
cd "/tmp/php-$V"
# Android kills apps that use the old accept syscall, so call accept4 (242 on arm64)
F=main/fastcgi.c
[ -f $F ] || F=sapi/fpm/fpm/fastcgi.c   # PHP 5.6
sed -i 's/= accept(\([^,]*\), \(.*\));/= syscall(242, \1, \2, 0);/' $F
grep -q 'syscall(242' $F
./configure --disable-all --disable-cgi --disable-phpdbg --without-pear --enable-cli --enable-fpm \
  --enable-mysqlnd --with-mysqli=mysqlnd --enable-pdo --with-pdo-mysql=mysqlnd \
  --enable-session --enable-json --enable-ctype --enable-filter --enable-tokenizer \
  --enable-mbstring --disable-mbregex --enable-posix --enable-phar --with-zlib LDFLAGS=-static
make -j"$(nproc)" LDFLAGS=-all-static
mkdir -p /src/php-out
cp sapi/cli/php "/src/php-out/libphp_$ID.so"
cp sapi/fpm/php-fpm "/src/php-out/libfpm_$ID.so"
strip /src/php-out/*
