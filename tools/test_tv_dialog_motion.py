"""Keep new modal entry points from silently reintroducing a different animation policy."""
from pathlib import Path
import re
import unittest


SOURCE = Path(__file__).resolve().parents[1] / "launcher/app/src/main/java/com/gentv/tv"


class TvDialogMotionTest(unittest.TestCase):
    def test_all_app_popup_constructors_use_shared_entry_points(self):
        raw = re.compile(r"new\s+(?:android\.app\.)?Dialog\s*\(|"
                         r"new\s+(?:android\.app\.)?AlertDialog\.Builder\s*\(|"
                         r"new\s+(?:android\.widget\.)?PopupWindow\s*\(")
        bypasses = [p.name for p in SOURCE.glob("*.java") if raw.search(p.read_text(encoding="utf-8"))]
        self.assertEqual([], bypasses)

    def test_dialog_subclasses_share_the_window_policy(self):
        dialog_subclass = re.compile(
            r"\bclass\s+[a-zA-Z_$][\w$]*(?:\s*<[^{};]*?>)?\s+extends\s+"
            r"(?:android\.app\.)?Dialog\b(?=\s*(?:implements\b|\{))"
        )
        bypasses = [p.name for p in SOURCE.glob("*.java")
                    if p.name != "TvDialog.java"
                    and dialog_subclass.search(p.read_text(encoding="utf-8"))]
        self.assertEqual([], bypasses)

    def test_animation_overrides_stay_in_the_shared_policy(self):
        bypasses = [p.name for p in SOURCE.glob("*.java")
                    if p.name != "DialogMotion.java"
                    and re.search(r"\.(?:setAnimationStyle|setWindowAnimations)\s*\(", p.read_text(encoding="utf-8"))]
        self.assertEqual([], bypasses)


if __name__ == "__main__":
    unittest.main()
