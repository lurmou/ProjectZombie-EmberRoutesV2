#!/usr/bin/env python3
"""Static contract tests for SquadService.reconcileMembers pruning.

CI does not run Lua, so these guard the source-level contract that the
equivalent-transcription verification exercised:

- dismissMember only clears callsign/ROE/CQB overrides on immediate
  DISMISSED. A member dismissed via PENDING_STOP (moving vehicle) leaves
  the authoritative list asynchronously, so reconcile must prune those
  tables for ids no longer listed, or the stale entries resurrect on
  rejoin and get pushed back to Java on load.
- A missing authoritative list (Java bridge absent / version skew) is not
  "zero members": reconcile must return the cache without pruning, or the
  persisted custom member order is destroyed on the first poll.
- An authoritative empty table still prunes everything (health case).
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVICE = (
    ROOT
    / "Contents/mods/EmberRoutes/42/media/lua/client/EmberRoutes/Squad/SquadService.lua"
)


class SquadReconcilePruneTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = SERVICE.read_text(encoding="utf-8")
        start = cls.src.index("local function reconcileMembers()")
        end = cls.src.index("local function computeDigest")
        cls.body = cls.src[start:end]

    def test_missing_list_returns_cache_without_pruning(self):
        self.assertIn('if type(raw) ~= "table" then', self.body)
        self.assertIn("return state.cachedMembers", self.body)
        # Guard must run before any store mutation.
        self.assertLess(
            self.body.index('type(raw) ~= "table"'),
            self.body.index("s.memberOrder = nextOrder"),
        )

    def test_stale_overrides_pruned_with_member_order(self):
        self.assertIn(
            "for _, tbl in ipairs({ s.callsigns, s.memberRoe, s.memberCqb }) do",
            self.body,
        )
        self.assertIn("if not byId[id] then", self.body)
        self.assertIn("tbl[stale[i]] = nil", self.body)


if __name__ == "__main__":
    unittest.main()
