#!/usr/bin/env python3
"""Static contract tests for garage-door edge ownership.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: a garage-door segment sits
on the north/west edge of its square, so the edge belongs to the south/east
square (same convention as the hoppable checks). Checking only the origin
square missed southward/eastward entry (NPC pushes against the closed door
until stuck-repath fails) and falsely flagged indoor movement away from the
door (actuator opened the door behind the NPC). Both the corridor portal
test and the actuator must resolve the edge square by direction sign.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CORRIDOR = ROOT / "java-src/src/main/java/emberroutes/npc/EmberCorridor.java"
ACTUATOR = ROOT / "java-src/src/main/java/emberroutes/npc/EmberPortalActuator.java"


class GarageDoorEdgeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.corridor = CORRIDOR.read_text(encoding="utf-8")
        cls.actuator = ACTUATOR.read_text(encoding="utf-8")

    def test_edge_ownership_helper(self):
        self.assertIn("public static boolean edgeOwnedByTargetSquare(int dx, int dy)", self.corridor)
        self.assertIn("return dx > 0 || dy > 0;", self.corridor)

    def test_corridor_checks_edge_square_not_origin(self):
        self.assertIn(
            "IsoGridSquare garageEdge = edgeOwnedByTargetSquare(dx, dy) ? b : a;",
            self.corridor,
        )
        self.assertIn("garageEdge.getGarageDoor(true)", self.corridor)
        self.assertIn("garageEdge.getGarageDoor(false)", self.corridor)
        self.assertNotIn("a.getGarageDoor(", self.corridor)

    def test_actuator_checks_edge_square_not_origin(self):
        self.assertIn(
            "IsoGridSquare garageEdge = EmberCorridor.edgeOwnedByTargetSquare(dx, dy) ? toSq : fromSq;",
            self.actuator,
        )
        self.assertIn("garageEdge.getGarageDoor(true)", self.actuator)
        self.assertIn("garageEdge.getGarageDoor(false)", self.actuator)
        self.assertNotIn("fromSq.getGarageDoor(", self.actuator)


if __name__ == "__main__":
    unittest.main()
