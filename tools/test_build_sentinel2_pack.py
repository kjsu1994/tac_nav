import unittest
from build_sentinel2_pack import mgrs_tile_key, parse_bbox, select_best_scenes


def fake_scene(scene_id, date_str, cloud, nodata=0.0, snow=0.0):
    return {
        "id": scene_id,
        "properties": {
            "datetime": f"{date_str}T02:27:00Z",
            "eo:cloud_cover": cloud,
            "s2:nodata_pixel_percentage": nodata,
            "s2:snow_ice_percentage": snow,
        },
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

    def test_prefers_full_coverage_and_snow_free_over_partial_clear_scene(self):
        scenes = [
            fake_scene("S2B_52SDJ_20261130_0_L2A", "2026-11-30", 0.0, nodata=65.0, snow=0.0),
            fake_scene("S2A_52SDJ_20261128_0_L2A", "2026-11-28", 0.2, nodata=0.0, snow=40.0),
            fake_scene("S2C_52SDJ_20261015_0_L2A", "2026-10-15", 1.5, nodata=0.0, snow=0.0),
        ]
        chosen = select_best_scenes(scenes, max_cloud=15.0, max_nodata=5.0, max_snow=5.0)
        self.assertEqual([f["id"] for f in chosen], ["S2C_52SDJ_20261015_0_L2A"])

    def test_adds_fallback_scenes_when_primary_has_nodata(self):
        scenes = [
            fake_scene("S2B_52SEG_20261015_0_L2A", "2026-10-15", 0.0, nodata=42.0, snow=0.0),
            fake_scene("S2C_52SEG_20261020_0_L2A", "2026-10-20", 3.0, nodata=38.0, snow=0.0),
            fake_scene("S2A_52SEG_20261025_0_L2A", "2026-10-25", 80.0, nodata=10.0, snow=0.0),
        ]
        chosen = select_best_scenes(scenes, max_cloud=15.0, max_nodata=5.0, max_scenes_per_tile=3)
        self.assertEqual(
            [f["id"] for f in chosen],
            ["S2B_52SEG_20261015_0_L2A", "S2C_52SEG_20261020_0_L2A"],
        )

    def test_parse_bbox_validation(self):
        self.assertEqual(parse_bbox("124,32,132,43.2"), (124.0, 32.0, 132.0, 43.2))
        with self.assertRaises(ValueError):
            parse_bbox("132,32,124,43.2")


if __name__ == "__main__":
    unittest.main()
