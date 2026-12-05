import base64, io, os
from PIL import Image, ImageDraw

root = r"C:\Users\white\lookout-android"
res = os.path.join(root, "app", "src", "main", "res")

with open(os.path.join(root, "icon_src.b64"), "r", encoding="utf-8") as f:
    raw = base64.b64decode(f.read().strip())

img = Image.open(io.BytesIO(raw)).convert("RGBA")

# Save high-res mascot drawable
drawable_dir = os.path.join(res, "drawable-nodpi")
os.makedirs(drawable_dir, exist_ok=True)
img.save(os.path.join(drawable_dir, "lookout_mascot.png"), "PNG", optimize=True)

densities = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

for folder, size in densities.items():
    out_dir = os.path.join(res, folder)
    os.makedirs(out_dir, exist_ok=True)
    sq = img.resize((size, size), Image.Resampling.LANCZOS)
    sq.save(os.path.join(out_dir, "ic_launcher.png"), "PNG", optimize=True)

    # Round icon with anti-aliased circular mask
    mask = Image.new("L", (size * 4, size * 4), 0)
    draw = ImageDraw.Draw(mask)
    draw.ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
    mask = mask.resize((size, size), Image.Resampling.LANCZOS)
    rnd = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    rnd.paste(sq, (0, 0), mask)
    rnd.save(os.path.join(out_dir, "ic_launcher_round.png"), "PNG", optimize=True)

print("ICONS_GENERATED_OK")
