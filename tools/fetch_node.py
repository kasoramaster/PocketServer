"""Download Termux's arm64 Node.js and its libraries into the app. Needs dpkg-deb."""
import hashlib, pathlib, shutil, subprocess, tempfile, urllib.request
BASE = "https://packages.termux.dev/apt/termux-main/"
jni = pathlib.Path("app/src/main/jniLibs/arm64-v8a"); jni.mkdir(parents=True, exist_ok=True)
get = lambda p: urllib.request.urlopen(BASE + p).read()
index = {}
for block in get("dists/stable/main/binary-aarch64/Packages").decode().split("\n\n"):
    d = dict(l.split(": ", 1) for l in block.splitlines() if ": " in l and l[0] != " ")
    if d: index[d["Package"]] = d
todo, seen, libs, done = ["nodejs-lts"], set(), {}, {}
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
    if name == "nodejs-lts": shutil.copy(usr / "bin/node", jni / "libnode.so")
    for f in (usr / "lib").glob("*.so*"):
        real = f.resolve()
        if not real.is_file(): continue
        if real not in done:
            done[real] = f"libdep{len(done)}.so"; shutil.copy(real, jni / done[real])
        libs[f.name] = done[real]
pathlib.Path("app/src/main/assets").mkdir(parents=True, exist_ok=True)
pathlib.Path("app/src/main/assets/libs.txt").write_text("".join(f"{k} {v}\n" for k, v in libs.items()))
print("Fetched", index["nodejs-lts"]["Version"])
