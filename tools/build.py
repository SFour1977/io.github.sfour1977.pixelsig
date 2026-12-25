"""PixelSig build: javac + aapt2 + d8 + apksigner, no Gradle / Android Studio.

    python tools/build.py            # dist/pixelsig-<ver>.apk
    python tools/build.py --clean

Toolchain is reused from the sibling honor-wallet-gpay-lsp/_toolchain
(JDK 17 + build-tools 34 + android-34 platform). No network required.
"""

import glob
import os
import re
import shutil
import subprocess
import sys
import zipfile

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = os.path.join(ROOT, "app", "src", "main")
BUILD = os.path.join(ROOT, "build")
DIST = os.path.join(ROOT, "dist")
# 默认用仓库里的 _toolchain/（tools/fetch_toolchain.py 下载）；已有现成工具链可用环境变量指过去
TC = os.environ.get("PIXELSIG_TOOLCHAIN") or os.path.join(ROOT, "_toolchain")

IS_WIN = os.name == "nt"
EXE = ".exe" if IS_WIN else ""

PKG = "io.github.sfour1977.pixelsig"
MIN_SDK = "31"
TARGET_SDK = "34"

KS = os.environ.get("PIXELSIG_KEYSTORE") or os.path.join(ROOT, "keystore", "pixelsig.jks")
KS_PASS = os.environ.get("PIXELSIG_KS_PASS", "pixelsig")
KS_ALIAS = os.environ.get("PIXELSIG_KS_ALIAS", "pixelsig")


def read_version():
    src = os.path.join(APP, "java", "io", "github", "sfour1977", "pixelsig", "BuildInfo.java")
    text = open(src, encoding="utf-8").read()
    name = re.search(r'VERSION_NAME\s*=\s*"([^"]+)"', text).group(1)
    code = re.search(r"VERSION_CODE\s*=\s*(\d+)", text).group(1)
    return name, code


VERSION_NAME, VERSION_CODE = read_version()


def find_file(root, name, depth=4):
    hits = glob.glob(os.path.join(root, "**", name), recursive=True)
    if not hits:
        return None
    hits.sort(key=lambda p: (p.count(os.sep), len(p)))
    return hits[0]


def toolchain():
    global TC
    if not os.path.isdir(TC):
        # 本地旧习惯：复用同级工程已下载好的工具链
        sibling = os.path.join(os.path.dirname(ROOT), "honor-wallet-gpay-lsp", "_toolchain")
        if os.path.isdir(sibling):
            TC = sibling
        else:
            sys.exit("missing _toolchain (JDK + build-tools + platform)\n"
                     "run `python tools/fetch_toolchain.py` first, or point "
                     "PIXELSIG_TOOLCHAIN at an existing toolchain directory")
    jdk = os.path.join(TC, "jdk")
    bt = os.path.join(TC, "build-tools")
    plat = os.path.join(TC, "platform")
    tc = {
        "java": find_file(jdk, "java" + EXE),
        "javac": find_file(jdk, "javac" + EXE),
        "keytool": find_file(jdk, "keytool" + EXE),
        "aapt2": find_file(bt, "aapt2" + EXE),
        "d8": find_file(bt, "d8.bat" if IS_WIN else "d8"),
        "zipalign": find_file(bt, "zipalign" + EXE),
        "apksigner": find_file(bt, "apksigner.bat" if IS_WIN else "apksigner"),
        "android_jar": find_file(plat, "android.jar"),
    }
    missing = [k for k, v in tc.items() if not v]
    if missing:
        sys.exit("toolchain incomplete: %s" % ",".join(missing))
    return tc


def run(cmd, env=None):
    shown = " ".join('"%s"' % c if " " in c else c for c in cmd)
    print(">", shown, flush=True)
    r = subprocess.run(cmd, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    out = r.stdout.decode("utf-8", "replace")
    if out.strip():
        print(out.strip(), flush=True)
    if r.returncode != 0:
        sys.exit("failed (exit=%d): %s" % (r.returncode, shown))
    return out


def prepare():
    if "--clean" in sys.argv and os.path.isdir(BUILD):
        shutil.rmtree(BUILD)
    for d in (BUILD, DIST):
        os.makedirs(d, exist_ok=True)
    for d in ("gen", "classes", "dex"):
        p = os.path.join(BUILD, d)
        if os.path.isdir(p):
            shutil.rmtree(p)
        os.makedirs(p)


def manifest_with_package():
    src = os.path.join(APP, "AndroidManifest.xml")
    text = open(src, encoding="utf-8").read()
    if re.search(r"<manifest[^>]*\bpackage\s*=", text):
        return src
    injected = re.sub(r"<manifest\b", '<manifest package="%s"' % PKG, text, count=1)
    out = os.path.join(BUILD, "AndroidManifest.xml")
    with open(out, "w", encoding="utf-8") as f:
        f.write(injected)
    return out


def ensure_keystore(tc):
    if os.path.exists(KS):
        return
    os.makedirs(os.path.dirname(KS), exist_ok=True)
    run([tc["keytool"], "-genkeypair", "-keystore", KS, "-storetype", "PKCS12",
         "-alias", KS_ALIAS, "-keyalg", "RSA", "-keysize", "2048", "-validity", "10950",
         "-storepass", KS_PASS, "-keypass", KS_PASS,
         "-dname", "CN=PixelSig, O=local, C=CN"])


def main():
    tc = toolchain()
    env = dict(os.environ)
    env["JAVA_HOME"] = os.path.dirname(os.path.dirname(tc["java"]))
    env["PATH"] = os.path.dirname(tc["java"]) + os.pathsep + env.get("PATH", "")
    prepare()

    # 1) resources -> flat zip
    res_zip = os.path.join(BUILD, "res.zip")
    run([tc["aapt2"], "compile", "--dir", os.path.join(APP, "res"), "-o", res_zip])

    # 2) link resources, generate R.java, embed manifest + assets
    base_apk = os.path.join(BUILD, "base.apk")
    run([tc["aapt2"], "link", "-o", base_apk,
         "-I", tc["android_jar"],
         "--manifest", manifest_with_package(),
         "-R", res_zip,
         "--java", os.path.join(BUILD, "gen"),
         "-A", os.path.join(APP, "assets"),
         "--min-sdk-version", MIN_SDK,
         "--target-sdk-version", TARGET_SDK,
         "--version-code", str(VERSION_CODE),
         "--version-name", VERSION_NAME,
         "--auto-add-overlay"])

    # 3) javac (android.jar as bootclasspath, xposed api compile-only)
    sources = glob.glob(os.path.join(APP, "java", "**", "*.java"), recursive=True)
    sources += glob.glob(os.path.join(BUILD, "gen", "**", "*.java"), recursive=True)
    run([tc["javac"], "-J-Duser.language=en", "-J-Duser.country=US",
         "-encoding", "UTF-8", "-source", "8", "-target", "8",
         "-Xlint:-options",
         "-classpath", tc["android_jar"] + os.pathsep + os.path.join(ROOT, "app", "libs", "xposed-api.jar"),
         "-d", os.path.join(BUILD, "classes")] + sources)

    # 4) d8 -> classes.dex
    classes = glob.glob(os.path.join(BUILD, "classes", "**", "*.class"), recursive=True)
    run([tc["d8"], "--release", "--min-api", MIN_SDK,
         "--lib", tc["android_jar"],
         "--output", os.path.join(BUILD, "dex")] + classes, env=env)
    dex = os.path.join(BUILD, "dex", "classes.dex")
    if not os.path.exists(dex):
        sys.exit("d8 produced no classes.dex")

    # 5) put dex into the aapt2 apk
    unsigned = os.path.join(BUILD, "unsigned.apk")
    shutil.copyfile(base_apk, unsigned)
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as z:
        z.write(dex, "classes.dex")

    # 6) align + sign (v2/v3)
    aligned = os.path.join(BUILD, "aligned.apk")
    run([tc["zipalign"], "-f", "-p", "4", unsigned, aligned])
    out_apk = os.path.join(DIST, "pixelsig_%s.apk" % VERSION_NAME)
    if os.environ.get("UNSIGNED") == "1":
        shutil.copyfile(aligned, out_apk)
        print("\nUNSIGNED APK: %s (%.1f KiB)" % (out_apk, os.path.getsize(out_apk) / 1024.0))
        return
    ensure_keystore(tc)
    run([tc["apksigner"], "sign",
         "--ks", KS, "--ks-pass", "pass:" + KS_PASS,
         "--ks-key-alias", KS_ALIAS, "--key-pass", "pass:" + KS_PASS,
         "--min-sdk-version", MIN_SDK,
         "--v1-signing-enabled", "false",
         "--v2-signing-enabled", "true",
         "--v3-signing-enabled", "true",
         "--out", out_apk, aligned], env=env)
    run([tc["apksigner"], "verify", "--print-certs", out_apk], env=env)

    print("\nAPK: %s  (%.1f KiB)" % (out_apk, os.path.getsize(out_apk) / 1024.0), flush=True)


if __name__ == "__main__":
    main()
