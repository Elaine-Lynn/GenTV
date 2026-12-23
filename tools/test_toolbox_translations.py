"""Keep the toolbox and its immediate sheets localized in every supported locale."""
from collections import Counter
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "launcher/app/src/main/res"
JAVA = ROOT / "launcher/app/src/main/java/com/gentv/tv"
SCREENS = ("QuickSettingsActivity", "OpenOnStartDialog", "MemoryCleanupView", "AboutSheet", "HomeSettingsActivity")


def strings(folder):
    result = {}
    for path in folder.glob("*.xml"):
        for node in ET.parse(path).getroot():
            if node.tag == "string":
                name = node.attrib["name"]
                if name in result:
                    raise AssertionError(f"Duplicate string {name} in {folder.name}")
                result[name] = node
    return result


def placeholders(text):
    result = []
    implicit = 0
    for match in re.finditer(r"%(?:(\d+)\$)?([sd])", text):
        implicit += 1
        result.append((int(match[1]) if match[1] else implicit, match[2]))
    return Counter(result)


class ToolboxTranslationsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.base = strings(RES / "values")
        refs = set()
        for name in SCREENS:
            refs.update(re.findall(r"(?<!android\.)R\.string\.([A-Za-z0-9_]+)",
                                   (JAVA / f"{name}.java").read_text(encoding="utf-8")))
        # The GenTV wordmark is the same brand in all languages; font resources name assets.
        cls.required = {key for key in refs if key != "app_name"
                        and cls.base[key].get("translatable") != "false"}
        cls.locales = sorted(folder for folder in RES.glob("values-*") if (folder / "strings.xml").is_file())

    def test_every_supported_locale_covers_toolbox_and_sheets(self):
        self.assertTrue(self.locales)
        for folder in self.locales:
            local = strings(folder)
            for key in sorted(self.required):
                with self.subTest(locale=folder.name, key=key):
                    self.assertIn(key, local, "Toolbox text would fall back to English")
                    self.assertTrue("".join(local[key].itertext()).strip(), "Empty translation")

    def test_translations_preserve_format_arguments(self):
        for folder in self.locales:
            local = strings(folder)
            for key in sorted(self.required & local.keys()):
                with self.subTest(locale=folder.name, key=key):
                    self.assertEqual(placeholders("".join(self.base[key].itertext())),
                                     placeholders("".join(local[key].itertext())))

    def test_update_notes_remote_hints_cover_english_and_chinese(self):
        hints = {
            "values": ("Press → to scroll", "↑↓ Scroll · ← Back"),
            "values-zh-rCN": ("按 → 浏览", "↑↓ 滚动 · ← 返回"),
            "values-zh-rTW": ("按 → 瀏覽", "↑↓ 捲動 · ← 返回"),
        }
        for locale, (enter, focused) in hints.items():
            local = strings(RES / locale)
            with self.subTest(locale=locale):
                self.assertTrue("".join(local["update_release_notes"].itertext()).strip())
                self.assertEqual(enter, "".join(local["update_notes_scroll_hint"].itertext()))
                self.assertEqual(focused, "".join(local["update_notes_scroll_focused_hint"].itertext()))


if __name__ == "__main__":
    unittest.main()
