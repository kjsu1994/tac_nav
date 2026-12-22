"""Generate optimized Android launcher icons and in-app brand logo from a source RGBA PNG."""
import argparse
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
BG_COLOR = (0x1A, 0x22, 0x1D, 255)
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}


def trim_logo(source_path: Path) -> Image.Image:
    image = Image.open(source_path).convert("RGBA")
    alpha = image.getchannel("A")
    # Remove near-invisible edge noise before measuring the actual bezel bounds.
    bbox = alpha.point(lambda a: 255 if a > 24 else 0).getbbox()
    if not bbox:
        raise ValueError("Source logo appears completely transparent")
    cropped = image.crop(bbox)
    side = max(cropped.size)
    square = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    square.paste(cropped, ((side - cropped.width) // 2, (side - cropped.height) // 2), cropped)
    return square


def fit_on_canvas(logo: Image.Image, canvas_px: int, ratio: float, bg=(0, 0, 0, 0)) -> Image.Image:
    canvas = Image.new("RGBA", (canvas_px, canvas_px), bg)
    target = max(1, round(canvas_px * ratio))
    scaled = logo.resize((target, target), Image.Resampling.LANCZOS)
    offset = (canvas_px - target) // 2
    canvas.paste(scaled, (offset, offset), scaled)
    return canvas


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    args = parser.parse_args()
    logo = trim_logo(args.source)

    for density, scale in DENSITIES.items():
        folder = RES / f"mipmap-{density}"
        folder.mkdir(parents=True, exist_ok=True)
        # Legacy launcher icon (48dp base)
        legacy_px = round(48 * scale)
        fit_on_canvas(logo, legacy_px, 0.94).save(folder / "ic_launcher.png", optimize=True)
        # Round legacy icon (48dp base on dark slate circle)
        round_icon = Image.new("RGBA", (legacy_px, legacy_px), (0, 0, 0, 0))
        mask = Image.new("L", (legacy_px, legacy_px), 0)
        ImageDraw.Draw(mask).ellipse((0, 0, legacy_px - 1, legacy_px - 1), fill=255)
        bg = fit_on_canvas(logo, legacy_px, 0.78, bg=BG_COLOR)
        round_icon.paste(bg, (0, 0), mask)
        round_icon.save(folder / "ic_launcher_round.png", optimize=True)
        # Adaptive foreground (108dp base, logo safely inside 66dp visible zone)
        fg_px = round(108 * scale)
        fit_on_canvas(logo, fg_px, 0.64).save(folder / "ic_launcher_foreground.png", optimize=True)

    brand_dir = RES / "drawable-nodpi"
    brand_dir.mkdir(parents=True, exist_ok=True)
    logo.resize((256, 256), Image.Resampling.LANCZOS).save(brand_dir / "brand_logo.png", optimize=True)

    total = sum(p.stat().st_size for p in RES.rglob("*.png"))
    print(f"Generated icons and brand_logo.png ({total / 1024:.1f} KB total)")


if __name__ == "__main__":
    main()
