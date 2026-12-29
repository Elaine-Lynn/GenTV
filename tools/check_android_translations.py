#!/usr/bin/env python3
"""Check Android string resource coverage and format arguments by locale."""

import argparse
from collections import Counter
from pathlib import Path
import re
import xml.etree.ElementTree as ET


REPO = Path(__file__).resolve().parents[1]
RESOURCE_ROOTS = (
    REPO / "launcher/app/src/main/res",
    REPO / "launcher/gen-weather/src/main/res",
    REPO / "phone/app/src/main/res",
    REPO / "phone/framework/resources",
)
TYPES = {"string", "plurals", "string-array"}
LOCALE = re.compile(
    r"values-(?:mcc\d{3}-)?(?:mnc\d{1,3}-)?"
    r"(b\+[a-zA-Z0-9]+(?:\+[a-zA-Z0-9]+)*|[a-z]{2,3}(?:-r[A-Z]{2})?)(?:-.*)?"
)
FORMAT = re.compile(r"%(?:\d+\$)?[-#+ 0,(<]*\d*(?:\.\d+)?(?:[tT][a-zA-Z]|[bBhHsScCdoxXeEfgGaAn%])")
CONTROL_ESCAPE = re.compile(r"\\(?:[nrt@?\\]|u[0-9a-fA-F]{4})")
ALIAS = re.compile(r"@string/([\w.]+)")


def is_locale(directory):
    match = LOCALE.fullmatch(directory.name)
    return directory.is_dir() and match is not None and match[1] != "car"


def read_values(directory):
    result = {}
    for path in sorted(directory.glob("*.xml")):
        for element in ET.parse(path).getroot():
            kind = element.get("type") if element.tag == "item" else element.tag
            if kind not in TYPES:
                continue
            key = kind, element.attrib["name"]
            if key in result:
                raise ValueError(f"Duplicate {kind} {key[1]} in {directory}")
            result[key] = element
    return result


def text_signature(element, resources, refs=()):
    text = "".join(element.itertext()).strip()
    ref = ALIAS.fullmatch(text)
    if ref and ("string", ref[1]) in resources:
        if ref[1] in refs:
            raise ValueError(f"Circular string alias: {' -> '.join((*refs, ref[1]))}")
        return text_signature(resources["string", ref[1]], resources, (*refs, ref[1]))
    # Apostrophes and ampersands are language-specific punctuation. AAPT2
    # checks Android escaping and the XML parser checks entity syntax.
    return Counter(FORMAT.findall(text)), Counter(CONTROL_ESCAPE.findall(text))


def formats_match(kind, original, translated, default, local):
    if kind == "string":
        return text_signature(original, default) == text_signature(translated, local)
    if kind == "string-array":
        return [text_signature(item, default) for item in original] == [
            text_signature(item, local) for item in translated
        ]

    expected = {item.attrib["quantity"]: text_signature(item, default) for item in original}
    actual = {item.attrib["quantity"]: text_signature(item, local) for item in translated}
    return "other" in actual and all(
        signature == expected.get(quantity, expected.get("other")) for quantity, signature in actual.items()
    )


def scan(res, details):
    default = read_values(res / "values")
    required = {key for key, element in default.items() if element.get("translatable") != "false"}
    totals = Counter()
    for directory in sorted(path for path in res.iterdir() if is_locale(path)):
        translated = read_values(directory)
        local = {**default, **translated}
        missing = required - translated.keys()
        extra = translated.keys() - default.keys()
        mismatches = {
            key for key in required & translated.keys()
            if not formats_match(key[0], default[key], translated[key], default, local)
        }
        counts = {"missing": len(missing), "extra": len(extra), "format mismatch": len(mismatches)}
        print(f"  {directory.name}: " + ", ".join(f"{count} {label}" for label, count in counts.items()))
        if details:
            for label, keys in (("missing", missing), ("extra", extra), ("format mismatch", mismatches)):
                for kind, name in sorted(keys):
                    print(f"    {label}: {kind}/{name}")
        totals.update(counts)
        totals.update({"locales": 1})
    print(f"{res}: {totals['locales']} locales, {len(required)} translatable keys, "
          f"{totals['missing']} missing, {totals['extra']} extra, {totals['format mismatch']} format mismatches")
    return totals["missing"] + totals["extra"] + totals["format mismatch"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("res", nargs="*", type=Path, help="Android resource roots to check")
    parser.add_argument("--details", action="store_true", help="List keys for each issue")
    args = parser.parse_args()
    failures = sum(scan(root, args.details) for root in args.res or RESOURCE_ROOTS)
    return int(failures != 0)


if __name__ == "__main__":
    raise SystemExit(main())
