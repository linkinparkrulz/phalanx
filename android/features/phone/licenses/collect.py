#!/usr/bin/env python3
"""Writes src/main/res/raw/licenses.json, the app's licenses page. Run it after changing a library.

Needs a finished Android build, since it reads the packages that Cargo and Gradle downloaded. `texts` holds the licenses that
those packages leave out."""
import collections
import json
import os
import pathlib
import re
import subprocess
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
ANDROID = HERE.parent.parent.parent
RUST = ANDROID.parent / "rust"
CLIENT = ANDROID / "infrastructure/ashigaru-client"
FONTS = ANDROID / "core/designsystem/src/main/res/raw"
GRADLE = pathlib.Path(os.environ.get("GRADLE_USER_HOME", pathlib.Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
TARGET = "aarch64-linux-android"
LICENSE_FILE = re.compile(r"(licen[cs]e|copying|copyright|notice|unlicense)", re.I)

# Libraries whose packages name no license, or that offer a choice.
KNOWN = {
    # Also names BSD-3-Clause, for the libyuv inside camera-core. That is listed by hand.
    "androidx.camera": "Apache-2.0",
    "com.google.auto.value": "Apache-2.0",
    "com.google.guava": "Apache-2.0",
    "com.google.protobuf": "protobuf",
    "com.google.zxing": "Apache-2.0",
    "commons-codec": "Apache-2.0",
    "net.java.dev.jna": "Apache-2.0",
    "org.apache.commons": "Apache-2.0",
    "org.bouncycastle": "bouncycastle",
    "org.reactivestreams": "reactive-streams",
    "org.slf4j": "slf4j",
}


def run(*command, folder):
    return subprocess.run(command, cwd=folder, check=True, capture_output=True, text=True).stdout


def text(name):
    return (HERE / "texts" / f"{name}.txt").read_text()


def tidy(raw):
    """Joins lines that were broken for a wide page, so that they fit a phone."""
    out = []
    for line in raw.replace("\r", "").replace("\f", "\n").expandtabs(4).splitlines():
        line = re.sub(r"^ ?(/\*+|\*/|\*(?= |$)|//+)", "", line).strip()
        if re.fullmatch(r"[=*-]{5,}", line):
            line = ""
        joins = out and len(out[-1].split("\n")[-1]) > 45 and re.match(r"[A-Za-z\"'(`,]", line)
        if joins and not re.match(r"(\(?[a-z0-9]{1,3}[.)]|Copyright )", line):
            out[-1] += " " + line
        elif line or (out and out[-1]):
            out.append(line)
    return "\n".join(out).strip()


def crates():
    listed = run("cargo", "tree", "--locked", "-e", "normal", "--target", TARGET, "--prefix", "none", "-f", "{p}", folder=RUST / "signer")
    used = {tuple(line.split()[:2]) for line in listed.splitlines() if line}
    packages = json.loads(run("cargo", "metadata", "--locked", "--format-version", "1", folder=RUST))["packages"]
    for package in sorted(packages, key=lambda p: p["name"]):
        name, license = package["name"], package["license"]
        if (name, "v" + package["version"]) not in used or name == "phalanx-signer":
            continue
        root = pathlib.Path(package["manifest_path"]).parent
        if license is None:  # Frostsnap's own crates
            files = [root.parent / "LICENSE"]
        else:
            files = sorted(f for f in root.iterdir() if f.is_file() and LICENSE_FILE.match(f.name))
        # One of the licenses on offer is enough, and MIT is the shortest.
        mit = [f for f in files if "MIT" in f.name.upper()]
        if license and " AND " not in license and mit:
            files, license = mit, "MIT"
        if not files and " OR " in license.replace("/", " OR ") or license == "MIT" and not files:
            # These packages leave out their license. The texts come from their repositories, and io_tee's has none either.
            files = [HERE / "texts" / f"{name}.txt"] if name != "io_tee" else [CLIENT / "LICENSE-bitcoinj"]
            license = "MIT" if name != "io_tee" else "Apache-2.0"
        yield name, license or "MIT", [f.read_text() for f in files] or [text(license)]


def bundled_in_crates():
    packages = json.loads(run("cargo", "metadata", "--locked", "--format-version", "1", folder=RUST))["packages"]
    folders = {p["name"]: pathlib.Path(p["manifest_path"]).parent for p in packages}
    yield "OpenSSL", "Apache-2.0", [(folders["openssl-src"] / "openssl/LICENSE.txt").read_text()]
    yield "SQLCipher", "BSD-3-Clause", [(folders["libsqlite3-sys"] / "sqlcipher/LICENSE").read_text()]
    yield "libsecp256k1", "MIT", [(folders["secp256k1-sys"] / "depend/secp256k1/COPYING").read_text()]


def libraries():
    listed = run("./gradlew", "-q", ":app:dependencies", "--configuration", "debugRuntimeClasspath", folder=ANDROID)
    apache = (CLIENT / "LICENSE-bitcoinj").read_text()
    found = set()
    for line in listed.splitlines():
        match = re.search(r"([\w.-]+):([\w.-]+):([^\s{]\S*)(?: -> (\S+))?", line)
        if match:
            group, name, version, chosen = match.groups()
            found.add((group, name, chosen or version))
    for group, name, version in sorted(found):
        if re.search(r"-(jvm|android|bom)$", name) and (group, re.sub(r"-(jvm|android|bom)$", "", name)) in {f[:2] for f in found}:
            continue
        folder = GRADLE / group / name / version
        license = KNOWN.get(group)
        if license is None:
            poms = "".join(p.read_text() for p in folder.glob("*/*.pom"))
            named = re.findall(r"<license>.*?<name>(.*?)</name>", poms, re.S)
            if not named or not all("Apache" in n for n in named):
                raise SystemExit(f"Look up the license of {group}:{name}: {named}")
            license = "Apache-2.0"
        label = f"{group}:{name}"
        notices = []
        for package in [*folder.glob("*/*.jar"), *folder.glob("*/*.aar")]:
            if "sources" in package.name:
                continue
            with zipfile.ZipFile(package) as files:
                for file in files.namelist():
                    if re.search(r"(?i)(^|/)notice[^/]*$", file) and not file.endswith(".class"):
                        notices.append(files.read(file).decode())
                    if license == "slf4j" and file == "META-INF/LICENSE.txt":
                        slf4j = files.read(file).decode()
        if license == "Apache-2.0":
            yield label, license, [apache]
        elif license == "slf4j":
            yield label, "MIT", [slf4j]
        else:
            yield label, {"protobuf": "BSD-3-Clause", "bouncycastle": "MIT", "reactive-streams": "MIT-0"}[license], [text(license)]
        for notice in notices:
            yield f"{label}, notice", "Notice", [notice]


def by_hand():
    yield "Ashigaru Mobile: extlibj", "GPL-3.0", [(CLIENT / "LICENSE").read_text()]
    yield "Ashigaru Mobile: soroban-client-java", "AGPL-3.0", [(CLIENT / "LICENSE-soroban-client").read_text()]
    yield "Ashigaru Mobile: bitcoinj", "Apache-2.0", [(CLIENT / "LICENSE-bitcoinj").read_text()]
    yield "Tor", "BSD-3-Clause", [text("tor")]
    yield "libyuv, in CameraX", "BSD-3-Clause", [text("libyuv")]
    yield "libevent", "BSD-3-Clause", [text("libevent")]
    yield "XZ Utils (liblzma)", "0BSD", [text("xz")]
    yield "zlib", "Zlib", [text("zlib")]
    yield "GeoIP database in Tor", "CC-BY-SA-4.0", [text("geoip")]
    yield "libffi, in Java Native Access", "MIT", [text("libffi")]
    yield "Inter", "OFL-1.1", [(FONTS / "license_inter.txt").read_text()]
    yield "EFF Long Wordlist", "CC-BY-3.0-US", [text("eff-wordlist")]
    yield "IBM Plex Mono", "OFL-1.1", [(FONTS / "license_plex_mono.txt").read_text()]


def main():
    groups = collections.OrderedDict()
    for source in (by_hand, bundled_in_crates, libraries, crates):
        for name, license, texts in source():
            body = "\n\n".join(tidy(t) for t in texts)
            entry = groups.setdefault(re.sub(r"\W+", "", body).lower(), {"names": [], "license": license, "text": body})
            if name not in entry["names"]:
                entry["names"].append(name)
    phalanx = {"names": ["Yumitori"], "license": "GPL-3.0-only", "text": tidy((ANDROID.parent / "LICENSE").read_text())}
    out = HERE.parent / "src/main/res/raw/licenses.json"
    entries = [phalanx, *groups.values()]
    out.write_text(json.dumps(entries, ensure_ascii=False, indent=1) + "\n")
    print(f"{sum(len(e['names']) for e in entries)} parts, {len(entries)} texts")


if __name__ == "__main__":
    main()
