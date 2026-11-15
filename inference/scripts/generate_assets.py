from pathlib import Path

from PIL import Image, ImageDraw, ImageFont, ImageEnhance

OUT = Path(__file__).resolve().parents[1] / "samples"
OUT.mkdir(parents=True, exist_ok=True)
FONT_PATH = Path(r"C:\Windows\Fonts\msyh.ttc")

LINES = [
    "第1题 已知函数 f(x)=x^2+2x+1，求 f(2) 的值。",
    "A. 4      B. 8      C. 9      D. 12",
    "解析：f(2)=2^2+2×2+1=9，所以答案是 C。",
    "知识点：函数求值、代入计算",
]


def make(name: str, angle: float = 0, contrast: float = 1.0, font_size: int = 40) -> None:
    font = ImageFont.truetype(str(FONT_PATH), font_size)
    small = ImageFont.truetype(str(FONT_PATH), font_size - 6)
    image = Image.new("RGB", (1400, 760), "white")
    draw = ImageDraw.Draw(image)
    y = 90
    for index, line in enumerate(LINES):
        draw.text((80, y), line, fill="black", font=font if index == 0 else small)
        y += 110
    if contrast != 1.0:
        image = ImageEnhance.Contrast(image).enhance(contrast)
    if angle:
        image = image.rotate(angle, expand=True, fillcolor="white")
    path = OUT / name
    image.save(path)
    print(path)


if __name__ == "__main__":
    make("exam_clear.png")
    make("exam_rotated.png", angle=6)
    make("exam_low_contrast.png", contrast=0.45)
