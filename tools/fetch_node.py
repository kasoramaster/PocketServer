"""Download Termux's arm64 Node.js, Nginx, PHP-FPM and libraries into the app. Needs dpkg-deb."""
import hashlib, pathlib, shutil, subprocess, tempfile, urllib.request
BASE = "https://packages.termux.dev/apt/termux-main/"
BINS = {"python": ("bin/python3", "libpythonbin.so"), "redis": ("bin/redis-server", "libredis.so"), "git": ("bin/git", "libgit.so"), "mariadb": ("bin/mariadbd", "libmariadbd.so"), "php": ("bin/php", "libphp.so"), "nodejs-lts": ("bin/node", "libnode.so"), "nginx": ("bin/nginx", "libnginx.so"),
        "php-fpm": ("bin/php-fpm", "libphpfpm.so"),
        "apache2": ("bin/httpd", "libhttpd.so"), "lighttpd": ("sbin/lighttpd", "liblighttpd.so")}
jni = pathlib.Path("app/src/main/jniLibs/arm64-v8a"); jni.mkdir(parents=True, exist_ok=True)
assets = pathlib.Path("app/src/main/assets"); assets.mkdir(parents=True, exist_ok=True)
get = lambda p: urllib.request.urlopen(BASE + p).read()
index = {}
for block in get("dists/stable/main/binary-aarch64/Packages").decode().split("\n\n"):
    d = dict(l.split(": ", 1) for l in block.splitlines() if ": " in l and l[0] != " ")
    if d: index[d["Package"]] = d
todo, seen, libs, done = list(BINS) + ["php-redis", "proot"], set(), {}, {}
while todo:
    name = todo.pop()
    if name in seen or name not in index: continue
    seen.add(name); pkg = index[name]
    todo += [x.split("|")[0].split("(")[0].strip() for x in pkg.get("Depends", "").split(",")]
    data = get(pkg["Filename"])
    assert hashlib.sha256(data).hexdigest() == pkg["SHA256"], name
    tmp = pathlib.Path(tempfile.mkdtemp()); (tmp / "p.deb").write_bytes(data)
    subprocess.run(["dpkg-deb", "-x", tmp / "p.deb", tmp / "x"], check=True)
    usr = tmp / "x/data/data/com.termux/files/usr"
    if name in BINS:
        src = usr / BINS[name][0]
        if not src.exists(): src = usr / "bin" / src.name
        shutil.copy(src, jni / BINS[name][1])
    found = list((usr / "lib").glob("*.so*"))
    prefix = {"apache2": "apache/", "lighttpd": "lighttpd/"}.get(name)
    if prefix: found += list((usr / "lib").rglob("mod_*.so")) + list((usr / "libexec").rglob("mod_*.so"))
    for f in found:
        real = f.resolve()
        if not real.is_file(): continue
        if real not in done:
            done[real] = f"libdep{len(done)}.so"; shutil.copy(real, jni / done[real])
        libs[(prefix if prefix and f.name.startswith("mod_") else "") + f.name] = done[real]
(assets / "libs.txt").write_text("".join(f"{k} {v}\n" for k, v in libs.items()))
for n in BINS: print(n, index[n]["Version"])

def deb(name):
    pkg = index[name]; data = get(pkg["Filename"])
    assert hashlib.sha256(data).hexdigest() == pkg["SHA256"], name
    tmp = pathlib.Path(tempfile.mkdtemp()); (tmp / "p.deb").write_bytes(data)
    subprocess.run(["dpkg-deb", "-x", tmp / "p.deb", tmp / "x"], check=True)
    return tmp / "x/data/data/com.termux/files/usr"
shutil.make_archive(str(assets / "npm"), "zip", deb("npm") / "lib/node_modules/npm")
urllib.request.urlretrieve("https://getcomposer.org/download/latest-stable/composer.phar", assets / "composer.phar")
shutil.make_archive(str(assets / "mariadb"), "zip", deb("mariadb") / "share/mariadb")
urllib.request.urlretrieve("https://github.com/vrana/adminer/releases/download/v6.3.4/adminer-6.3.4.php", assets / "adminer.php")
urllib.request.urlretrieve("https://files.phpmyadmin.net/phpMyAdmin/5.2.3/phpMyAdmin-5.2.3-all-languages.zip", assets / "pma.zip")
shutil.copy(deb("git") / "libexec/git-core/git-remote-http", jni / "libgitremote.so")
lib = next((deb("python") / "lib").glob("python3.*"))
shutil.rmtree(lib / "test", ignore_errors=True)
shutil.copytree(deb("python-pip") / "lib" / lib.name, lib, dirs_exist_ok=True, ignore_dangling_symlinks=True)
shutil.make_archive(str(assets / "python"), "zip", lib.parent, lib.name)
for src, out in (("mariadb", "libmariadbcli.so"), ("mariadb-dump", "libmariadbdump.so")):
    shutil.copy(deb("mariadb") / "bin" / src, jni / out)
shutil.copy(deb("redis") / "bin/redis-cli", jni / "libredis_cli.so")
if "php-redis" in index:
    shutil.copy(next((deb("php-redis") / "lib").rglob("redis.so")), jni / "libphpredis.so")
else:
    print("php-redis not available")
(assets / "editor").mkdir(exist_ok=True)
for path in ("codemirror.min.js", "codemirror.min.css", "theme/material-darker.min.css", "mode/xml/xml.min.js",
             "mode/javascript/javascript.min.js", "mode/css/css.min.js", "mode/htmlmixed/htmlmixed.min.js",
             "mode/clike/clike.min.js", "mode/php/php.min.js", "mode/python/python.min.js"):
    req = urllib.request.Request("https://cdnjs.cloudflare.com/ajax/libs/codemirror/5.65.16/" + path, headers={"User-Agent": "PocketServer-build"})
    (assets / "editor" / path.split("/")[-1]).write_bytes(urllib.request.urlopen(req).read())
usr = deb("proot")
shutil.copy(usr / "bin/proot", jni / "libproot.so")
shutil.copy(usr / "libexec/proot/loader", jni / "libprootloader.so")
urllib.request.urlretrieve("https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-3.21.0-aarch64.tar.gz", assets / "rootfs.bin")
(assets / "term").mkdir(exist_ok=True)
for url in ("@xterm/xterm@5.5.0/lib/xterm.js", "@xterm/xterm@5.5.0/css/xterm.css", "@xterm/addon-fit@0.10.0/lib/addon-fit.js"):
    urllib.request.urlretrieve("https://cdn.jsdelivr.net/npm/" + url, assets / "term" / url.split("/")[-1])
