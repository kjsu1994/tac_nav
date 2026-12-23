"""Fetch clearest recent Sentinel-2 L2A TCI (10m RGB) scenes via public Earth Search STAC API
and package them into a Tac_Nav WebP/JPEG .tacmap pack using build_ngii_pack.

No login or API key required. Runs strictly on the PC; the Android app remains offline.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import subprocess
import tempfile
import urllib.request
from build_ngii_pack import build_mbtiles, default_pmtiles_bin
from pack_map import describe, package

STAC_URL = "https://earth-search.aws.element84.com/v1/search"
DEFAULT_BBOX = (124.0, 32.0, 132.0, 43.2)
MGRS_ID_RE = re.compile(r"_([0-9]{2}[A-Z]{3})_")


def mgrs_tile_key(feature: dict) -> str:
    props = feature.get("properties", {})
    if props.get("s2:mgrs_tile"):
        return str(props["s2:mgrs_tile"])
    match = MGRS_ID_RE.search(feature.get("id", ""))
    if match:
        return match.group(1)
    grid = props.get("grid:code")
    if grid:
        return str(grid)
    return feature["id"]


def visual_url(feature: dict) -> str | None:
    assets = feature.get("assets", {})
    for key in ("visual", "tci", "TCI"):
        href = assets.get(key, {}).get("href")
        if href and href.startswith(("https://", "http://")):
            return href
    return None


def _num_prop(props: dict, key: str, default: float) -> float:
    val = props.get(key)
    try:
        return float(val) if val is not None else default
    except (TypeError, ValueError):
        return default


def _scene_rank(feat: dict, max_cloud: float, max_nodata: float = 5.0, max_snow: float = 5.0) -> tuple:
    props = feat.get("properties", {})
    nodata = _num_prop(props, "s2:nodata_pixel_percentage", 0.0)
    snow = _num_prop(props, "s2:snow_ice_percentage", 0.0)
    cloud = _num_prop(props, "eo:cloud_cover", 100.0)
    date_int = int((props.get("datetime", "0000-00-00")[:10]).replace("-", "") or "0")
    cloud_tier = 0 if cloud <= max_cloud else 1
    nodata_tier = 0 if nodata <= max_nodata else (1 if nodata <= 20.0 else 2)
    snow_tier = 0 if snow <= max_snow else 1
    return (cloud_tier, nodata_tier, snow_tier, round(cloud, 1), round(nodata, 1), round(snow, 1), -date_int)


def select_best_scenes(
    features: list[dict],
    max_cloud: float = 15.0,
    max_nodata: float = 5.0,
    max_snow: float = 5.0,
    max_scenes_per_tile: int = 3,
) -> list[dict]:
    """Pick full-coverage, snow-free, clearest (and newest on tie) scene(s) per MGRS tile.

    When the primary scene still has nodata > max_nodata (e.g. a diagonal swath edge),
    additional complementary scenes are appended up to max_scenes_per_tile so downstream
    nodata-aware merging leaves no black gaps.
    """
    grouped: dict[str, list[dict]] = {}
    for feat in features:
        if not visual_url(feat):
            continue
        key = mgrs_tile_key(feat)
        grouped.setdefault(key, []).append(feat)

    selected = []
    for key in sorted(grouped):
        candidates = sorted(
            grouped[key],
            key=lambda f: _scene_rank(f, max_cloud=max_cloud, max_nodata=max_nodata, max_snow=max_snow),
        )
        primary = candidates[0]
        selected.append(primary)
        p_nodata = _num_prop(primary.get("properties", {}), "s2:nodata_pixel_percentage", 0.0)
        p_cloud = _num_prop(primary.get("properties", {}), "eo:cloud_cover", 100.0)
        if p_nodata > max_nodata and max_scenes_per_tile > 1:
            primary_date = primary.get("properties", {}).get("datetime", "")[:10]
            added = 0
            for extra in candidates[1:]:
                if added >= max_scenes_per_tile - 1:
                    break
                e_date = extra.get("properties", {}).get("datetime", "")[:10]
                e_cloud = _num_prop(extra.get("properties", {}), "eo:cloud_cover", 100.0)
                if e_date == primary_date and p_cloud <= max_cloud:
                    continue
                if e_cloud > max(max_cloud * 2.5, 45.0):
                    continue
                selected.append(extra)
                added += 1
    return selected


def search_scenes(bbox: tuple[float, float, float, float], start_date: str, end_date: str, limit_total: int = 4000) -> list[dict]:
    features: list[dict] = []
    body = {
        "collections": ["sentinel-2-l2a"],
        "bbox": list(bbox),
        "datetime": f"{start_date}T00:00:00Z/{end_date}T23:59:59Z",
        "limit": 100,
        "sortby": [{"field": "properties.eo:cloud_cover", "direction": "asc"}],
    }
    url: str | None = STAC_URL
    payload: dict | None = body
    while url and len(features) < limit_total:
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        req = urllib.request.Request(url, data=data, headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=30) as resp:
            page = json.loads(resp.read().decode("utf-8"))
        features.extend(page.get("features", []))
        next_link = next((lnk for lnk in page.get("links", []) if lnk.get("rel") == "next"), None)
        if not next_link:
            break
        url = next_link.get("href")
        if next_link.get("method", "GET").upper() == "POST":
            payload = next_link.get("body", body)
        else:
            payload = None
    return features


def download_file(url: str, target: Path) -> Path:
    if target.is_file() and target.stat().st_size > 1024:
        return target
    target.parent.mkdir(parents=True, exist_ok=True)
    part = target.with_suffix(target.suffix + ".part")
    with urllib.request.urlopen(url, timeout=180) as stream, part.open("wb") as out:
        expected = stream.headers.get("Content-Length")
        written = 0
        while block := stream.read(1024 * 1024):
            out.write(block)
            written += len(block)
        if expected and written != int(expected):
            raise IOError(f"Truncated download ({written} != {expected}): {url}")
    part.replace(target)
    return target


def parse_bbox(text: str) -> tuple[float, float, float, float]:
    parts = [float(x.strip()) for x in text.split(",")]
    if len(parts) != 4 or not (-180 <= parts[0] < parts[2] <= 180 and -85 <= parts[1] < parts[3] <= 85):
        raise ValueError("Invalid --bbox; expected west,south,east,north")
    return parts[0], parts[1], parts[2], parts[3]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, nargs="?", help="Output .tacmap path (omit with --list-only)")
    parser.add_argument("--bbox", default=",".join(map(str, DEFAULT_BBOX)), help="west,south,east,north (default: Korean Peninsula)")
    parser.add_argument("--start", default="2026-09-01", help="Start date YYYY-MM-DD")
    parser.add_argument("--end", default="2026-11-30", help="End date YYYY-MM-DD")
    parser.add_argument("--max-cloud", type=float, default=15.0, help="Preferred max cloud cover percent")
    parser.add_argument("--max-nodata", type=float, default=5.0, help="Preferred max nodata percent before adding fallback scenes")
    parser.add_argument("--max-snow", type=float, default=5.0, help="Preferred max snow/ice percent")
    parser.add_argument("--max-scenes-per-tile", type=int, default=3, help="Max scenes per MGRS tile for gap filling")
    parser.add_argument("--encode-workers", type=int, default=6, help="Parallel tile encode/resize threads")
    parser.add_argument("--name", default="한반도 최신 Sentinel-2 (2026)", help="Display name inside Tac_Nav")
    parser.add_argument("--minzoom", type=int, default=0)
    parser.add_argument("--maxzoom", type=int, default=14)
    parser.add_argument("--format", choices=("webp", "jpeg"), default="webp")
    parser.add_argument("--quality", type=int, default=82)
    parser.add_argument("--cache", type=Path, default=Path(".map-cache/sentinel2"))
    parser.add_argument("--pmtiles", default=default_pmtiles_bin())
    parser.add_argument("--workers", type=int, default=4, help="Parallel download threads (default: 4)")
    parser.add_argument("--list-only", action="store_true", help="Only query and print selected scenes without downloading")
    args = parser.parse_args()

    try:
        bbox = parse_bbox(args.bbox)
        features = search_scenes(bbox, args.start, args.end)
        selected = select_best_scenes(
            features,
            max_cloud=args.max_cloud,
            max_nodata=args.max_nodata,
            max_snow=args.max_snow,
            max_scenes_per_tile=max(1, args.max_scenes_per_tile),
        )
        if not selected:
            raise ValueError("No Sentinel-2 scenes found for the requested bbox/date range")

        tile_set = {mgrs_tile_key(f) for f in selected}
        print(f"Found {len(features)} candidate scenes -> selected {len(selected)} scenes across {len(tile_set)} MGRS tiles:")
        dates = []
        provenance_scenes = []
        for feat in selected:
            props = feat.get("properties", {})
            date_str = props.get("datetime", "")[:10]
            cloud = _num_prop(props, "eo:cloud_cover", 100.0)
            nodata = _num_prop(props, "s2:nodata_pixel_percentage", 0.0)
            snow = _num_prop(props, "s2:snow_ice_percentage", 0.0)
            tile = mgrs_tile_key(feat)
            href = visual_url(feat)
            dates.append(date_str)
            provenance_scenes.append({
                "tile": tile,
                "id": feat["id"],
                "date": date_str,
                "cloud": round(cloud, 2),
                "nodata": round(nodata, 2),
                "snow": round(snow, 2),
                "url": href,
            })
            print(f"  {tile:6s}  {feat['id']}  {date_str}  cloud={cloud:5.1f}%  nodata={nodata:5.1f}%  snow={snow:4.1f}%")

        if args.list_only:
            return
        if not args.output:
            raise ValueError("Output .tacmap path is required unless --list-only is set")
        if args.output.exists():
            raise ValueError(f"Output already exists: {args.output}")

        local_by_id: dict[str, Path] = {}
        with ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
            futures = {
                pool.submit(download_file, item["url"], args.cache / f"{item['id']}.tif"): item
                for item in provenance_scenes
            }
            done = 0
            for fut in as_completed(futures):
                item = futures[fut]
                local_by_id[item["id"]] = fut.result()
                done += 1
                print(f"Downloaded [{done}/{len(provenance_scenes)}] {item['id']}", flush=True)
        local_tiffs = [local_by_id[item["id"]] for item in provenance_scenes]

        captured = f"{min(dates)}/{max(dates)}" if min(dates) != max(dates) else min(dates)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="s2-") as tmp:
            mbtiles = Path(tmp) / "imagery.mbtiles"
            pmtiles = Path(tmp) / "imagery.pmtiles"
            bounds, tile_count = build_mbtiles(
                local_tiffs, mbtiles, args.name, args.minzoom, args.maxzoom, args.format, args.quality,
                clip_bounds=bbox,
                encode_workers=max(1, args.encode_workers),
            )
            subprocess.run([args.pmtiles, "convert", str(mbtiles), str(pmtiles)], check=True)
            subprocess.run([args.pmtiles, "verify", str(pmtiles)], check=True)
            size, low, high, actual_bounds = describe(pmtiles, "raster")
            manifest = package(
                pmtiles,
                args.output,
                args.name,
                10.0,
                captured,
                "Copernicus Sentinel-2 L2A / Element 84 Earth Search",
                f"Contains modified Copernicus Sentinel data ({captured[:4]})",
                "raster",
            )

        with args.output.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        args.output.with_suffix(args.output.suffix + ".sha256").write_text(f"{digest}  {args.output.name}\n", encoding="utf-8")
        info = dict(
            manifest=manifest,
            format=args.format,
            quality=args.quality,
            requestedBounds=list(bbox),
            scenes=provenance_scenes,
            tileCount=tile_count,
            pmtilesBytes=size,
            headerZoom=[low, high],
            headerBounds=actual_bounds,
            packBytes=args.output.stat().st_size,
            packSha256=digest,
        )
        args.output.with_suffix(".json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"COMPLETE {args.output} {args.output.stat().st_size} bytes ({tile_count:,} tiles, z{low}..z{high}, {args.format} q={args.quality}) SHA256={digest}")
    except (OSError, ValueError, sqlite3.Error, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Error: {error}\n")


if __name__ == "__main__":
    main()
