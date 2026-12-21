"""Q33B reference in metres. Reuse the two-light fixture and forward projection."""
import math
import unittest

from verify_lights import D, lower, project, upper

GAP = upper[1] - lower[1]
LIMIT = 0.4  # Provisional axial pull limit for the offline experiment only.


def lift(x, y, depth):
    """Move a paper sample towards the fixed reference eye along its viewing ray."""
    if not all(map(math.isfinite, (x, y, depth))) or not 0 <= depth <= LIMIT:
        raise ValueError("Invalid ink point or pull depth")
    scale = (D - depth) / D
    return (x * scale, upper[1] + (y - upper[1]) * scale, D - depth)


def linked_ridge(x, y, depth):
    # The second projection is a construction rule. No visible second shadow needed.
    return project(lower, lift(x, y, depth))[:2]


def hump(u, center):
    distance = min(1.0, abs(u - center) / 0.2)
    return 0.5 * (1.0 + math.cos(math.pi * distance))


class WhaleChecks(unittest.TestCase):
    def test_curved_back(self):
        # Same asymmetric silhouette, moved at three different points.
        for i in range(129):
            u = i / 128
            x = u - 0.5
            y = 0.04 + 0.11 * math.sin(math.pi * u) * (1.3 - u)
            for center in (0.25, 0.5, 0.75):
                previous = None
                for pull in (0.0, 0.1, 0.25, 0.4):
                    depth = pull * hump(u, center)
                    px, py, pz = project(upper, lift(x, y, depth))
                    for got, want in zip((px, py, pz), (x, y, D)):
                        self.assertAlmostEqual(got, want, delta=1e-9)
                    rx, ry = linked_ridge(x, y, depth)
                    self.assertAlmostEqual(rx, x, delta=1e-9)
                    # Closed form, independently compared with the projected point.
                    self.assertAlmostEqual(ry, y + GAP * depth / (D - depth), delta=1e-9)
                    if previous is not None and depth > 0:
                        self.assertGreater(ry, previous)
                    previous = ry

    def test_reference_point(self):
        self.assertAlmostEqual(linked_ridge(0.2, 0.12, 0.4)[1], 0.27)
        self.assertAlmostEqual(linked_ridge(0.2, 0.12, 0.0)[1], 0.12)

    def test_side_view(self):
        # An observer 30 cm to the side should see a 7.5 cm paper-plane shift.
        side = (0.3, upper[1], 0.0)
        x, y, _ = project(side, lift(0.2, 0.12, 0.4))
        self.assertAlmostEqual(x, 0.125)
        self.assertAlmostEqual(y, 0.12)

    def test_invalid_depth(self):
        for d in (-0.01, LIMIT + 0.01, D, math.nan, math.inf):
            with self.assertRaises(ValueError):
                lift(0.1, 0.2, d)


if __name__ == "__main__":
    unittest.main(verbosity=2)
