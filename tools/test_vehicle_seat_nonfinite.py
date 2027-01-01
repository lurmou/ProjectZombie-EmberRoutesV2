#!/usr/bin/env python3
"""Static contract tests for VehicleSeatRegistry door-distance scoring.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: seat selection initialized
the best score to +Infinity and accepted a candidate only on ``d < best``.
A NaN door distance (corrupt coordinates) or +Infinity (squared-distance
overflow) therefore vetoed every empty seat, contradicting hasCandidateSeat,
while -Infinity/negative values masqueraded as the nearest door. Scores must
be sanitized (unknown distance sorts last) and the first eligible candidate
must be accepted on eligibility, not on beating the +Infinity sentinel.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REGISTRY = (
    ROOT
    / "java-src/src/main/java/emberroutes/npc/brain/VehicleSeatRegistry.java"
)


class VehicleSeatNonFiniteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = REGISTRY.read_text(encoding="utf-8")

    def test_no_raw_door_distance_comparison(self):
        # Old shape: raw doorDistSq values compared against the sentinel.
        self.assertNotIn("? doorDistSq[entry] : 0.0F;", self.src)
        self.assertNotIn("? doorDistSq[s] : 0.0F;", self.src)
        self.assertNotIn("? doorDistSq[e] : 0.0F;", self.src)

    def test_sanitized_score_used_at_all_three_sites(self):
        self.assertIn("private static float doorScore(float[] doorDistSq, int seat)", self.src)
        self.assertEqual(self.src.count("doorScore(doorDistSq,"), 3)
        self.assertIn("Float.isFinite(d) && d >= 0.0F", self.src)
        self.assertIn("Float.POSITIVE_INFINITY", self.src)

    def test_first_candidate_accepted_on_eligibility(self):
        self.assertIn("bestDeepFinal < 1 || d < bestDeepScore", self.src)
        self.assertIn("bestDirect < 1 || d < bestDirectScore", self.src)
        self.assertIn("bestEntry < 1 || d < bestDist", self.src)


if __name__ == "__main__":
    unittest.main()
