"""
Builds the Google Play graphics of Lampyris (phone and Wear OS) from Demo-mode screenshots.

    python playstore/tools/store_assets.py [--screens DIR] [--watch DIR] [--fonts DIR]

Inputs (none of them in git):
- --screens: phone screenshots <lang>/NN-name.png, 1080 x 2400, Demo mode, dark theme, clean status bar. The default is
  the git-ignored source/screens of the website project (lampyris.app), which keeps the same shots.
- --watch: watch screenshots <lang>/N-name.png, 454 x 454 (Wear OS emulator, Large Round), default
  playstore/source/watch.
- --fonts: Inter 4.1 (variable, woff2, latin + latin-ext subsets; SIL OFL), default the website's www/fonts.

Outputs (committed), in the layout of fastlane supply (playstore/metadata/android/<locale>/images/):
- icon.png: 512 x 512, 32-bit PNG (Google Play wants alpha; the icon is opaque and full square, Play masks it),
- featureGraphic.png: 1024 x 500, 24-bit PNG without alpha, the tagline translated,
- phoneScreenshots/N.png: 1080 x 1920 (9:16, what Play needs to recommend an app), a caption over the screenshot in a
  phone frame,
- wearScreenshots/N.png: 454 x 454, the screen only (Play forbids frames, masks, transparency and captions there),
and the tile previews of the watch app (wear/src/main/res/drawable[-cs]-nodpi/tile_preview_*.png, 400 x 400, the
round screen on black, as the Wear OS tile guidelines ask).

Needs Python 3.10+ with Pillow 10+ (FreeType with WOFF2). Captions use Czech typography: a no-break space after
one-letter words, kept as \u00a0 in the strings below.
"""

import argparse
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

REPO = Path(__file__).resolve().parents[2]
WEBSITE = Path(r"\\wsl.localhost\ubuntu-24.04\home\vymak\project\lampyris")
LOCALES = {"cs": "cs-CZ", "en": "en-US"}

# Lampyris Dark (docs/UI_KIT.md, the website's --lp-* tokens).
DEEP_BASE = (8, 30, 38)
CARD = (13, 41, 51)
BORDER = (26, 62, 76)
CYAN = (0, 212, 178)
AMBER = (255, 208, 0)
WHITE = (255, 255, 255)
DIM = (163, 190, 198)

NBSP = "\u00a0"

# Phone shots in store order: (raw shot, {lang: (headline, subline)}).
PHONE = [
    ("01-dashboard", {
        "cs": ("Vaše finance na první pohled", f"Čisté jmění, účty, rozpočty a{NBSP}platby k{NBSP}úhradě"),
        "en": ("Your finances at a glance", "Net worth, accounts, budgets and payments due"),
    }),
    ("13-cash-flow", {
        "cs": ("Kam tečou vaše peníze", f"Peněžní tok od příjmů po výdaje a{NBSP}úspory"),
        "en": ("See where your money flows", "Cash flow from income to spending and savings"),
    }),
    ("02-charts", {
        "cs": (f"Grafy a{NBSP}tempo výdajů", f"Porovnejte tento měsíc s{NBSP}minulým"),
        "en": ("Charts and spending pace", "Compare this month with the last one"),
    }),
    ("03-budgets", {
        "cs": ("Rozpočty pod kontrolou", f"Limity, čerpání a{NBSP}rychlá úprava"),
        "en": ("Budgets under control", "Limits, progress and quick edits"),
    }),
    ("06-new", {
        "cs": ("Rychlé zadávání transakcí", f"Kalkulačka v{NBSP}poli částky, šablony a{NBSP}účtenky"),
        "en": ("Add transactions fast", "A calculator in amounts, templates and receipts"),
    }),
    ("04-transactions", {
        "cs": ("Všechny transakce po ruce", f"Hledání, filtry a{NBSP}denní součty"),
        "en": ("Every transaction at hand", "Search, filters and daily totals"),
    }),
    ("11-chat", {
        "cs": ("Zeptejte se AI na své finance",
               f"Volitelný jednorázový nákup, s{NBSP}vlastním klíčem Google{NBSP}AI{NBSP}Studio"),
        "en": ("Ask AI about your finances", f"Optional one-time purchase, with your own Google{NBSP}AI{NBSP}Studio key"),
    }),
    ("09-piggy-banks", {
        "cs": ("Spořte na své cíle", f"Pokladničky s{NBSP}cílovou částkou a{NBSP}datem"),
        "en": ("Save towards your goals", "Piggy banks with a target amount and date"),
    }),
]

# Watch shots in store order (files in --watch/<lang>/).
WATCH = ["1-home", "2-budget", "3-tile-month", "4-piggy-bank", "5-accounts", "6-tile-accounts"]

# Tile previews: watch shot → drawable name (referenced by androidx.wear.tiles.PREVIEW in wear's manifest).
TILE_PREVIEWS = {"3-tile-month": "tile_preview_month", "6-tile-accounts": "tile_preview_accounts"}

FEATURE_TAGLINE = {
    # True for both ways of use: without a server and with one.
    "cs": ("Vaše finance v\u00a0kapse", "V\u00a0telefonu, nebo na vlastním serveru."),
    "en": ("Your finances in your pocket", "On your phone or your own server."),
}


class Inter:
    """Inter in one weight and size over two subset files: glyphs missing in latin come from latin-ext."""

    def __init__(self, fonts: Path, size: int, weight: int):
        self.faces = []
        for subset in ("latin", "latin-ext"):
            face = ImageFont.truetype(str(fonts / f"inter-v4.1-wght-{subset}.woff2"), size)
            face.set_variation_by_axes([weight])
            self.faces.append(face)
        self.missing = [bytes(face.getmask("\uffff")) for face in self.faces]
        self.size = size

    def _face(self, ch: str) -> ImageFont.FreeTypeFont:
        for face, missing in zip(self.faces, self.missing):
            if ch.isspace() or bytes(face.getmask(ch)) != missing:
                return face
        return self.faces[0]

    def _runs(self, text: str):
        runs = []
        for ch in text:
            face = self._face(ch)
            if runs and runs[-1][0] is face:
                runs[-1][1] += ch
            else:
                runs.append([face, ch])
        return runs

    def width(self, text: str) -> float:
        return sum(face.getlength(run) for face, run in self._runs(text))

    def draw(self, draw: ImageDraw.ImageDraw, xy, text: str, fill):
        x, y = xy
        for face, run in self._runs(text):
            draw.text((x, y), run, font=face, fill=fill, anchor="ls")
            x += face.getlength(run)


def wrap(font: Inter, text: str, width: int) -> list[str]:
    """Greedy wrap on plain spaces (a no-break space keeps its words together)."""
    lines, line = [], ""
    for word in text.split(" "):
        candidate = f"{line} {word}" if line else word
        if line and font.width(candidate) > width:
            lines.append(line)
            line = word
        else:
            line = candidate
    lines.append(line)
    return lines


def balanced(font: Inter, text: str) -> list[str]:
    """Two lines split at the plain space that makes the longer line shortest."""
    words = text.split(" ")
    splits = [(" ".join(words[:i]), " ".join(words[i:])) for i in range(1, len(words))]
    return list(min(splits, key=lambda pair: max(font.width(pair[0]), font.width(pair[1])))) if splits else [text]


def vertical_gradient(size, top, bottom) -> Image.Image:
    w, h = size
    column = Image.new("RGB", (1, h))
    for y in range(h):
        t = y / max(1, h - 1)
        column.putpixel((0, y), tuple(round(a + (b - a) * t) for a, b in zip(top, bottom)))
    return column.resize((w, h))


def glow(size, center, radius, color, strength) -> Image.Image:
    """A soft round glow as an RGBA layer."""
    layer = Image.new("RGBA", size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    cx, cy = center
    d.ellipse((cx - radius, cy - radius, cx + radius, cy + radius), fill=(*color, round(255 * strength)))
    return layer.filter(ImageFilter.GaussianBlur(radius / 2))


def grid(size, step, color, alpha) -> Image.Image:
    layer = Image.new("RGBA", size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    w, h = size
    for x in range(0, w, step):
        d.line((x, 0, x, h), fill=(*color, alpha))
    for y in range(0, h, step):
        d.line((0, y, w, y), fill=(*color, alpha))
    return layer


def rounded_mask(size, radius) -> Image.Image:
    mask = Image.new("L", size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size[0] - 1, size[1] - 1), radius, fill=255)
    return mask


def downscale(image: Image.Image, width: int) -> Image.Image:
    height = round(image.height * width / image.width)
    return image.resize((width, height), Image.LANCZOS, reducing_gap=3.0)


def phone_shot(raw: Image.Image, headline: str, subline: str, fonts: Path) -> Image.Image:
    W, H = 1080, 1920
    canvas = vertical_gradient((W, H), (12, 42, 52), DEEP_BASE).convert("RGBA")
    fade = Image.linear_gradient("L").resize((W, H)).point(lambda v: 255 - v)  # grid strongest at the top
    canvas.alpha_composite(Image.composite(grid((W, H), 72, BORDER, 70), Image.new("RGBA", (W, H)), fade))
    canvas.alpha_composite(glow((W, H), (W // 2, 1050), 520, CYAN, 0.16))

    # Caption: up to two lines of headline, then the subline, centred in the top band.
    band, max_width = 400, 940
    head_lines = None
    for size in range(76, 63, -2):  # one line if it fits at a large size
        head_font = Inter(fonts, size, 760)
        if head_font.width(headline) <= max_width:
            head_lines = [headline]
            break
    if head_lines is None:  # otherwise two balanced lines, never a lone word below
        head_font = Inter(fonts, 72, 760)
        head_lines = balanced(head_font, headline)
    sub_font = Inter(fonts, 38, 430)
    sub_lines = wrap(sub_font, subline, max_width)
    head_lh, sub_lh, gap = round(head_font.size * 1.18), 50, 26
    block = len(head_lines) * head_lh + gap + len(sub_lines) * sub_lh
    y = (band - block) // 2 + 40
    d = ImageDraw.Draw(canvas)
    for line in head_lines:
        y += head_lh
        head_font.draw(d, ((W - head_font.width(line)) / 2, y - round(head_lh * 0.22)), line, WHITE)
    y += gap
    for line in sub_lines:
        y += sub_lh
        sub_font.draw(d, ((W - sub_font.width(line)) / 2, y - 12), line, DIM)

    # Phone: the screenshot with rounded corners in a thin dark bezel, a hairline border and a soft shadow.
    screen_w = 652
    screen = downscale(raw.convert("RGB"), screen_w)
    bezel, radius = 16, 58
    frame_size = (screen.width + 2 * bezel, screen.height + 2 * bezel)
    top = band + 30
    left = (W - frame_size[0]) // 2

    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        (left - 6, top + 18, left + frame_size[0] + 6, top + frame_size[1] + 30), radius + 6, fill=(0, 0, 0, 150))
    canvas.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(26)))

    frame = Image.new("RGBA", frame_size, (0, 0, 0, 0))
    fd = ImageDraw.Draw(frame)
    fd.rounded_rectangle((0, 0, frame_size[0] - 1, frame_size[1] - 1), radius, fill=(4, 14, 18, 255),
                         outline=(*BORDER, 255), width=3)
    frame.paste(screen, (bezel, bezel), rounded_mask(screen.size, radius - bezel + 4))
    canvas.alpha_composite(frame, (left, top))
    return canvas.convert("RGB")


def feature_graphic(base: Image.Image, lang: str, fonts: Path) -> Image.Image:
    """The design bundle's feature graphic with its second and third line replaced by a translated tagline.

    The original says "Firefly III on Android", which reads as an official app; Play forbids implying that."""
    image = base.convert("RGB").copy()
    px = image.load()
    # Repaint the old tagline (x 520-1000, y 252-360) by blending the rows just above and below it per column.
    y0, y1 = 252, 362
    for x in range(520, 1004):
        top, bottom = px[x, y0 - 2], px[x, y1 + 2]
        for y in range(y0, y1):
            t = (y - y0) / (y1 - y0)
            px[x, y] = tuple(round(a + (b - a) * t) for a, b in zip(top, bottom))
    patch = image.crop((516, y0 - 4, 1008, y1 + 4)).filter(ImageFilter.GaussianBlur(3))
    image.paste(patch, (516, y0 - 4))

    line1, line2 = FEATURE_TAGLINE[lang]
    center = 751  # the centre of the LAMPYRIS wordmark
    # Both lines stay within the wordmark's width (x 547-955), clear of the wing and the right edge.
    f1 = next(f for f in (Inter(fonts, s, 640) for s in range(40, 27, -1)) if f.width(line1) <= 420)
    f2 = next(f for f in (Inter(fonts, s, 420) for s in range(29, 19, -1)) if f.width(line2) <= 420)
    text = Image.new("RGBA", image.size, (0, 0, 0, 0))
    td = ImageDraw.Draw(text)
    f1.draw(td, (center - f1.width(line1) / 2, 297), line1, (236, 250, 248, 255))
    f2.draw(td, (center - f2.width(line2) / 2, 344), line2, (*DIM, 255))
    halo = text.filter(ImageFilter.GaussianBlur(6))
    halo = Image.merge("RGBA", (*Image.new("RGB", image.size, CYAN).split(), halo.getchannel("A").point(lambda a: a // 3)))
    out = image.convert("RGBA")
    out.alpha_composite(halo)
    out.alpha_composite(text)
    return out.convert("RGB")


def watch_shot(raw: Image.Image) -> Image.Image:
    """The screen as captured, flattened onto black (Play rejects transparency and masks)."""
    rgba = raw.convert("RGBA")
    black = Image.new("RGBA", rgba.size, (0, 0, 0, 255))
    black.alpha_composite(rgba)
    return black.convert("RGB")


def tile_preview(raw: Image.Image) -> Image.Image:
    """400 x 400, only the round screen on solid black."""
    shot = watch_shot(raw).resize((400, 400), Image.LANCZOS)
    circle = Image.new("L", (400 * 4, 400 * 4), 0)
    ImageDraw.Draw(circle).ellipse((0, 0, 400 * 4 - 1, 400 * 4 - 1), fill=255)
    circle = circle.resize((400, 400), Image.LANCZOS)
    return Image.composite(shot, Image.new("RGB", (400, 400), (0, 0, 0)), circle)


def save_png(image: Image.Image, path: Path):
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, "PNG", optimize=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--screens", type=Path, default=WEBSITE / "source" / "screens")
    parser.add_argument("--watch", type=Path, default=REPO / "playstore" / "source" / "watch")
    parser.add_argument("--fonts", type=Path, default=WEBSITE / "www" / "fonts")
    args = parser.parse_args()

    store = REPO / "playstore"
    metadata = store / "metadata" / "android"
    icon = Image.open(store / "ic_launcher_playstore_512.png").convert("RGBA")
    feature_base = Image.open(store / "feature_graphic_1024x500.png")

    for lang, locale in LOCALES.items():
        images = metadata / locale / "images"
        save_png(icon, images / "icon.png")
        save_png(feature_graphic(feature_base, lang, args.fonts), images / "featureGraphic.png")
        for index, (shot, captions) in enumerate(PHONE, start=1):
            raw = Image.open(args.screens / lang / f"{shot}.png")
            save_png(phone_shot(raw, *captions[lang], args.fonts), images / "phoneScreenshots" / f"{index}.png")
        for index, shot in enumerate(WATCH, start=1):
            raw = Image.open(args.watch / lang / f"{shot}.png")
            save_png(watch_shot(raw), images / "wearScreenshots" / f"{index}.png")
            if shot in TILE_PREVIEWS:
                folder = "drawable-nodpi" if lang == "en" else f"drawable-{lang}-nodpi"
                save_png(tile_preview(raw), REPO / "wear" / "src" / "main" / "res" / folder / f"{TILE_PREVIEWS[shot]}.png")
        print(f"{locale}: {images}")


if __name__ == "__main__":
    main()
