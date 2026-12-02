#!/usr/bin/env python3
"""GlimWorks release tracker.

Runs at the end of the Glimkey build workflow. Parses the version, compares
only the "x" of 1.x.y with the last announced one, and when x went up it
renders a banner and posts it to the Telegram channel.

  1.3.8 -> 1.3.9   silent
  1.3.9 -> 1.4.0   banner + post

Local preview (no network, no state):
  python tools/announce/announce.py --preview out.png --version 1.4.0
"""
import argparse, base64, io, json, math, os, re, sys
from pathlib import Path

import requests
from PIL import Image, ImageChops, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
FONTS = ROOT / "app/src/main/res/font"
LOGO = ROOT / "docs/logo.png"
CHANGELOG = ROOT / "app/src/main/java/dev/pillboard/keyboard/Changelog.kt"

# ---- per-app config: for another app, add an entry here ---------------------
APPS = {
    "glimkey": dict(
        name="Glimkey", tagline="A new Glimkey update is here.",
        repo="mchaworks/Glimkey", changelog=CHANGELOG, logo=LOGO,
        footer="Your typing stays on your device. No analytics, no data collection.\n\nAndroid 8.0+",
    ),
}
STATE_PATH = "announced.json"

# ---- version logic -----------------------------------------------------------
def parse_version(v):
    m = re.fullmatch(r"v?(\d+)\.(\d+)(?:\.(\d+))?", v.strip())
    if not m:
        return None
    return int(m[1]), int(m[2])          # (major, x); the patch (y) is ignored


# ---- changelog ---------------------------------------------------------------
def top_entry(path):
    s = Path(path).read_text(encoding="utf-8")
    m = re.search(r'Entry\("(.*?)", listOf\((.*?)\n\s*\)\),', s, re.S)
    if not m:
        return "", []
    notes = re.findall(r'^\s*"((?:[^"\\]|\\.)*)",?\s*$', m.group(2), re.M)
    clean = lambda t: t.replace('\\"', '"').replace("\\\\", "\\").replace("\\$", "$")
    return clean(m.group(1)), [clean(n) for n in notes]


def split_note(note):
    """note -> (short title, description) for one banner card."""
    note = note.strip()
    m = re.match(r"^([^:.]{2,26}):\s*(.+)$", note)
    if m:
        return m[1].strip(), m[2].strip()
    words = note.split()
    return " ".join(words[:3]).rstrip(",.;:"), note


# ---- banner ------------------------------------------------------------------
S, W, H = 2, 1600, 800                       # supersample, final size
BG1, BG2 = (28, 28, 30), (20, 20, 22)
CARD, CARD_LINE, CHIP = (35, 35, 38), (46, 46, 50), (58, 58, 62)
WHITE, GREY, DARK = (242, 242, 244), (142, 142, 147), (28, 28, 30)


_CMAP = {}
_MAP = str.maketrans({"⁻": "-", "¹": "1", "²": "2", "ʸ": "y", "ˣ": "x", "√": "sqrt ", "π": "pi", "…": "..."})


def safe(text, weight="regular"):
    """Replace/drop characters the banner font cannot draw (avoids tofu boxes)."""
    if weight not in _CMAP:
        from fontTools.ttLib import TTFont
        _CMAP[weight] = set(TTFont(str(FONTS / f"gsr_{weight}.ttf")).getBestCmap())
    out = []
    for ch in text.translate(_MAP):
        if ord(ch) in _CMAP[weight] or ch == " ":
            out.append(ch)
    return re.sub(r"\s+", " ", "".join(out)).strip()


def font(weight, size):
    return ImageFont.truetype(str(FONTS / f"gsr_{weight}.ttf"), int(size * S))


def rr(d, box, r, fill=None, outline=None, width=1):
    x, y, w, h = box
    d.rounded_rectangle([x * S, y * S, (x + w) * S - 1, (y + h) * S - 1], r * S,
                        fill=fill, outline=outline, width=width * S)


def txt(d, xy, s, f, fill, anchor="lm"):
    d.text((xy[0] * S, xy[1] * S), s, font=f, fill=fill, anchor=anchor)


def wrap(s, f, max_w, max_lines):
    lines, cur = [], ""
    for w in s.split():
        t = (cur + " " + w).strip()
        if f.getlength(t) <= max_w * S:
            cur = t
        else:
            lines.append(cur); cur = w
    lines.append(cur)
    if len(lines) > max_lines:
        lines = lines[:max_lines]
        last = lines[-1]
        while last and f.getlength(last + "…") > max_w * S:
            last = last[:-1]
        lines[-1] = last.rstrip(" ,.;") + "…"
    return lines


def star4(d, cx, cy, r, fill):
    pts = [((cx + r * math.cos(t) ** 3) * S, (cy + r * math.sin(t) ** 3) * S)
           for t in [i * math.tau / 80 for i in range(80)]]
    d.polygon(pts, fill=fill)


def star5(d, cx, cy, r, fill):
    pts = []
    for i in range(10):
        rad = r if i % 2 == 0 else r * 0.42
        a = -math.pi / 2 + i * math.pi / 5
        pts.append(((cx + rad * math.cos(a)) * S, (cy + rad * math.sin(a)) * S))
    d.polygon(pts, fill=fill)


def keyboard_layer():
    pw, ph = 640, 345
    img = Image.new("RGBA", (pw * S, ph * S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    rr(d, (0, 0, pw, ph), 40, fill=(37, 37, 40), outline=(52, 52, 56), width=2)
    rr(d, (28, 26, 584, 50), 25, fill=(46, 46, 50))
    for s, cx, wt, col in (("hey", 120, "regular", GREY), ("hello", 320, "bold", WHITE), ("hi", 520, "regular", GREY)):
        txt(d, (cx, 51), s, font(wt, 22), col, "mm")
    kw, kh, gap = 52, 46, 7.4
    rows = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]
    for ri, row in enumerate(rows):
        y = 98 + ri * 55
        n = len(row) + (2 if ri == 2 else 0)
        x = 28 + (584 - (n * kw + (n - 1) * gap)) / 2 if ri == 1 else 28
        if ri == 2:
            rr(d, (x, y, kw * 1.35, kh), 14, fill=CHIP)
            cx, cy = x + kw * 0.675, y + kh / 2
            d.polygon([(cx * S, (cy - 14) * S), ((cx + 14) * S, (cy + 1) * S), ((cx + 6) * S, (cy + 1) * S),
                       ((cx + 6) * S, (cy + 13) * S), ((cx - 6) * S, (cy + 13) * S), ((cx - 6) * S, (cy + 1) * S),
                       ((cx - 14) * S, (cy + 1) * S)], outline=WHITE, width=2 * S)
            x += kw * 1.35 + gap
        for ch in row:
            rr(d, (x, y, kw, kh), 14, fill=CHIP)
            txt(d, (x + kw / 2, y + kh / 2 - 1), ch, font("regular", 24), WHITE, "mm")
            x += kw + gap
        if ri == 2:
            bx = 584 + 28 - kw * 1.35
            rr(d, (bx, y, kw * 1.35, kh), 14, fill=CHIP)
            cx, cy = bx + kw * 0.675, y + kh / 2
            d.polygon([((cx - 15) * S, cy * S), ((cx - 3) * S, (cy - 11) * S), ((cx + 15) * S, (cy - 11) * S),
                       ((cx + 15) * S, (cy + 11) * S), ((cx - 3) * S, (cy + 11) * S)], outline=WHITE, width=2 * S)
            d.line([((cx + 1) * S, (cy - 5) * S), ((cx + 9) * S, (cy + 5) * S)], fill=WHITE, width=2 * S)
            d.line([((cx + 9) * S, (cy - 5) * S), ((cx + 1) * S, (cy + 5) * S)], fill=WHITE, width=2 * S)
    y = 98 + 3 * 55
    rr(d, (28, y, 66, kh), 14, fill=CHIP)
    txt(d, (61, y + kh / 2), "123", font("regular", 21), WHITE, "mm")
    rr(d, (102, y, 372, kh), 14, fill=CHIP)
    rr(d, (482, y, 130, kh), 14, fill=WHITE)
    txt(d, (547, y + kh / 2), "return", font("regular", 21), DARK, "mm")
    return img.rotate(4, resample=Image.BICUBIC, expand=True)


def render_banner(app, version_label, x_label, highlights):
    bg = Image.composite(Image.new("RGB", (W * S, H * S), BG2),
                         Image.new("RGB", (W * S, H * S), BG1),
                         Image.linear_gradient("L").resize((W * S, H * S)))
    d = ImageDraw.Draw(bg)

    # header: logo + name
    try:
        logo = Image.open(app["logo"]).convert("RGBA").resize((64 * S, 64 * S), Image.LANCZOS)
        m = Image.new("L", logo.size, 0)
        ImageDraw.Draw(m).rounded_rectangle([0, 0, logo.size[0] - 1, logo.size[1] - 1], 16 * S, fill=255)
        bg.paste(logo, (100 * S, 84 * S), ImageChops.multiply(logo.getchannel("A"), m))
    except Exception:
        rr(d, (100, 84, 64, 64), 16, fill=WHITE)
    name = app["name"]
    fn = font("bold", 38)
    txt(d, (182, 116), name[:4], fn, WHITE)
    txt(d, (182 + fn.getlength(name[:4]) / S, 116), name[4:], fn, GREY)

    # headline, two tones
    words = app["tagline"].split()
    cut = 3 if len(words) > 3 else len(words)
    hf = font("bold", 84)
    txt(d, (100, 290), " ".join(words[:cut]), hf, WHITE)
    txt(d, (100, 376), " ".join(words[cut:]), hf, GREY)

    # big version, e.g. 1.4.x (the x is dimmed: patches are not tracked)
    vf = font("bold", 190)
    head, dot_x = x_label.rsplit(".", 1)
    txt(d, (96, 580), head + ".", vf, WHITE)
    txt(d, (96 + vf.getlength(head + ".") / S, 580), dot_x, vf, GREY)

    # footer
    ff, fb = font("regular", 26), font("bold", 26)
    txt(d, (100, 732), "from ", ff, GREY)
    fx = 100 + ff.getlength("from ") / S
    txt(d, (fx, 732), "Glim", fb, WHITE)
    txt(d, (fx + fb.getlength("Glim") / S, 732), "Works", ff, GREY)

    # right side: tilted keyboard + floating tiles
    kb = keyboard_layer()
    bg.paste(kb, (862 * S, 182 * S), kb)
    rr(d, (828, 118, 74, 74), 22, fill=CHIP); star4(d, 865, 155, 17, WHITE)
    d.ellipse([1420 * S, 108 * S, 1504 * S, 192 * S], fill=WHITE)
    star4(d, 1462, 150, 24, DARK)
    rr(d, (1450, 520, 90, 90), 24, fill=(28, 28, 30), outline=(120, 120, 126), width=3)
    txt(d, (1495, 563), "$_", font("bold", 32), WHITE, "mm")
    rr(d, (876, 588, 88, 88), 22, fill=GREY); star5(d, 920, 633, 26, DARK)
    d.ellipse([1360 * S, 640 * S, 1432 * S, 712 * S], fill=CHIP)
    txt(d, (1396, 676), "Aa", font("bold", 28), WHITE, "mm")

    return bg.resize((W, H), Image.LANCZOS)


# ---- telegram ----------------------------------------------------------------
def build_caption(app, label, title, notes):
    bullets = "\n".join("• " + (n if len(n) <= 110 else n[:107].rsplit(" ", 1)[0] + "…") for n in notes[:4])
    cap = f"{app['name']} {label} is here! ✨\n\n{title}\n\n{bullets}\n\n{app['footer']}\n\n— GlimWorks"
    return cap if len(cap) <= 1024 else cap[:1020].rsplit("\n", 1)[0] + "\n…"


def send_post(png, caption, buttons):
    r = requests.post(
        f"https://api.telegram.org/bot{os.environ['BOT_TOKEN']}/sendPhoto",
        data={"chat_id": os.environ.get("CHANNEL_ID", "@Glimworks"), "caption": caption,
              "reply_markup": json.dumps({"inline_keyboard": buttons})},
        files={"photo": ("banner.png", png, "image/png")}, timeout=60)
    r.raise_for_status()


# ---- state: a file on its own branch, so it never conflicts with glimpush ----------
STATE_BRANCH = "glimtrack-state"


def gh(method, path, **kw):
    return requests.request(method, f"https://api.github.com/repos/{os.environ['GITHUB_REPOSITORY']}/{path}",
                            headers={"Authorization": f"Bearer {os.environ['GITHUB_TOKEN']}",
                                     "Accept": "application/vnd.github+json"}, timeout=30, **kw)


def load_state():
    r = gh("GET", f"contents/{STATE_PATH}", params={"ref": STATE_BRANCH})
    if r.status_code == 404:
        return {}, None
    r.raise_for_status()
    j = r.json()
    return json.loads(base64.b64decode(j["content"])), j["sha"]


def ensure_branch():
    if gh("GET", f"git/ref/heads/{STATE_BRANCH}").status_code == 200:
        return
    base = os.environ.get("DEFAULT_BRANCH", "main")
    sha = gh("GET", f"git/ref/heads/{base}").json()["object"]["sha"]
    gh("POST", "git/refs", json={"ref": f"refs/heads/{STATE_BRANCH}", "sha": sha}).raise_for_status()


def save_state(state, sha, tag):
    ensure_branch()
    body = {"message": f"announce: {tag}", "branch": STATE_BRANCH,
            "content": base64.b64encode(json.dumps(state, indent=2).encode()).decode()}
    if sha:
        body["sha"] = sha
    gh("PUT", f"contents/{STATE_PATH}", json=body).raise_for_status()


# ---- main --------------------------------------------------------------------
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--app", default="glimkey")
    ap.add_argument("--version", default=os.environ.get("APP_VERSION", ""))
    ap.add_argument("--preview", help="write the banner here and exit")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--force", action="store_true", help="announce even if x did not go up")
    a = ap.parse_args()
    app = APPS[a.app]

    pv = parse_version(a.version)
    if not pv:
        print(f"Version '{a.version}' has no 1.x part, nothing to announce."); return
    major, x = pv
    label, x_label = f"v{major}.{x}", f"{major}.{x}.x"

    title, notes = top_entry(app["changelog"])
    highlights = [split_note(n) for n in notes[:4]] or [(title or "What's new", "See the changelog for details.")]

    if a.preview:
        render_banner(app, label, x_label, highlights).save(a.preview)
        print("Wrote", a.preview); return

    state, sha = load_state()
    last = state.get(a.app, {})
    if not a.force and (major, x) <= (last.get("major", 0), last.get("x", -1)):
        print(f"{a.version}: x={x} is not newer than {last}, staying silent."); return

    buf = io.BytesIO()
    render_banner(app, label, x_label, highlights).save(buf, "PNG")
    tag = f"v{a.version.lstrip('v')}"
    base = f"https://github.com/{app['repo']}"
    buttons = [[{"text": "Download", "url": f"{base}/releases/tag/{tag}"},
                {"text": "Source Code", "url": base}],
               [{"text": "Changelogs", "url": f"{base}/commits"}]]
    if os.environ.get("SCREENSHOTS_URL"):
        buttons[1].append({"text": "Screenshots", "url": os.environ["SCREENSHOTS_URL"]})
    caption = build_caption(app, label, title, notes)

    if a.dry_run:
        print(caption); return
    send_post(buf.getvalue(), caption, buttons)
    state[a.app] = {"major": major, "x": x, "tag": tag}
    save_state(state, sha, tag)
    print(f"Announced {label} ({tag}).")


if __name__ == "__main__":
    sys.exit(main())
