import unittest
from build_sentinel2_pack import mgrs_tile_key, parse_bbox, select_best_scenes


def fake_scene(scene_id, date_str, cloud):
    return {
        "id": scene_id,
        "properties": {"datetime": f"{date_str}T02:27:00Z", "eo:cloud_cover": cloud},
        "assets": {"visual": {"href": f"https://example.org/{scene_id}/TCI.tif"}},
    }


class Sentinel2PackTests(unittest.TestCase):
    def test_mgrs_key_extraction(self):
        self.assertEqual(mgrs_tile_key(fake_scene("S2C_52SCG_20261122_0_L2A", "2026-11-22", 2.2)), "52SCG")

    def test_selects_clearest_and_newest_tie_breaker(self):
        scenes = [
            fake_scene("S2B_52SCG_20261107_0_L2A", "2026-11-07", 1.0),
            fake_scene("S2C_52SCG_20261122_0_L2A", "2026-11-22", 1.0),
            fake_scene("S2A_52SCG_20261212_0_L2A", "2026-12-12", 21.0),
            fake_scene("S2B_52SDG_20261210_0_L2A", "2026-12-10", 40.0),
        ]
        chosen = select_best_scenes(scenes, max_cloud=15.0)
        ids = [f["id"] for f in chosen]
        self.assertEqual(ids, ["S2C_52SCG_20261122_0_L2A", "S2B_52SDG_20261210_0_L2A"])

    def test_parse_bbox_validation(self):
        self.assertEqual(parse_bbox("124,32,132,43.2"), (124.0, 32.0, 132.0, 43.2))
        with self.assertRaises(ValueError):
            parse_bbox("132,32,124,43.2")


if __name__ == "__main__":
    unittest.main()
