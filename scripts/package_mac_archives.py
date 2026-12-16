#!/usr/bin/env python3
"""Create macOS .tar.gz and .zip archives with proper Unix permissions from Windows."""

import argparse
import os
import stat
import struct
import tarfile
import zipfile


EXECUTABLE_EXTS = (".dylib", ".jnilib", ".so", ".sh")

ICNS_PNG_TYPES = (
    (b"icp4", "app_icon_16.png"),
    (b"icp5", "app_icon_32.png"),
    (b"icp6", "app_icon_64.png"),
    (b"ic07", "app_icon_128.png"),
    (b"ic08", "app_icon_256.png"),
    (b"ic09", "app_icon_512.png"),
)


def build_icns(icons_dir: str, out_icns_path: str):
    chunks = []
    for icon_type, filename in ICNS_PNG_TYPES:
        png_path = os.path.join(icons_dir, filename)
        if not os.path.isfile(png_path):
            continue
        with open(png_path, "rb") as f:
            data = f.read()
        chunks.append(icon_type + struct.pack(">I", 8 + len(data)) + data)
    if not chunks:
        return
    body = b"".join(chunks)
    header = b"icns" + struct.pack(">I", 8 + len(body))
    os.makedirs(os.path.dirname(out_icns_path), exist_ok=True)
    with open(out_icns_path, "wb") as f:
        f.write(header + body)


def is_executable_app_file(rel_path: str) -> bool:
    norm = rel_path.replace("\\", "/")
    if "/Contents/MacOS/" in norm:
        return True
    return norm.lower().endswith(EXECUTABLE_EXTS)


def iter_jre_entries(jre_tar_path: str):
    with tarfile.open(jre_tar_path, "r:gz") as jre_tf:
        members = jre_tf.getmembers()
        prefix = None
        for m in members:
            norm = m.name.lstrip("./")
            idx = norm.find("/Contents/Home/")
            if idx != -1:
                prefix = norm[: idx + len("/Contents/Home/")]
                break
        if prefix is None:
            for m in members:
                norm = m.name.lstrip("./")
                if "/" in norm:
                    prefix = norm.split("/", 1)[0] + "/"
                    break
        if prefix is None:
            prefix = ""

        for m in members:
            norm = m.name.lstrip("./")
            if not norm.startswith(prefix):
                continue
            rel = norm[len(prefix):].strip("/")
            if not rel:
                continue
            data = None
            if m.isfile():
                f = jre_tf.extractfile(m)
                data = f.read() if f is not None else b""
            yield m, rel, data


def build_archives(app_dir: str, out_tar_gz: str, out_zip: str, jre_tar_path: str = None):
    app_name = os.path.basename(os.path.normpath(app_dir))

    with tarfile.open(out_tar_gz, "w:gz") as out_tf, zipfile.ZipFile(
        out_zip, "w", compression=zipfile.ZIP_DEFLATED
    ) as out_zf:
        # 1. Add .app contents (excluding jre if we stream it from jre_tar_path)
        for root, dirs, files in os.walk(app_dir):
            dirs.sort()
            files.sort()
            rel_root = os.path.relpath(root, app_dir)
            rel_root_unix = "" if rel_root == "." else rel_root.replace("\\", "/")

            if jre_tar_path and (
                rel_root_unix == "Contents/Resources/jre"
                or rel_root_unix.startswith("Contents/Resources/jre/")
            ):
                dirs[:] = []
                continue

            arc_dir = app_name if not rel_root_unix else f"{app_name}/{rel_root_unix}"
            ti_dir = tarfile.TarInfo(arc_dir)
            ti_dir.type = tarfile.DIRTYPE
            ti_dir.mode = 0o755
            out_tf.addfile(ti_dir)

            zi_dir = zipfile.ZipInfo(arc_dir + "/")
            zi_dir.create_system = 3
            zi_dir.external_attr = (stat.S_IFDIR | 0o755) << 16
            out_zf.writestr(zi_dir, b"")

            for fn in files:
                full_path = os.path.join(root, fn)
                arc_file = f"{arc_dir}/{fn}"
                if jre_tar_path and arc_file.startswith(f"{app_name}/Contents/Resources/jre/"):
                    continue
                mode = 0o755 if is_executable_app_file(arc_file) else 0o644
                with open(full_path, "rb") as f:
                    data = f.read()

                ti = tarfile.TarInfo(arc_file)
                ti.size = len(data)
                ti.mode = mode
                ti.mtime = int(os.path.getmtime(full_path))
                with open(full_path, "rb") as f:
                    out_tf.addfile(ti, f)

                zi = zipfile.ZipInfo(arc_file)
                zi.create_system = 3
                zi.external_attr = (stat.S_IFREG | mode) << 16
                zi.compress_type = zipfile.ZIP_DEFLATED
                out_zf.writestr(zi, data)

        # 2. Stream JRE entries directly from temurin8_jre_mac.tar.gz preserving mode & symlinks
        if jre_tar_path and os.path.isfile(jre_tar_path):
            jre_base = f"{app_name}/Contents/Resources/jre"
            ti_jre_dir = tarfile.TarInfo(jre_base)
            ti_jre_dir.type = tarfile.DIRTYPE
            ti_jre_dir.mode = 0o755
            out_tf.addfile(ti_jre_dir)

            zi_jre_dir = zipfile.ZipInfo(jre_base + "/")
            zi_jre_dir.create_system = 3
            zi_jre_dir.external_attr = (stat.S_IFDIR | 0o755) << 16
            out_zf.writestr(zi_jre_dir, b"")

            for m, rel, data in iter_jre_entries(jre_tar_path):
                arc_name = f"{jre_base}/{rel}"
                ti = tarfile.TarInfo(arc_name)
                ti.type = m.type
                ti.mode = m.mode if m.mode else (0o755 if m.isdir() else 0o644)
                ti.mtime = m.mtime
                ti.linkname = m.linkname
                if m.isfile():
                    import io

                    ti.size = len(data)
                    out_tf.addfile(ti, io.BytesIO(data))

                    zi = zipfile.ZipInfo(arc_name)
                    zi.create_system = 3
                    zi.external_attr = (stat.S_IFREG | (ti.mode & 0o777)) << 16
                    zi.compress_type = zipfile.ZIP_DEFLATED
                    out_zf.writestr(zi, data)
                elif m.isdir():
                    out_tf.addfile(ti)
                    zi = zipfile.ZipInfo(arc_name + "/")
                    zi.create_system = 3
                    zi.external_attr = (stat.S_IFDIR | (ti.mode & 0o777)) << 16
                    out_zf.writestr(zi, b"")
                elif m.issym():
                    out_tf.addfile(ti)
                    zi = zipfile.ZipInfo(arc_name)
                    zi.create_system = 3
                    zi.external_attr = (stat.S_IFLNK | 0o777) << 16
                    out_zf.writestr(zi, m.linkname.encode("utf-8"))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-dir", required=True)
    parser.add_argument("--tar-gz", required=True)
    parser.add_argument("--zip", required=True)
    parser.add_argument("--jre-tar", default=None)
    parser.add_argument("--icons-dir", default=None)
    args = parser.parse_args()
    if args.icons_dir and os.path.isdir(args.icons_dir):
        icns_path = os.path.join(args.app_dir, "Contents", "Resources", "OculusJJ.icns")
        build_icns(args.icons_dir, icns_path)
    build_archives(args.app_dir, args.tar_gz, args.zip, args.jre_tar)


if __name__ == "__main__":
    main()
