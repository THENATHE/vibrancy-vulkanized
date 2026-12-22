"""Draws the Vibrancy: Vulkanized icon: an isometric glowstone-style block with deliberately excessive lighting."""
import math
import sys

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter

SIZE = 1024
rng = np.random.default_rng(26)


def glowstone_texture():
    """A 16x16 block face in the spirit of glowstone: warm crystals between darker brown mortar. Drawn from noise, not from the game's file."""
    cells = rng.random((16, 16))
    smooth = (cells + np.roll(cells, 1, 0) + np.roll(cells, 1, 1) + np.roll(cells, -1, 0)) / 4
    value = 0.55 * cells + 0.45 * smooth
    value = (value - value.min()) / (value.max() - value.min())
    palette = np.array([(96, 58, 22), (140, 88, 34), (196, 134, 52), (236, 182, 78), (255, 222, 120), (255, 246, 190)], float)
    steps = np.clip((value ** 0.85 * len(palette)).astype(int), 0, len(palette) - 1)
    return palette[steps] / 255.0


def face(texture, origin, across, down, shade):
    """Paints one face of the cube as a parallelogram of 16x16 flat texels."""
    layer = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    draw = ImageDraw.Draw(layer)
    for row in range(16):
        for column in range(16):
            corner = origin + across * column / 16 + down * row / 16
            points = [corner, corner + across / 16, corner + across / 16 + down / 16, corner + down / 16]
            colour = np.clip(texture[row, column] * shade, 0, 1)
            draw.polygon([tuple(point) for point in points], fill=tuple(int(c * 255) for c in colour) + (255,))
    return layer


def radial(centre, radius, colour, power=2.0):
    ys, xs = np.mgrid[0:SIZE, 0:SIZE]
    distance = np.hypot(xs - centre[0], ys - centre[1]) / radius
    strength = np.clip(1 - distance, 0, 1) ** power
    return strength[..., None] * np.array(colour, float)


def rays(centre, count, colour, spread, reach):
    ys, xs = np.mgrid[0:SIZE, 0:SIZE]
    angle = np.arctan2(ys - centre[1], xs - centre[0])
    distance = np.hypot(xs - centre[0], ys - centre[1])
    beams = np.zeros((SIZE, SIZE))
    for index in range(count):
        direction = 2 * math.pi * index / count + rng.normal(0, 0.06)
        width = spread * rng.uniform(0.5, 1.6)
        difference = np.angle(np.exp(1j * (angle - direction)))
        beams += np.exp(-(difference / width) ** 2) * rng.uniform(0.45, 1.0)
    falloff = np.clip(1 - distance / reach, 0, 1) ** 1.3
    return (beams * falloff)[..., None] * np.array(colour, float)


def streak(centre, length, thickness, colour, angle=0.0):
    ys, xs = np.mgrid[0:SIZE, 0:SIZE]
    dx, dy = xs - centre[0], ys - centre[1]
    along = dx * math.cos(angle) + dy * math.sin(angle)
    side = -dx * math.sin(angle) + dy * math.cos(angle)
    strength = np.exp(-(along / length) ** 2) * np.exp(-(side / thickness) ** 2)
    return strength[..., None] * np.array(colour, float)


def to_image(array):
    return Image.fromarray((np.clip(array, 0, 1) * 255).astype(np.uint8), "RGB")


centre = np.array([SIZE / 2, SIZE / 2 + 30])
half_width, half_height, height = 300.0, 150.0, 330.0
top = centre + np.array([0, -half_height - height / 2])
left = centre + np.array([-half_width, -height / 2])
right = centre + np.array([half_width, -height / 2])
front = centre + np.array([0, half_height - height / 2])
drop = np.array([0, height])

texture = glowstone_texture()
cube = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
cube.alpha_composite(face(texture, top, right - top, left - top, 1.18))
cube.alpha_composite(face(np.rot90(texture), left, front - left, drop, 0.78))
cube.alpha_composite(face(np.flipud(texture), front, right - front, drop, 0.58))

# backdrop: deep violet night with a warm pool of light on the ground under the block
ys, xs = np.mgrid[0:SIZE, 0:SIZE]
backdrop = np.zeros((SIZE, SIZE, 3))
backdrop += np.array([0.035, 0.02, 0.085]) * (1 - ys[..., None] / SIZE * 0.5)
backdrop += radial(centre + (0, 60), 640, (0.55, 0.30, 0.05), 1.6)
backdrop += radial(centre + (-330, 200), 430, (0.0, 0.32, 0.50), 2.2)
backdrop += radial(centre + (340, 210), 430, (0.50, 0.05, 0.40), 2.2)
backdrop += rays(centre + (0, -60), 28, (1.0, 0.72, 0.25), 0.045, 760) * 0.55
backdrop += rays(centre + (0, -60), 9, (1.0, 0.95, 0.7), 0.02, 900) * 0.5

canvas = to_image(backdrop).convert("RGBA")

# a long hard shadow on the ground, cast away from the brightest rim light
shadow = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
ground = centre + np.array([0, height / 2])
reach = np.array([330.0, 150.0])
ImageDraw.Draw(shadow).polygon([tuple(ground + (-half_width, 0)), tuple(ground + (0, half_height)), tuple(ground + (0, half_height) + reach),
                               tuple(ground + (half_width, 0) + reach), tuple(ground + (half_width, 0))], fill=(6, 2, 20, 150))
canvas.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(5)))
canvas.alpha_composite(cube)

# coloured rim lights on the cube's edges, clipped to the cube
rim = np.zeros((SIZE, SIZE, 3))
rim += streak((left + front + drop) / 2 - (150, 0), 60, 260, (0.0, 0.75, 1.0), 0.0) * 0.55
rim += streak((right + front + drop) / 2 + (150, 0), 60, 260, (1.0, 0.15, 0.75), 0.0) * 0.5
rim += radial(top + (0, half_height), 300, (1.0, 0.95, 0.75), 1.2) * 0.45
mask = np.asarray(cube)[..., 3:4] / 255.0
lit = np.asarray(canvas.convert("RGB"), float) / 255.0
lit = lit + rim * mask
# bright edges where the faces meet
edges = Image.new("L", (SIZE, SIZE), 0)
edge_draw = ImageDraw.Draw(edges)
for start, end in ((left, front), (front, right), (front, front + drop), (top, left), (top, right)):
    edge_draw.line([tuple(start), tuple(end)], fill=255, width=5)
edge_glow = np.asarray(edges.filter(ImageFilter.GaussianBlur(3)), float)[..., None] / 255.0
lit += edge_glow * np.array([1.0, 0.93, 0.7]) * 0.8

# bloom: the bright parts of the picture, blurred wide and added back, twice
picture = to_image(lit)
bright = picture.point(lambda value: max(0, value - 150) * 2.4)
bloom = np.zeros((SIZE, SIZE, 3))
for radius, weight in ((10, 0.55), (36, 0.55), (90, 0.5)):
    bloom += np.asarray(bright.filter(ImageFilter.GaussianBlur(radius)), float) / 255.0 * weight
lit += bloom * np.array([1.0, 0.85, 0.55])

# lens flare: a star on the top corner, an anamorphic streak and a row of ghosts
star = top + np.array([0, half_height * 0.55])
lit += streak(star, 520, 5, (0.55, 0.8, 1.0)) * 0.9
lit += streak(star, 230, 4, (1.0, 0.95, 0.85), math.pi / 2) * 0.9
lit += streak(star, 170, 3, (1.0, 0.9, 0.7), math.pi / 4) * 0.6
lit += streak(star, 170, 3, (1.0, 0.9, 0.7), -math.pi / 4) * 0.6
lit += radial(star, 70, (1.0, 1.0, 0.95), 1.5) * 1.2
axis = np.array([SIZE / 2, SIZE / 2]) - star
for step, radius, colour in ((0.9, 30, (0.3, 1.0, 0.6)), (1.5, 56, (1.0, 0.4, 0.2)), (2.1, 22, (0.4, 0.5, 1.0)), (2.6, 84, (0.9, 0.3, 0.9))):
    lit += radial(star + axis * step, radius, colour, 0.6) * 0.22

# sparkles
for _ in range(46):
    angle, distance = rng.uniform(0, 2 * math.pi), rng.uniform(250, 500)
    point = centre + np.array([math.cos(angle), math.sin(angle) * 0.85]) * distance
    size = rng.uniform(5, 16)
    colour = [(1.0, 0.9, 0.5), (0.6, 0.9, 1.0), (1.0, 0.6, 0.9)][rng.integers(3)]
    lit += streak(point, size * 2.2, 1.6, colour) * 0.9 + streak(point, size * 2.2, 1.6, colour, math.pi / 2) * 0.9
    lit += radial(point, size, colour, 1.5) * 0.8

# gentle vignette and a filmic shoulder so the highlights roll off instead of clipping flat
vignette = 1 - 0.55 * np.clip(np.hypot(xs - SIZE / 2, ys - SIZE / 2) / (SIZE * 0.72), 0, 1)[..., None] ** 2.2
lit = 1 - np.exp(-lit * 1.35 * vignette)

final = to_image(lit).resize((512, 512), Image.LANCZOS)
final.save(sys.argv[1])
