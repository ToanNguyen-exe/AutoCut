"""Sinh watermark nền trong suốt, viền tối mượt — bản nhanh.

Vì sao không giãn nở ở độ phân giải gốc: MaxFilter cửa sổ lớn trên ảnh
20000px mất hàng phút. Thay vào đó: thu nhỏ alpha xuống 1/6, giãn nở ở đó
(cửa sổ nhỏ, vài mili-giây), rồi phóng lên LANCZOS — viền cong vẫn mượt vì
được nội suy từ ảnh nhỏ.

Chạy: python gen_alpha_fast.py <thư_mục_ra> [tỉ_lệ_viền ...]
"""

from __future__ import annotations

import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

WHITE = (255, 255, 255, 255)
OUTLINE = (8, 10, 16, 255)
WORK = 4          # vẽ nội dung lớn gấp 4 lần đích để nét sạch
DILATE_DIV = 6    # giãn nở ở 1/6 kích thước đích


def _font(size: int):
    for name in ("seguibl.ttf", "segoeuib.ttf", "arialbd.ttf", "DejaVuSans-Bold.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    return ImageFont.load_default()


def fit_to_box(img: Image.Image, w: int, h: int) -> Image.Image:
    bbox = img.split()[-1].getbbox()
    if bbox is None:
        raise ValueError("ảnh rỗng")
    c = img.crop(bbox)
    sc = min(w / c.width, h / c.height)
    return c.resize((max(1, round(c.width * sc)), max(1, round(c.height * sc))), Image.LANCZOS)


def scissors_raw(size: int, stroke_ratio: float = 0.095) -> Image.Image:
    S = size
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    lw = max(2, int(S * stroke_ratio))

    def p(x, y):
        return int(x * S), int(y * S)

    d.line([p(0.105, 0.075), p(0.575, 0.560)], fill=WHITE, width=lw)
    d.line([p(0.895, 0.075), p(0.425, 0.560)], fill=WHITE, width=lw)
    r = S * 0.175
    for cx in (0.225, 0.775):
        cxp, cyp = p(cx, 0.775)
        d.ellipse((cxp - r, cyp - r, cxp + r, cyp + r), outline=WHITE, width=lw)
    return img


def text_img(text: str, cap_px: int) -> Image.Image:
    S = cap_px * 4
    font = _font(S)
    probe = ImageDraw.Draw(Image.new("RGBA", (8, 8)))
    l, t, r, b = probe.textbbox((0, 0), text, font=font)
    tw, th = max(r - l, 1), max(b - t, 1)
    canvas = Image.new("RGBA", (tw + 8, th + 8), (0, 0, 0, 0))
    ImageDraw.Draw(canvas).text((4 - l, 4 - t), text, font=font, fill=WHITE)
    return fit_to_box(canvas, 10**6, cap_px)


def dilate_smooth(alpha: Image.Image, radius: int) -> Image.Image:
    """Giãn nở alpha ở độ phân giải thấp rồi phóng lên — nhanh, viền mượt."""
    if radius <= 0:
        return alpha
    small = alpha.resize(
        (max(1, alpha.width // DILATE_DIV), max(1, alpha.height // DILATE_DIV)),
        Image.LANCZOS,
    )
    r_small = max(1, round(radius / DILATE_DIV))
    grown = small
    step, win = 0, 1
    while step < r_small:
        k = min(3, r_small - step)
        win = 2 * k + 1
        grown = grown.filter(ImageFilter.MaxFilter(win))
        step += k
    grown = grown.filter(ImageFilter.GaussianBlur(max(0.35, r_small / 8.0)))
    return grown.resize(alpha.size, Image.LANCZOS)


def add_outline(content: Image.Image, radius: int, color=OUTLINE) -> Image.Image:
    # Blur ở độ phân giải thấp lan rộng hơn radius danh nghĩa khi phóng lên,
    # nên đệm phải rộng gấp đôi — nếu không viền chạm góc và mất alpha ở góc.
    pad = 2 * radius + 8
    size = (content.width + pad * 2, content.height + pad * 2)
    out = Image.new("RGBA", size, (0, 0, 0, 0))

    alpha = Image.new("L", size, 0)
    alpha.paste(content.split()[-1], (pad, pad))
    grown = dilate_smooth(alpha, radius)

    ring = Image.new("RGBA", size, color)
    ring.putalpha(grown)
    out.alpha_composite(ring)
    out.alpha_composite(content, (pad, pad))
    return out


def build_badge(target_h: int = 400, outline_ratio: float = 0.045) -> Image.Image:
    h = target_h * WORK
    content_h = int(round(h * 0.86))
    cap = int(round(content_h * 0.78))
    icon = fit_to_box(scissors_raw(content_h), content_h, content_h)
    word = text_img("AUTOCUT", cap)
    gap = int(round(cap * 0.38))

    width = icon.width + gap + word.width
    canvas = Image.new("RGBA", (width, content_h), (0, 0, 0, 0))
    canvas.alpha_composite(icon, (0, (content_h - icon.height) // 2))
    canvas.alpha_composite(word, (icon.width + gap, (content_h - word.height) // 2))

    radius = max(4, int(round(content_h * outline_ratio)))
    out = add_outline(canvas, radius)
    sc = target_h / out.height
    return out.resize((max(1, round(out.width * sc)), target_h), Image.LANCZOS)


def build_mark(target_h: int = 560, outline_ratio: float = 0.048) -> Image.Image:
    h = target_h * WORK
    icon = fit_to_box(scissors_raw(h), h, h)
    radius = max(4, int(round(h * outline_ratio)))
    out = add_outline(icon, radius)
    sc = target_h / out.height
    return out.resize((max(1, round(out.width * sc)), target_h), Image.LANCZOS)


def preview(img, bg, pad_ratio: float = 0.05):
    pad = int(min(img.size) * pad_ratio) + 12
    canvas = Image.new("RGB", (img.width + pad * 2, img.height + pad * 2), bg)
    canvas.paste(img, (pad, pad), img)
    return canvas


def main() -> int:
    out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    out.mkdir(parents=True, exist_ok=True)
    ratios = [float(a) for a in sys.argv[2:]] or [0.045]

    for i, ratio in enumerate(ratios):
        badge = build_badge(400, outline_ratio=ratio)
        tag = f"{ratio:.3f}".replace(".", "")
        p = out / f"autocut-badge-alpha-{tag}.png"
        badge.save(p, "PNG", optimize=True)
        again = Image.open(p)
        assert again.mode == "RGBA" and again.getpixel((0, 0))[3] == 0
        h = again.split()[-1].histogram()
        total = again.width * again.height
        print(f"  ratio={ratio:.3f}  {again.size}  {p.stat().st_size:>6}B  "
              f"đục {100*sum(h[201:])/total:4.1f}%")

        bgs = ((255, 255, 255), (243, 243, 240), (128, 128, 128), (0, 0, 0), (30, 90, 160))
        strips = [preview(again, bg) for bg in bgs]
        sheet = Image.new("RGB", (max(s.width for s in strips), sum(s.height for s in strips)), (255, 255, 255))
        y = 0
        for s in strips:
            sheet.paste(s, (0, y))
            y += s.height
        sheet.save(out / f"preview-{tag}.png")

    if not ratios or len(ratios) == 1:
        mark = build_mark(560, outline_ratio=0.048)
        mark.save(out / "autocut-mark-alpha.png", "PNG", optimize=True)
        print(f"  mark {mark.size}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
