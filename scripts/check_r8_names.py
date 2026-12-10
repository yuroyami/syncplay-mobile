#!/usr/bin/env python3
"""Checks that R8 kept every class and member that native code or ServiceLoader finds by name.

The full APK and the AAB are obfuscated (androidApp/proguard-rules.pro). Native libraries find
Java code by its original names (Java_ symbols, FindClass, GetMethodID, RegisterNatives), and a
rename or a removal fails only at run time, on a device. This check reads the built file and the
R8 mapping of the same build instead. It needs dexdump from the Android build-tools.

Usage:
    python3 scripts/check_r8_names.py <apk-or-aab> <mapping.txt> [--dexdump PATH]

It fails when:
  1. a class that a native library names (Java_ symbol, FindClass path, type in a JNI descriptor)
     was renamed, or was removed while other classes of the same library stay;
  2. a native method of such a class is bound neither by a Java_ symbol nor by a name string in a
     native library (RegisterNatives in JNI_OnLoad);
  3. a member of such a class was renamed, and a native library holds its original name and its
     JNI descriptor (GetMethodID, GetFieldID);
  4. a member in CALLBACKS, which native code calls, is missing;
  5. a META-INF/services file names a service that R8 renamed, or lists a class that is missing
     or has no public constructor without arguments, and the dex still loads that service;
  6. a string passed to Class.forName or ClassLoader.loadClass names a class that R8 renamed,
     except the lookups in FALLBACKS, which work without the class.
"""
import argparse, collections, os, re, shutil, subprocess, sys, tempfile, zipfile

# Members that native code calls back, as "class path": ["name descriptor"]. GetMethodID strings
# alone do not say which class they belong to, so these come from the libraries' JNI sources.
CALLBACKS = {
    "io/github/yuroyami/kiteffmpeg/Internals": ["onNativeLog (ILjava/lang/String;Ljava/lang/String;)V"],
    "io/github/yuroyami/kiteffmpeg/JniHandleException": ["<init> (Ljava/lang/String;)V"],
    "io/github/yuroyami/kiteffmpeg/JniNativeException": ["<init> (Ljava/lang/String;)V"],
    "io/github/yuroyami/kiteffmpeg/JniByteIo": [
        "read ([BI)I", "seek (JI)J", "size ()J", "seekable ()Z", "location ()Ljava/lang/String;",
        "tags ()[Ljava/lang/String;"],
    "io/github/yuroyami/kiteffmpeg/JniByteOpener": [
        "open (Ljava/lang/String;)Lio/github/yuroyami/kiteffmpeg/JniByteIo;",
        "close (Lio/github/yuroyami/kiteffmpeg/JniByteIo;)V"],
    "io/github/yuroyami/kiteffmpeg/JniByteSink": ["write ([BI)I", "seek (J)J"],
    "io/github/yuroyami/libmpvkt/stream/MpvStreamProvider": [
        "open (Ljava/lang/String;)Lio/github/yuroyami/libmpvkt/stream/MpvStream;"],
    "io/github/yuroyami/libmpvkt/stream/MpvStream": [
        "read (Ljava/nio/ByteBuffer;)I", "seek (J)J", "size ()J", "isSeekable ()Z", "close ()V",
        "cancel ()V"],
    "androidx/media3/decoder/ffmpeg/FfmpegAudioDecoder": [
        "growOutputBuffer (Landroidx/media3/decoder/SimpleDecoderOutputBuffer;I)Ljava/nio/ByteBuffer;"],
}
# Reflective lookups of renamed classes that are safe, with the reason.
FALLBACKS = {
    "androidx.compose.ui.platform.AndroidCompositionLocals_androidKt":
        "savedstate-compose falls back to its own LocalSavedStateRegistryOwner",
    "kotlinx.coroutines.internal.StackTraceRecoveryKt": "debug-only stack trace recovery",
    "kotlin.coroutines.jvm.internal.BaseContinuationImpl": "debug-only stack trace recovery",
}
PLATFORM = ("java/", "javax/", "android/", "dalvik/", "libcore/", "sun/", "com/android/",
            "org/json/", "org/w3c/", "org/xml/", "org/xmlpull/", "org/apache/http/")
CLASS_PATH = re.compile(r"^[a-z][a-z0-9_]*(?:/[a-z0-9_]+)+/[A-Z][A-Za-z0-9_$]*$")
DESC_TYPE = re.compile(r"L([a-z][a-z0-9_]*(?:/[A-Za-z0-9_$]+)+);")
JNI_TYPES = {"int": "I", "long": "J", "boolean": "Z", "byte": "B", "char": "C", "short": "S",
             "float": "F", "double": "D", "void": "V"}
failures, notes = [], []


def jni_type(java):
    dims = java.count("[]")
    base = java.replace("[]", "")
    return "[" * dims + JNI_TYPES.get(base, "L" + base.replace(".", "/") + ";")


def unmangle(sym):
    """Java_pkg_Cls_method[__sig] -> ("pkg/Cls", "method")."""
    body = sym[len("Java_"):].split("__")[0]
    parts, cur, i = [], "", 0
    while i < len(body):
        c = body[i]
        if c == "_" and i + 1 < len(body) and body[i + 1] in "0123":
            d = body[i + 1]
            if d == "0":
                cur += chr(int(body[i + 2:i + 6], 16)); i += 6; continue
            cur += {"1": "_", "2": ";", "3": "["}[d]; i += 2; continue
        if c == "_":
            parts.append(cur); cur = ""
        else:
            cur += c
        i += 1
    parts.append(cur)
    return "/".join(parts[:-1]), parts[-1]


def strings_of(data):
    return {m.decode("ascii") for m in re.findall(rb"[\x20-\x7e]{2,}", data)}


def read_mapping(path):
    classes, members, cur = {}, collections.defaultdict(list), None
    member = re.compile(r"^\s+(?:\d+:\d+:)?(\S+) ([^\s(.]+)(?:\(([^)]*)\))?(?::\d+)*(?::\d+)? -> (\S+)$")
    for line in open(path, encoding="utf-8", errors="replace"):
        if line.startswith("#"):
            continue
        if not line.startswith(" "):
            orig, _, new = line.rstrip().rstrip(":").partition(" -> ")
            cur = orig.replace(".", "/")
            classes[cur] = new.replace(".", "/")
            continue
        m = member.match(line)
        if m and cur:
            ret, name, args, new = m.groups()
            desc = (jni_type(ret) if args is None else
                    "(" + "".join(jni_type(a) for a in args.split(",") if a) + ")" + jni_type(ret))
            members[cur].append((name, desc, new))
    return classes, members


def read_dex(dexdump, path):
    """Returns ({class path: {"name descriptor": access}}, [(class, looked-up name)], {loaded services}, generic)."""
    classes, lookups, services, generic = {}, [], set(), False
    cls = name = desc = None
    regs = {}
    keep = ("invoke", "if-", "goto", "return", "throw", "iput", "sput", "aput", "packed-switch",
            "sparse-switch", "fill-array-data", "monitor", "nop", "check-cast")
    insn = re.compile(r"\|[0-9a-f]{4}: (\S+) ?(.*)$")
    proc = subprocess.Popen([dexdump, "-d", path], stdout=subprocess.PIPE, text=True, errors="replace")
    for line in proc.stdout:
        s = line.strip()
        if s.startswith("Class descriptor"):
            cls = s.split("'")[1][1:-1]; classes[cls] = {}; continue
        if s.startswith("name") and s.count("'") == 2:
            name = s.split("'")[1]; desc = None; regs = {}; continue
        if s.startswith("type") and s.count("'") == 2 and name is not None:
            desc = s.split("'")[1]; continue
        if s.startswith("access") and name is not None and desc is not None:
            classes[cls][f"{name} {desc}"] = s; name = None; continue
        m = insn.search(s)
        if not m:
            continue
        op, rest = m.groups()
        reg = rest.split(",")[0].strip()
        if op.startswith("const-string"):
            v = re.search(r', "(.*)" // string@', rest)
            if v:
                regs[reg] = ("str", v.group(1))
            continue
        if op == "const-class":
            regs[reg] = ("cls", rest.split(",")[1].split("//")[0].strip()[1:-1])
            continue
        if op.startswith("invoke"):
            args = re.match(r"\{(.*?)\}", rest).group(1)
            if ".." in args:
                a, b = (x.strip() for x in args.split(".."))
                args = [a[0] + str(i) for i in range(int(a[1:]), int(b[1:]) + 1)]
            else:
                args = [x.strip() for x in args.split(",") if x.strip()]
            if "Ljava/lang/Class;.forName:" in rest or "Ljava/lang/ClassLoader;.loadClass:" in rest:
                i = 1 if "loadClass" in rest else 0
                if len(args) > i and regs.get(args[i], ("",))[0] == "str":
                    lookups.append((cls, regs[args[i]][1]))
            elif "Ljava/util/ServiceLoader;.load" in rest:
                if args and regs.get(args[0], ("",))[0] == "cls":
                    services.add(regs[args[0]][1])
                else:
                    generic = True
            continue
        if not op.startswith(keep) and reg[:1] in "vp":
            regs.pop(reg, None)
    proc.wait()
    return classes, lookups, services, generic


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("archive"); ap.add_argument("mapping")
    ap.add_argument("--dexdump", default=shutil.which("dexdump") or "dexdump")
    a = ap.parse_args()
    zf = zipfile.ZipFile(a.archive)
    names = zf.namelist()
    base = "base/" if "base/manifest/AndroidManifest.xml" in names else ""
    root = "base/root/" if base else ""
    dex_names = [n for n in names if re.fullmatch(re.escape(base) + (r"dex/" if base else "") + r"classes\d*\.dex", n)]
    so_names = [n for n in names if re.fullmatch(re.escape(base) + r"lib/[^/]+/[^/]+\.so", n)]
    if not dex_names or not so_names:
        sys.exit(f"check_r8_names: no dex or no native library in {a.archive}")
    mapped, members = read_mapping(a.mapping)

    dex, lookups, loaded, generic = {}, [], set(), False
    with tempfile.TemporaryDirectory() as tmp:
        for n in dex_names:
            p = os.path.join(tmp, os.path.basename(n))
            with open(p, "wb") as f:
                f.write(zf.read(n))
            c, l, sv, g = read_dex(a.dexdump, p)
            dex.update(c); lookups.extend(l); loaded |= sv; generic |= g

    libs = collections.defaultdict(set)          # library file name -> strings (all ABIs)
    for n in so_names:
        libs[os.path.basename(n)] |= strings_of(zf.read(n))

    # 1. Classes that native code names.
    named = collections.defaultdict(set)         # class path -> libraries
    symbols = collections.defaultdict(set)       # class path -> methods bound by Java_ symbols
    for lib, strs in libs.items():
        for s in strs:
            if s.startswith("Java_"):
                c, m = unmangle(s); named[c].add(lib); symbols[c].add(m)
            elif CLASS_PATH.match(s):
                named[s].add(lib)
            elif s.startswith("(") or s.startswith("L"):
                for t in DESC_TYPE.findall(s):
                    named[t].add(lib)
    present = collections.defaultdict(list)
    absent = collections.defaultdict(list)
    for c, owners in named.items():
        if c.startswith(PLATFORM):
            continue
        for lib in owners:
            (present if c in dex else absent)[lib].append(c)
        if c not in dex and mapped.get(c, c) != c and not mapped[c].startswith("R8$$REMOVED"):
            failures.append(f"{c} is renamed to {mapped[c]}, but {', '.join(sorted(owners))} finds it by name")
    unused = set()                               # libraries whose Java side R8 removed whole
    for lib, gone in absent.items():
        gone = [c for c in gone if mapped.get(c, c) == c or mapped[c].startswith("R8$$REMOVED")]
        if gone and present.get(lib):
            failures.append(f"{lib} names {', '.join(sorted(gone))}, which R8 removed, while it still binds "
                            f"{', '.join(sorted(present[lib]))}")
        elif gone:
            unused.add(lib)
            notes.append(f"{lib}: its classes are all removed as unused ({', '.join(sorted(gone))})")

    # 2. and 3. Members of the classes that native code names.
    for c in sorted(x for x in named if x in dex):
        strs = set().union(*(libs[lib] for lib in named[c]))
        for key, access in dex[c].items():
            m = key.split(" ")[0]
            if "NATIVE" in access and m not in symbols[c] and m not in strs:
                failures.append(f"native {c}.{key} has no Java_ symbol and no RegisterNatives name")
        for name, desc, new in members.get(c, []):
            if name.startswith("<") or name not in strs or desc not in strs:
                continue
            if f"{name} {desc}" not in dex[c]:
                failures.append(f"{c}.{name} {desc} is renamed to {new} or removed, but a native library "
                                f"holds its name and descriptor")

    # 4. Callbacks.
    for c, wanted in CALLBACKS.items():
        if c not in dex:
            if named.get(c) and not named[c] <= unused:
                failures.append(f"{c} is missing, and native code calls it")
            continue
        for key in wanted:
            if key not in dex[c]:
                failures.append(f"{c}.{key} is missing, and native code calls it")

    # 5. ServiceLoader files.
    for n in names:
        if not n.startswith(root + "META-INF/services/") or n.endswith("/"):
            continue
        service = n.rsplit("/", 1)[1].replace(".", "/")
        if service not in dex:
            if mapped.get(service, service) != service:
                failures.append(f"{n} names {service}, which R8 renamed to {mapped[service]}")
            continue
        if service not in loaded and not generic:
            notes.append(f"{n}: no ServiceLoader call reads it (R8 replaced the lookup or removed it)")
            continue
        for impl in zf.read(n).decode("utf-8").splitlines():
            impl = impl.split("#")[0].strip().replace(".", "/")
            if not impl:
                continue
            ctor = dex.get(impl, {}).get("<init> ()V", "")
            if "PUBLIC" not in ctor:
                failures.append(f"{n} lists {impl}, which is missing or has no public constructor without arguments")

    # 6. Class.forName and ClassLoader.loadClass with a stale name.
    for where, value in sorted(set(lookups)):
        c = value.replace(".", "/")
        if mapped.get(c, c) != c and value not in FALLBACKS:
            failures.append(f"{where} looks up \"{value}\" by name, but R8 renamed it to {mapped[c]}")

    for n in notes:
        print("note:", n)
    for f in failures:
        print("FAIL:", f)
    print(f"check_r8_names: {len(named)} classes named by {len(libs)} native libraries, "
          f"{len(failures)} failures")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
