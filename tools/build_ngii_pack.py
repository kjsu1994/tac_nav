"""Convert local GeoTIFF aerial/satellite imagery (e.g., NGII orthophotos) into a Tac_Nav WebP/JPEG .tacmap pack.

Runs strictly on the PC. Requires packages from tools/requirements-map.txt and Pillow, plus go-pmtiles CLI.
Supports any input CRS (EPSG:5179, EPSG:5186, EPSG:5181, EPSG:4326, EPSG:3857, etc.).
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
import hashlib
import io
import json
import math
from pathlib import Path
import sqlite3
import subprocess
import tempfile
from pack_map import describe, package

EARTH_HALF = 20037508.342789244
MAX_LAT = 85.0511287798066
TILE_SIZE = 256
CHUNK_TILES = 8  # 8x8 = 2048x2048 px reads per WarpedVRT call


def lonlat_to_tile_xy(lon: float, lat: float, zoom: int) -> tuple[int, int]:
    lat = max(-MAX_LAT, min(MAX_LAT, lat))
    n = 1 << zoom
    x = int((lon + 180.0) / 360.0 * n)
    y = int((1.0 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2.0 * n)
    return max(0, min(n - 1, x)), max(0, min(n - 1, y))


def tile_bounds_3857(x: int, y: int, zoom: int) -> tuple[float, float, float, float]:
    span = (EARTH_HALF * 2.0) / (1 << zoom)
    left = -EARTH_HALF + x * span
    right = left + span
    top = EARTH_HALF - y * span
    bottom = top - span
    return left, bottom, right, top


def xyz_to_tms(y: int, zoom: int) -> int:
    return (1 << zoom) - 1 - y


def suggest_max_zoom(resolution_meters: float, latitude: float = 37.0) -> int:
    """Return the highest Web Mercator zoom whose ground resolution fits the source."""
    if not (math.isfinite(resolution_meters) and resolution_meters > 0):
        raise ValueError("Resolution must be positive and finite")
    cos_lat = max(0.1, abs(math.cos(math.radians(latitude))))
    exact = math.log2(156543.03392 * cos_lat / resolution_meters)
    return max(0, min(20, math.ceil(exact)))


def collect_tiffs(target: Path, recursive: bool = True) -> list[Path]:
    if target.is_file():
        if target.suffix.lower() not in (".tif", ".tiff"):
            raise ValueError(f"Expected GeoTIFF file (.tif/.tiff): {target}")
        return [target]
    if not target.is_dir():
        raise ValueError(f"Input path does not exist: {target}")
    pattern = "**/*" if recursive else "*"
    files = sorted(p for p in target.glob(pattern) if p.is_file() and p.suffix.lower() in (".tif", ".tiff"))
    if not files:
        raise ValueError(f"No .tif/.tiff files found in: {target}")
    return files


def default_pmtiles_bin() -> str:
    local = Path(__file__).resolve().parents[1] / ".tools/pmtiles/pmtiles.exe"
    return str(local) if local.is_file() else "pmtiles"


def encode_tile(rgb, fmt: str, quality: int) -> bytes:
    from PIL import Image
    buf = io.BytesIO()
    img = Image.fromarray(rgb, mode="RGB")
    if fmt == "webp":
        img.save(buf, format="WEBP", quality=quality, method=4)
    else:
        img.save(buf, format="JPEG", quality=quality, optimize=True)
    return buf.getvalue()


def encode_rgba_png(rgb, mask) -> bytes:
    import numpy as np
    from PIL import Image
    rgba = np.empty((TILE_SIZE, TILE_SIZE, 4), dtype=np.uint8)
    rgba[:, :, :3] = rgb
    rgba[:, :, 3] = np.where(mask, 255, 0).astype(np.uint8)
    buf = io.BytesIO()
    Image.fromarray(rgba, mode="RGBA").save(buf, format="PNG", compress_level=1)
    return buf.getvalue()


def decode_rgba_png(blob: bytes):
    import numpy as np
    from PIL import Image
    with Image.open(io.BytesIO(blob)) as im:
        arr = np.asarray(im.convert("RGBA"))
    return arr[:, :, :3].copy(), (arr[:, :, 3] > 0)


def build_mbtiles(
    inputs: list[Path],
    mbtiles_path: Path,
    name: str,
    min_zoom: int,
    max_zoom: int,
    fmt: str,
    quality: int,
    clip_bounds: tuple[float, float, float, float] | None = None,
    encode_workers: int = 1,
) -> tuple[list[float], int]:
    import numpy as np
    from PIL import Image
    import rasterio
    from rasterio.vrt import WarpedVRT
    from rasterio.warp import Resampling, transform_bounds
    from rasterio.windows import Window

    # 1) Measure combined WGS84 bounds across all input GeoTIFFs.
    wgs_bounds = []
    for path in inputs:
        with rasterio.open(path) as src:
            if src.crs is None:
                raise ValueError(f"Missing CRS metadata in GeoTIFF: {path}")
            wgs_bounds.append(transform_bounds(src.crs, "EPSG:4326", *src.bounds, densify_pts=21))

    west = max(-180.0, min(b[0] for b in wgs_bounds))
    south = max(-MAX_LAT, min(b[1] for b in wgs_bounds))
    east = min(180.0, max(b[2] for b in wgs_bounds))
    north = min(MAX_LAT, max(b[3] for b in wgs_bounds))
    if clip_bounds is not None:
        west = max(west, clip_bounds[0])
        south = max(south, clip_bounds[1])
        east = min(east, clip_bounds[2])
        north = min(north, clip_bounds[3])
    if not (west < east and south < north):
        raise ValueError(f"Invalid combined WGS84 bounds: {[west, south, east, north]}")

    gx0, gy0 = lonlat_to_tile_xy(west, north, max_zoom)
    gx1, gy1 = lonlat_to_tile_xy(east, south, max_zoom)
    print(f"Bounds WGS84: [{west:.6f}, {south:.6f}, {east:.6f}, {north:.6f}]")
    print(f"Base zoom z{max_zoom}: x={gx0}..{gx1}, y={gy0}..{gy1} ({(gx1 - gx0 + 1) * (gy1 - gy0 + 1):,} max grid)")

    with closing(sqlite3.connect(mbtiles_path)) as db:
        db.executescript(
            "PRAGMA journal_mode=WAL;"
            "PRAGMA synchronous=NORMAL;"
            "CREATE TABLE metadata(name TEXT PRIMARY KEY, value TEXT);"
            "CREATE TABLE tiles(zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB);"
            "CREATE UNIQUE INDEX tile_index ON tiles(zoom_level, tile_column, tile_row);"
            "CREATE TABLE partial(tx INTEGER, ty INTEGER, rgba BLOB, PRIMARY KEY(tx, ty));"
        )
        meta = {
            "name": name,
            "format": fmt,
            "type": "baselayer",
            "version": "1.0",
            "bounds": f"{west},{south},{east},{north}",
            "center": f"{(west + east) / 2:.6f},{(south + north) / 2:.6f},{min_zoom}",
            "minzoom": str(min_zoom),
            "maxzoom": str(max_zoom),
        }
        db.executemany("INSERT INTO metadata VALUES (?, ?)", list(meta.items()))

        with ThreadPoolExecutor(max_workers=max(1, encode_workers)) as pool:
            # 2) Stream scene-by-scene in 8x8 tile chunks (only 1 open GeoTIFF handle at a time).
            for idx, (path, sb_wgs) in enumerate(zip(inputs, wgs_bounds), start=1):
                sw, ss, se, sn = (
                    max(west, sb_wgs[0]),
                    max(south, sb_wgs[1]),
                    min(east, sb_wgs[2]),
                    min(north, sb_wgs[3]),
                )
                if not (sw < se and ss < sn):
                    continue
                sx0, sy0 = max(gx0, lonlat_to_tile_xy(sw, sn, max_zoom)[0]), max(gy0, lonlat_to_tile_xy(sw, sn, max_zoom)[1])
                sx1, sy1 = min(gx1, lonlat_to_tile_xy(se, ss, max_zoom)[0]), min(gy1, lonlat_to_tile_xy(se, ss, max_zoom)[1])

                written = 0
                with rasterio.open(path) as src:
                    with WarpedVRT(src, crs="EPSG:3857", resampling=Resampling.bilinear, add_alpha=True) as vrt:
                        bands = [1, 2, 3] if vrt.count >= 3 else [1, 1, 1]
                        alpha_idx = 4 if vrt.count >= 4 else None
                        for cy in range(sy0, sy1 + 1, CHUNK_TILES):
                            ch_y1 = min(sy1, cy + CHUNK_TILES - 1)
                            rows_t = ch_y1 - cy + 1
                            for cx in range(sx0, sx1 + 1, CHUNK_TILES):
                                ch_x1 = min(sx1, cx + CHUNK_TILES - 1)
                                cols_t = ch_x1 - cx + 1
                                left, _, _, top = tile_bounds_3857(cx, cy, max_zoom)
                                _, bottom, right, _ = tile_bounds_3857(ch_x1, ch_y1, max_zoom)
                                win = vrt.window(left, bottom, right, top)
                                out_h, out_w = rows_t * TILE_SIZE, cols_t * TILE_SIZE
                                full_win = Window(0, 0, vrt.width, vrt.height)
                                try:
                                    clip = win.intersection(full_win)
                                except Exception:
                                    continue
                                if clip.width <= 0 or clip.height <= 0:
                                    continue
                                x_off = max(0, min(out_w, round((clip.col_off - win.col_off) / win.width * out_w)))
                                y_off = max(0, min(out_h, round((clip.row_off - win.row_off) / win.height * out_h)))
                                sub_w = max(0, min(out_w - x_off, round(clip.width / win.width * out_w)))
                                sub_h = max(0, min(out_h - y_off, round(clip.height / win.height * out_h)))
                                if sub_w <= 0 or sub_h <= 0:
                                    continue
                                sub_data = vrt.read(
                                    bands,
                                    window=clip,
                                    out_shape=(3, sub_h, sub_w),
                                    resampling=Resampling.bilinear,
                                )
                                data = np.zeros((3, out_h, out_w), dtype=np.uint8)
                                data[:, y_off:y_off + sub_h, x_off:x_off + sub_w] = sub_data
                                mask_all = np.zeros((out_h, out_w), dtype=bool)
                                if alpha_idx is not None:
                                    sub_mask = vrt.read(
                                        alpha_idx,
                                        window=clip,
                                        out_shape=(sub_h, sub_w),
                                        resampling=Resampling.nearest,
                                    ) > 0
                                    mask_all[y_off:y_off + sub_h, x_off:x_off + sub_w] = sub_mask
                                else:
                                    mask_all[y_off:y_off + sub_h, x_off:x_off + sub_w] = np.any(sub_data != 0, axis=0)
                                if not mask_all.any():
                                    continue
                                rgb_all = np.transpose(data, (1, 2, 0))
                                mask_all &= np.any(rgb_all != 0, axis=2)
                                if not mask_all.any():
                                    continue

                                full_jobs = []
                                for dy in range(rows_t):
                                    ty = cy + dy
                                    tms_y = xyz_to_tms(ty, max_zoom)
                                    y0p, y1p = dy * TILE_SIZE, (dy + 1) * TILE_SIZE
                                    for dx in range(cols_t):
                                        tx = cx + dx
                                        x0p, x1p = dx * TILE_SIZE, (dx + 1) * TILE_SIZE
                                        tmask = mask_all[y0p:y1p, x0p:x1p]
                                        if not tmask.any():
                                            continue
                                        if db.execute(
                                            "SELECT 1 FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?",
                                            (max_zoom, tx, tms_y),
                                        ).fetchone():
                                            continue
                                        trgb = rgb_all[y0p:y1p, x0p:x1p]
                                        prow = db.execute("SELECT rgba FROM partial WHERE tx=? AND ty=?", (tx, ty)).fetchone()
                                        if prow is None:
                                            if tmask.all():
                                                full_jobs.append((tx, tms_y, trgb))
                                            else:
                                                db.execute(
                                                    "INSERT INTO partial VALUES (?, ?, ?)",
                                                    (tx, ty, encode_rgba_png(trgb, tmask)),
                                                )
                                        else:
                                            prev_rgb, prev_mask = decode_rgba_png(prow[0])
                                            fill_new = tmask & ~prev_mask
                                            if not fill_new.any():
                                                continue
                                            prev_rgb[fill_new] = trgb[fill_new]
                                            merged_mask = prev_mask | tmask
                                            if merged_mask.all():
                                                db.execute("DELETE FROM partial WHERE tx=? AND ty=?", (tx, ty))
                                                full_jobs.append((tx, tms_y, prev_rgb))
                                            else:
                                                db.execute(
                                                    "UPDATE partial SET rgba=? WHERE tx=? AND ty=?",
                                                    (encode_rgba_png(prev_rgb, merged_mask), tx, ty),
                                                )
                                if full_jobs:
                                    if encode_workers > 1 and len(full_jobs) > 1:
                                        blobs = list(pool.map(lambda j: encode_tile(j[2], fmt, quality), full_jobs))
                                    else:
                                        blobs = [encode_tile(j[2], fmt, quality) for j in full_jobs]
                                    db.executemany(
                                        "INSERT INTO tiles VALUES (?, ?, ?, ?)",
                                        [(max_zoom, j[0], j[1], b) for j, b in zip(full_jobs, blobs)],
                                    )
                                    written += len(full_jobs)
                                db.commit()
                print(f"  [{idx}/{len(inputs)}] {path.name} -> +{written:,} finalized tiles", flush=True)

            flushed = 0
            for tx, ty, blob in db.execute("SELECT tx, ty, rgba FROM partial").fetchall():
                rgb, _ = decode_rgba_png(blob)
                db.execute(
                    "INSERT OR REPLACE INTO tiles VALUES (?, ?, ?, ?)",
                    (max_zoom, tx, xyz_to_tms(ty, max_zoom), encode_tile(rgb, fmt, quality)),
                )
                flushed += 1
            db.execute("DROP TABLE partial")
            db.commit()

            tile_count = db.execute("SELECT COUNT(*) FROM tiles WHERE zoom_level=?", (max_zoom,)).fetchone()[0]
            if tile_count == 0:
                raise ValueError("No non-empty imagery tiles were produced from the input GeoTIFF(s)")
            print(f"Rendered {tile_count:,} base tiles at z{max_zoom} (flushed {flushed:,} edge tiles)", flush=True)

            def _build_parent(item):
                px, py, children = item
                mosaic = Image.new("RGB", (TILE_SIZE * 2, TILE_SIZE * 2))
                for dx, dy, raw in children:
                    with Image.open(io.BytesIO(raw)) as t:
                        mosaic.paste(t.convert("RGB"), (dx * TILE_SIZE, dy * TILE_SIZE))
                down = np.asarray(mosaic.resize((TILE_SIZE, TILE_SIZE), Image.Resampling.LANCZOS))
                return (px, xyz_to_tms(py, zoom), encode_tile(down, fmt, quality))

            # 3) Build pyramid overviews down to min_zoom in batched parallel chunks.
            for zoom in range(max_zoom - 1, min_zoom - 1, -1):
                prev = zoom + 1
                parents = set()
                for (px, p_tms) in db.execute("SELECT tile_column, tile_row FROM tiles WHERE zoom_level = ?", (prev,)):
                    parents.add((px // 2, xyz_to_tms(p_tms, prev) // 2))
                parent_list = sorted(parents)
                built = 0
                for start in range(0, len(parent_list), 512):
                    chunk = parent_list[start:start + 512]
                    work = []
                    for x, y in chunk:
                        children = []
                        for dy in (0, 1):
                            for dx in (0, 1):
                                row = db.execute(
                                    "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
                                    (prev, x * 2 + dx, xyz_to_tms(y * 2 + dy, prev)),
                                ).fetchone()
                                if row:
                                    children.append((dx, dy, row[0]))
                        if children:
                            work.append((x, y, children))
                    if work:
                        if encode_workers > 1 and len(work) > 1:
                            encoded = list(pool.map(_build_parent, work))
                        else:
                            encoded = [_build_parent(w) for w in work]
                        db.executemany(
                            "INSERT OR REPLACE INTO tiles VALUES (?, ?, ?, ?)",
                            [(zoom, ex, ey, eb) for ex, ey, eb in encoded],
                        )
                        db.commit()
                        built += len(encoded)
                        tile_count += len(encoded)
                print(f"Built overview z{zoom}: {built:,} tiles", flush=True)

        db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
        return [west, south, east, north], tile_count


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path, help="Input GeoTIFF file or directory of .tif/.tiff files")
    parser.add_argument("output", type=Path, help="Output .tacmap path (must not already exist)")
    parser.add_argument("--name", required=True, help="Display name inside Tac_Nav")
    parser.add_argument("--resolution", type=float, required=True, help="Source resolution in metres/pixel (e.g. 0.25, 0.5)")
    parser.add_argument("--captured", required=True, help="Capture date or range (e.g. 2025 or 2025-04-01/2025-06-30)")
    parser.add_argument("--source", required=True, help="Visible attribution string")
    parser.add_argument("--license", required=True, help="License / usage terms")
    parser.add_argument("--minzoom", type=int, default=0, help="Minimum zoom level (default: 0)")
    parser.add_argument("--maxzoom", type=int, default=None, help="Maximum zoom level (auto-calculated from --resolution if omitted)")
    parser.add_argument("--format", choices=("webp", "jpeg"), default="webp", help="Tile image format (default: webp)")
    parser.add_argument("--quality", type=int, default=80, help="WebP/JPEG quality 1..100 (default: 80)")
    parser.add_argument("--pmtiles", default=default_pmtiles_bin(), help="Official go-pmtiles CLI path")
    parser.add_argument("--no-recursive", action="store_true", help="Do not scan subdirectories")
    args = parser.parse_args()

    try:
        if args.output.exists():
            raise ValueError(f"Output already exists: {args.output}")
        if not 1 <= args.quality <= 100:
            raise ValueError("--quality must be between 1 and 100")
        inputs = collect_tiffs(args.input, recursive=not args.no_recursive)
        max_zoom = args.maxzoom if args.maxzoom is not None else suggest_max_zoom(args.resolution)
        if not (0 <= args.minzoom <= max_zoom <= 22):
            raise ValueError(f"Invalid zoom range: {args.minzoom}..{max_zoom}")

        args.output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="ngii-") as tmp:
            mbtiles = Path(tmp) / "imagery.mbtiles"
            pmtiles = Path(tmp) / "imagery.pmtiles"
            bounds, tile_count = build_mbtiles(inputs, mbtiles, args.name, args.minzoom, max_zoom, args.format, args.quality)
            subprocess.run([args.pmtiles, "convert", str(mbtiles), str(pmtiles)], check=True)
            subprocess.run([args.pmtiles, "verify", str(pmtiles)], check=True)
            size, low, high, actual_bounds = describe(pmtiles, "raster")
            manifest = package(pmtiles, args.output, args.name, args.resolution, args.captured, args.source, args.license, "raster")

        with args.output.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        args.output.with_suffix(args.output.suffix + ".sha256").write_text(f"{digest}  {args.output.name}\n", encoding="utf-8")
        info = dict(
            manifest=manifest,
            format=args.format,
            quality=args.quality,
            inputCount=len(inputs),
            tileCount=tile_count,
            pmtilesBytes=size,
            headerZoom=[low, high],
            headerBounds=actual_bounds,
            requestedBounds=bounds,
            packBytes=args.output.stat().st_size,
            packSha256=digest,
        )
        args.output.with_suffix(".json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"COMPLETE {args.output} {args.output.stat().st_size} bytes ({tile_count:,} tiles, z{low}..z{high}, {args.format} q={args.quality}) SHA256={digest}")
    except (OSError, ValueError, sqlite3.Error, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Error: {error}\n")


if __name__ == "__main__":
    main()
