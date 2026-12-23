from pathlib import Path
import tempfile
import unittest
from build_ngii_pack import (
    collect_tiffs,
    lonlat_to_tile_xy,
    suggest_max_zoom,
    tile_bounds_3857,
    xyz_to_tms,
)


class NgiiPackTests(unittest.TestCase):
    def test_tile_math_and_tms_flip(self):
        x, y = lonlat_to_tile_xy(126.9780, 37.5665, 14)
        self.assertTrue(0 <= x < (1 << 14) and 0 <= y < (1 << 14))
        self.assertEqual(xyz_to_tms(xyz_to_tms(y, 14), 14), y)
        left, bottom, right, top = tile_bounds_3857(x, y, 14)
        self.assertLess(left, right)
        self.assertLess(bottom, top)

    def test_suggest_max_zoom_matches_resolution(self):
        self.assertEqual(suggest_max_zoom(10.0), 14)
        self.assertEqual(suggest_max_zoom(0.5), 18)
        self.assertEqual(suggest_max_zoom(0.25), 19)
        with self.assertRaises(ValueError):
            suggest_max_zoom(0.0)

    def test_collect_tiffs_scans_and_rejects_empty(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with self.assertRaises(ValueError):
                collect_tiffs(root)
            nested = root / "sub"
            nested.mkdir()
            tif_a = root / "a.tif"
            tif_b = nested / "b.TIFF"
            other = root / "readme.txt"
            tif_a.write_bytes(b"")
            tif_b.write_bytes(b"")
            other.write_bytes(b"")
            self.assertEqual(collect_tiffs(root, recursive=True), [tif_a, tif_b])
            self.assertEqual(collect_tiffs(root, recursive=False), [tif_a])
            with self.assertRaises(ValueError):
                collect_tiffs(other)


if __name__ == "__main__":
    unittest.main()
