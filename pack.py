"""Assemble the APK payload with no third-party build packages."""
from pathlib import Path
import sys
import zipfile


def assemble(resources, dex_path, aar, root, output):
    with (
        zipfile.ZipFile(resources) as bundle,
        zipfile.ZipFile(aar) as core,
        zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=5) as apk,
    ):
        for entry in bundle.infolist():
            apk.writestr(entry, bundle.read(entry))
        for dex in sorted(Path(dex_path).glob("classes*.dex")):
            apk.write(dex, dex.name)
        for entry in core.namelist():
            if entry.startswith("jni/") and entry.endswith("/libgojni.so"):
                apk.writestr(entry.replace("jni/", "lib/", 1), core.read(entry))
            elif entry.startswith("assets/") and entry.endswith(".dat"):
                apk.writestr(entry, core.read(entry))
        for doc in sorted((Path(root) / "licenses").glob("*")):
            apk.write(doc, "assets/licenses/" + doc.name)


if __name__ == "__main__":
    action, *args = sys.argv[1:]
    if action == "extract-jar":
        source, target = args
        with zipfile.ZipFile(source) as aar:
            Path(target).write_bytes(aar.read("classes.jar"))
    elif action == "assemble":
        assemble(*args)
    else:
        sys.exit("Unknown packaging command")
