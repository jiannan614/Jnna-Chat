#!/usr/bin/env python3
"""Builds the app's merged UI font: Inter (Latin/digits) + MiSans (Chinese) per weight.

Why merged instead of a fallback chain: Compose's FontFamily cannot express a per-character
fallback across multiple weights. A merged file carries both glyph sets with one cmap, so
`Font(R.font.jnna_sans_regular, FontWeight.Normal)` renders Latin from Inter and hanzi from MiSans
in the same run.

Pipeline per weight:
  1. Scale Inter from its 2048 upem to MiSans's 1000 upem (a merge across coordinate systems
     would render at 2× size otherwise).
  2. Subset MiSans to GB2312 (6763 hanzi + symbol rows) — a full-range CJK font is 7-8 MB per
     weight; the subset lands at ~1.8 MB.
  3. Keep only the render-time core tables on both sides and rewrite `post` as format 3.0.
     fontTools' merger compares every shared table field; the vendored fonts differ in STAT /
     post-name metadata, which aborts the merge (`NotImplemented` comparison).
  4. Merge, then write the name / OS-2 / head records for the target weight.

Usage (from the repo root):
    python scripts/build-app-font.py /path/to/inter-dir /path/to/misans-ttf-dir

Sources (keep these in sync with the font notes in the project wiki):
  * Inter  — https://github.com/rsms/inter (SIL OFL 1.1). TTF static weights, e.g. via the
             @expo-google-fonts/inter npm package.
  * MiSans — https://hyperos.mi.com/font/download (free for commercial use). MiSans.zip contains
             MiSans/ttf/MiSans-{Regular,Medium,Semibold,Bold}.ttf.

Outputs app/src/main/res/font/jnna_sans_{regular,medium,semibold,bold}.ttf.
"""
import os
import sys

from fontTools.merge import Merger
from fontTools.ttLib import TTFont
from fontTools.ttLib.scaleUpem import scale_upem
from fontTools.ttLib.tables._p_o_s_t import table__p_o_s_t

CORE_TABLES = {"cmap", "glyf", "head", "hhea", "hmtx", "loca", "maxp", "name", "OS/2"}
FAMILY = "Inter MiSans"

# The MiSans license requires that the copyright notice travel with every copy of the font, and
# that software using the font says so. Inter's OFL requires the same. Both notices are written
# into the merged file's name table so the obligation ships with the bytes, not only in NOTICE.md.
COPYRIGHT = (
    "Inter: Copyright 2016 The Inter Project Authors (https://github.com/rsms/inter), "
    "SIL Open Font License 1.1. "
    "MiSans: Copyright \u00a9 2020-2025 Beijing Xiaomi Mobile Software Co.,Ltd. "
    "All Rights Reserved., MiSans Font Intellectual Property License Agreement."
)
TRADEMARK = "Inter is a trademark of rsms. MiSans is a trademark of Xiaomi Inc."
DESIGNER = (
    "Rasmus Andersson (Inter); "
    "Beijing Xiaomi Mobile Software Co.,Ltd & Hanyi Fonts (MiSans)"
)
VENDOR = "The Inter Project Authors; Beijing Xiaomi Mobile Software Co.,Ltd & Hanyi Fonts"
VENDOR_URL = "https://hyperos.mi.com/font"
LICENSE_DESC = (
    "Latin and digits from Inter (SIL OFL 1.1, https://openfontlicense.org). "
    "Hanzi and full-width punctuation from MiSans (MiSans Font Intellectual Property License "
    "Agreement, https://hyperos.mi.com/font). "
    "This file is a GB2312 subset of MiSans merged with Inter; glyph outlines are unmodified."
)
LICENSE_URL = "https://openfontlicense.org"

# (Inter file, MiSans file, style name, OS/2 weight class, is bold, output resource name)
WEIGHTS = [
    ("Inter_400Regular.ttf", "MiSans-Regular.ttf", "Regular", 400, False, "jnna_sans_regular.ttf"),
    ("Inter_500Medium.ttf", "MiSans-Medium.ttf", "Medium", 500, False, "jnna_sans_medium.ttf"),
    ("Inter_600SemiBold.ttf", "MiSans-Semibold.ttf", "SemiBold", 600, False, "jnna_sans_semibold.ttf"),
    ("Inter_700Bold.ttf", "MiSans-Bold.ttf", "Bold", 700, True, "jnna_sans_bold.ttf"),
]


def gb2312_charset() -> str:
    chars = set()
    for high in range(0xA1, 0xF8):
        for low in range(0xA1, 0xFF):
            try:
                chars.add(bytes([high, low]).decode("gb2312"))
            except UnicodeDecodeError:
                pass
    # Punctuation every chat surface shows that sits outside the GB2312 symbol rows.
    chars.update("·×÷…—～‘’“”《》【】〈〉％℃㎡")
    return "".join(sorted(chars))


def normalize_core(src: str, dst: str) -> None:
    font = TTFont(src)
    for tag in list(font.keys()):
        if tag != "GlyphOrder" and tag not in CORE_TABLES:
            del font[tag]
    post = table__p_o_s_t()
    post.formatType = 3.0
    post.italicAngle = 0.0
    post.underlinePosition = 0
    post.underlineThickness = 0
    post.isFixedPitch = 0
    post.minMemType42 = 0
    post.maxMemType42 = 0
    post.minMemType1 = 0
    post.maxMemType1 = 0
    font["post"] = post
    font.save(dst)
    font.close()


def rename(font: TTFont, style: str, weight_class: int, bold: bool) -> None:
    full = f"{FAMILY} {style}"
    records = {
        0: COPYRIGHT,
        1: FAMILY,
        2: style,
        3: f"{full};v1",
        4: full,
        6: f"InterMiSans-{style}",
        7: TRADEMARK,
        8: VENDOR,
        9: DESIGNER,
        11: VENDOR_URL,
        12: VENDOR_URL,
        13: LICENSE_DESC,
        14: LICENSE_URL,
        16: FAMILY,
        17: style,
    }
    for name_id, value in records.items():
        font["name"].setName(value, name_id, 3, 1, 0x409)
    for name_id, value in records.items():
        font["name"].setName(value, name_id, 1, 0, 0)
    os2 = font["OS/2"]
    os2.usWeightClass = weight_class
    if bold:
        os2.fsSelection = (os2.fsSelection & ~0x40) | 0x20
    else:
        os2.fsSelection = (os2.fsSelection & ~0x20) | 0x40
    font["head"].macStyle = 0x01 if bold else 0x00


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    inter_dir, misans_dir = sys.argv[1], sys.argv[2]
    out_dir = os.path.join("app", "src", "main", "res", "font")
    os.makedirs(out_dir, exist_ok=True)

    charset_path = ".font-charset.txt"
    with open(charset_path, "w", encoding="utf-8") as handle:
        handle.write(gb2312_charset())

    try:
        for inter_file, misans_file, style, weight_class, bold, res_name in WEIGHTS:
            inter_path = os.path.join(inter_dir, inter_file)
            misans_path = os.path.join(misans_dir, misans_file)

            inter = TTFont(inter_path)
            if inter["head"].unitsPerEm != 1000:
                scale_upem(inter, 1000)
            inter.save("tmp_inter.ttf")
            inter.close()

            status = os.system(
                f'pyftsubset "{misans_path}" --text-file="{charset_path}" '
                f'--output-file=tmp_misans.ttf --layout-features="*"'
            )
            if status != 0:
                print(f"pyftsubset failed for {misans_file}")
                return 1

            normalize_core("tmp_inter.ttf", "tmp_inter_n.ttf")
            normalize_core("tmp_misans.ttf", "tmp_misans_n.ttf")

            merged = Merger().merge(["tmp_inter_n.ttf", "tmp_misans_n.ttf"])
            rename(merged, style, weight_class, bold)
            out_path = os.path.join(out_dir, res_name)
            merged.save(out_path)
            merged.close()
            size_mb = os.path.getsize(out_path) / (1024 * 1024)
            print(f"{out_path}: {size_mb:.2f} MB")
    finally:
        for leftover in ("tmp_inter.ttf", "tmp_misans.ttf", "tmp_inter_n.ttf",
                         "tmp_misans_n.ttf", charset_path):
            if os.path.exists(leftover):
                os.remove(leftover)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
