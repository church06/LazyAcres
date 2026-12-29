"""Build Lazy Acres for Minecraft 26.3 with Python 3.10+ and JDK 25.

Run python build.py --server <unpacked-fabric-server> with javac on PATH.
The server folder supplies the vanilla server jar, Fabric libraries and compile-time
dependencies in mods (Fabric API, OPAC, GlitchCore and Serene Seasons). These
dependencies stay outside the output jar. No server is started or modified.
"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent


def dependencies(server, work):
    mc = server / "versions/26.3/server-26.3.jar"
    if not mc.is_file():
        raise SystemExit(f"Missing {mc}. Supply a previously booted Fabric 26.3 test server.")
    classpath = [mc, *sorted((server / "libraries").rglob("*.jar"))]
    # Standalone javac needs the MixinExtras annotations bundled inside Fabric Loader.
    for loader in (server / "libraries").rglob("fabric-loader-*.jar"):
        with zipfile.ZipFile(loader) as source:
            for name in source.namelist():
                if name.startswith("META-INF/jars/mixinextras-fabric-") and name.endswith(".jar"):
                    extras = work / "mixinextras.jar"
                    extras.write_bytes(source.read(name))
                    classpath.append(extras)
    # Compile against the optional integrations. Players only need Fabric API at runtime.
    required = {"fabric-api", "openpartiesandclaims", "sereneseasons", "glitchcore"}
    found = set()
    for path in sorted((server / "mods").glob("*.jar")):
        with zipfile.ZipFile(path) as source:
            if "fabric.mod.json" not in source.namelist():
                continue
            mod_id = json.loads(source.read("fabric.mod.json"), strict=False)["id"]
            if mod_id not in required:
                continue
            if mod_id in found:
                raise SystemExit(f"Duplicate {mod_id} in {server / 'mods'}")
            found.add(mod_id)
            classpath.append(path)
            # javac does not see the nested API jars inside Fabric API.
            for name in source.namelist():
                if name.startswith("META-INF/jars/") and name.endswith(".jar"):
                    nested = work / f"dep-{len(classpath)}.jar"
                    nested.write_bytes(source.read(name))
                    classpath.append(nested)
    if required - found:
        raise SystemExit(f"Missing in {server / 'mods'}: {sorted(required - found)}")
    return classpath


def add_entry(jar, name, data):
    # Stable ZIP metadata keeps a rebuilt release independent of checkout timestamps.
    entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
    entry.create_system = 3
    entry.external_attr = 0o100644 << 16
    jar.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)


def compile_jar(javac, classpath, source, output, work):
    classes = work / "classes"
    classes.mkdir()
    subprocess.run([
        javac, "-proc:none", "--release", "25", "-encoding", "UTF-8",
        "-classpath", os.pathsep.join(map(str, classpath)), "-d", classes,
        *sorted((source / "java").rglob("*.java"), key=lambda p: p.relative_to(source).as_posix()),
    ], check=True)
    target = work / output.name
    with zipfile.ZipFile(target, "x", zipfile.ZIP_DEFLATED) as jar:
        if source == ROOT / "src/main":
            add_entry(jar, "LICENSE", (ROOT / "LICENSE").read_text(encoding="utf-8").encode("utf-8"))
        for base, pattern in ((source / "resources", "*.json"), (source / "resources", "*.png"),
                              (source / "resources", "*.mcmeta"), (classes, "*.class")):
            for file in sorted(base.rglob(pattern), key=lambda p: p.relative_to(base).as_posix()):
                if file.suffix in (".json", ".mcmeta"):
                    data = file.read_text(encoding="utf-8").encode("utf-8")
                    json.loads(data)
                else:
                    data = file.read_bytes()
                add_entry(jar, file.relative_to(base).as_posix(), data)
    target.replace(output)
    print(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server", required=True, type=Path, help="Isolated Fabric test server")
    parser.add_argument("--output", type=Path, default=ROOT / "build")
    parser.add_argument("--javac", default="javac")
    args = parser.parse_args()
    server = args.server.resolve()
    output = args.output.resolve()
    if output.is_relative_to(server):
        raise SystemExit("Build outside the test server. This script does not deploy mods.")
    output.mkdir(exist_ok=True, parents=True)
    source = ROOT / "src/main"
    version = json.loads((source / "resources/fabric.mod.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(dir=output) as tmp:
        work = Path(tmp)
        compile_jar(args.javac, dependencies(server, work), source,
                    output / f"lazy-acres-{version}.jar", work)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        raise SystemExit(error.returncode)
