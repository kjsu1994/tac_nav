"""Extract an offline global low-zoom Protomaps v4 map using the official pmtiles CLI."""
import argparse
import datetime as dt
import hashlib
import json
import math
from pathlib import Path
import subprocess
from pack_map import describe, package

CHECKPOINTS = {
    "seoul": (37.5665, 126.9780),
    "tokyo": (35.6762, 139.6503),
    "london": (51.5074, -0.1278),
    "new_york": (40.7128, -74.0060),
    "sydney": (-33.8688, 151.2093),
    "cairo": (30.0444, 31.2357),
}


def lonlat_to_tile(lon, lat, zoom):
    n = 1 << zoom
    x = int((lon + 180.0) / 360.0 * n)
    lat_rad = math.radians(max(-85.0511287, min(85.0511287, lat)))
    y = int((1.0 - math.log(math.tan(lat_rad) + 1.0 / math.cos(lat_rad)) / math.pi) / 2.0 * n)
    return max(0, min(n - 1, x)), max(0, min(n - 1, y))


def verify_checkpoints(pmtiles_bin, archive_path, zoom):
    missing = []
    for name, (lat, lon) in CHECKPOINTS.items():
        x, y = lonlat_to_tile(lon, lat, zoom)
        # pmtiles tile prints raw tile bytes to stdout and exits 0 if present.
        result = subprocess.run([pmtiles_bin, "tile", str(archive_path), str(zoom), str(x), str(y)],
                                capture_output=True)
        if result.returncode != 0 or len(result.stdout) < 16:
            missing.append(f"{name} ({zoom}/{x}/{y})")
    if missing:
        raise ValueError("Missing checkpoint tiles: " + ", ".join(missing))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--pmtiles", default="pmtiles", help="Official go-pmtiles executable")
    parser.add_argument("--date", default=dt.date.today().isoformat(), help="Available Protomaps build date YYYY-MM-DD")
    parser.add_argument("--maxzoom", type=int, default=6, help="Maximum zoom level to embed (recommended: 6 or 7)")
    parser.add_argument("--cache", type=Path, default=None, help="Cache path for extracted PMTiles")
    parser.add_argument("--write-manifest", type=Path, default=None, help="Write pinned app asset manifest JSON")
    args = parser.parse_args()
    if not 0 <= args.maxzoom <= 10:
        parser.exit(1, "Error: --maxzoom for world basemap must be between 0 and 10\n")

    build_date = dt.date.fromisoformat(args.date)
    stamp = build_date.strftime("%Y%m%d")
    cache = args.cache or Path(f".map-cache/world-2d-{stamp}-z{args.maxzoom}.pmtiles")
    cache.parent.mkdir(parents=True, exist_ok=True)
    url = f"https://build.protomaps.com/{stamp}.pmtiles"

    if not cache.exists():
        subprocess.run([args.pmtiles, "extract", url, str(cache), f"--maxzoom={args.maxzoom}", "--download-threads=4"], check=True)
    subprocess.run([args.pmtiles, "verify", str(cache)], check=True)
    verify_checkpoints(args.pmtiles, cache, args.maxzoom)

    metadata = json.loads(subprocess.check_output([args.pmtiles, "show", str(cache), "--metadata"]))
    if not metadata.get("version", "").startswith("4."):
        raise ValueError("Requires Protomaps v4 schema")

    size, min_zoom, max_zoom, bounds = describe(cache, "protomaps-v4")
    if max_zoom != args.maxzoom:
        raise ValueError(f"Expected maxZoom={args.maxzoom}, got {max_zoom}")

    manifest = package(
        cache,
        args.output,
        f"전세계 기본 2D (z0~z{args.maxzoom})",
        0,
        metadata["planetiler:osm:osmosisreplicationtime"],
        "© OpenStreetMap contributors · Natural Earth · Protomaps",
        "ODbL produced work · https://www.openstreetmap.org/copyright",
        "protomaps-v4",
    )
    with args.output.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    args.output.with_suffix(args.output.suffix + ".sha256").write_text(f"{digest}  {args.output.name}\n", encoding="utf-8")
    info = dict(manifest=manifest, sourceUrl=url, metadata=metadata, packBytes=args.output.stat().st_size, packSha256=digest)
    args.output.with_suffix(".json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")

    if args.write_manifest:
        asset_manifest = dict(manifest)
        asset_manifest["tiles"] = dict(manifest["tiles"], path=f"world-2d-{stamp}-z{args.maxzoom}.pmtiles")
        args.write_manifest.parent.mkdir(parents=True, exist_ok=True)
        args.write_manifest.write_text(json.dumps(asset_manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    print("COMPLETE", args.output, args.output.stat().st_size, f"pmtiles={size}", f"bounds={bounds}", digest)


if __name__ == "__main__":
    main()
