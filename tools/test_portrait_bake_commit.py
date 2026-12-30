#!/usr/bin/env python3
"""Static contract tests for portrait bake commit-on-success.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: the cached fingerprint must
only be committed after a successful bake. Committing it before the bake
means a failed rebake (atlas not ready, exception) keeps the old texture but
records it as the new appearance, so it is never retried; a null bake result
must likewise keep the stale portrait instead of clearing it. Failed attempts
for the same fingerprint are throttled by elapsed (monotonic) time.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BAKERY = ROOT / "java-src/src/main/java/emberroutes/npc/NpcPortraitBakery.java"


class PortraitBakeCommitTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = BAKERY.read_text(encoding="utf-8")

    def test_fingerprint_committed_only_after_successful_bake(self):
        self.assertEqual(self.src.count("slot.visualFingerprint = fp;"), 1)
        self.assertLess(
            self.src.index("if (baked != null)"),
            self.src.index("slot.visualFingerprint = fp;"),
        )
        self.assertIn("slot.bodyTexture = baked;", self.src)
        self.assertNotIn("slot.bodyTexture = DeadBodyAtlas.instance", self.src)

    def test_failed_attempt_throttled_per_fingerprint(self):
        self.assertIn("slot.lastAttemptFingerprint == fp", self.src)
        self.assertIn("slot.hasAttempted = true;", self.src)
        self.assertIn("&& !recentlyAttemptedSame", self.src)

    def test_retry_interval_uses_monotonic_clock(self):
        self.assertIn("System.nanoTime()", self.src)
        self.assertNotIn("System.currentTimeMillis()", self.src)


if __name__ == "__main__":
    unittest.main()
