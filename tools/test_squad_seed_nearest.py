#!/usr/bin/env python3
"""Static contract tests for SquadSlotSolver seed-tile search.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: the seed search expands in
Chebyshev rings, but a seed point hugging its tile corner can be Euclidean-
nearer to an outer-ring tile center than to a far inner-ring diagonal center
(seed (10.99, 10.99): ring-1 (9, 9) center is 2.11 away, ring-2 (12, 10)
center 1.59). Returning as soon as a ring yields a clear candidate therefore
seeded the connected component on the farther tile, possibly in another
room. The search must scan all three rings and keep the existing ordering:
clear segment first, then nearest center.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOLVER = ROOT / "java-src/src/main/java/emberroutes/npc/SquadSlotSolver.java"


class SquadSeedNearestTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = SOLVER.read_text(encoding="utf-8")
        start = cls.src.index("private static int findSeedTileIndex")
        end = cls.src.index("private static float chooseElasticWidthScale")
        cls.body = cls.src[start:end]

    def test_no_early_return_after_first_clear_ring(self):
        self.assertNotIn("if (bestIdx >= 0 && foundClear)", self.body)

    def test_clear_first_then_nearest_ordering_kept(self):
        self.assertIn("if (segClear && (!foundClear || dSq < bestDistSq))", self.body)
        self.assertIn("else if (!foundClear && dSq < bestDistSq)", self.body)

    def test_all_three_rings_scanned(self):
        self.assertIn("for (int r = 1; r <= 3; r++)", self.body)


if __name__ == "__main__":
    unittest.main()
