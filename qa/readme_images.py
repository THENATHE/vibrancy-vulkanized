"""Makes the pictures of the README from a run of the readme scenario.

Usage: python3 -I qa/readme_images.py qa/runs/<label>/screenshots docs/images

Writes grid.png (all scenes with the mod on), before-after.png (one row for each scene, without the mod on the left) and
one pair for each scene. A picture that would be too large as a PNG is saved as a JPEG.
"""
import sys
from pathlib import Path

from PIL import Image

LARGEST_FILE = 1_500_000
# in the order of the grid, from the top left
SCENES = ("courtyard", "brick-hall", "walls", "vault", "hallway", "daylight-room")


def save(picture, path):
    path.with_suffix(".jpg").unlink(missing_ok=True)
    picture.save(path, optimize=True)
    if path.stat().st_size > LARGEST_FILE:
        path.unlink()
        path = path.with_suffix(".jpg")
        picture.save(path, quality=92, subsampling=0, optimize=True)
    print(path, picture.size, f"{path.stat().st_size / 1000:.0f} kB")


def sheet(pictures, columns, size):
    width, height = size
    rows = -(-len(pictures) // columns)
    result = Image.new("RGB", (columns * width, rows * height))
    for index, picture in enumerate(pictures):
        result.paste(picture.resize(size, Image.Resampling.LANCZOS), (index % columns * width, index // columns * height))
    return result


source, target = map(Path, sys.argv[1:])
target.mkdir(parents=True, exist_ok=True)
pairs = {scene: [Image.open(next(source.glob(f"*_{scene}-{state}.png"))).convert("RGB") for state in ("before", "after")]
         for scene in SCENES}
save(sheet([after for _, after in pairs.values()], 3, (800, 450)), target / "grid.png")
save(sheet([picture for pair in pairs.values() for picture in pair], 2, (960, 540)), target / "before-after.png")
for scene, pair in pairs.items():
    save(sheet(pair, 2, (960, 540)), target / f"{scene}.png")
