#!/usr/bin/env python3
"""Generates the bundled flag VectorDrawables (24x18 viewport, 4:3).

Each flag is built from flat paths only: bands, rectangles, circles, simple polygons
and stars. No gradients, no text, no external assets.
"""
import math
import os

OUT = os.path.join(os.path.dirname(__file__), "..", "android", "app", "src", "main", "res", "drawable")

def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return s if s else "0"

def rect(x, y, w, h, color):
    return (f"M{n(x)},{n(y)}h{n(w)}v{n(h)}h{n(-w)}z", color)

def hbands(bands):
    out, y = [], 0.0
    for color, h in bands:
        out.append(rect(0, y, 24, h, color))
        y += h
    return out

def vbands(bands):
    out, x = [], 0.0
    for color, w in bands:
        out.append(rect(x, 0, w, 18, color))
        x += w
    return out

def circle(cx, cy, r, color):
    return (f"M{n(cx - r)},{n(cy)}a{n(r)},{n(r)} 0 1,0 {n(2 * r)},0a{n(r)},{n(r)} 0 1,0 {n(-2 * r)},0z",
            color)

def polygon(points, color):
    return ("M" + "L".join(f"{n(x)},{n(y)}" for x, y in points) + "z", color)

def star(cx, cy, r, color, inner_ratio=0.382):
    pts = []
    for i in range(10):
        angle = -math.pi / 2 + i * math.pi / 5
        radius = r if i % 2 == 0 else r * inner_ratio
        pts.append((cx + radius * math.cos(angle), cy + radius * math.sin(angle)))
    return polygon(pts, color)

def cross(vx, vw, hy, hh, color):
    return [rect(vx, 0, vw, 18, color), rect(0, hy, 24, hh, color)]

FLAGS = {}

def flag(code, shapes):
    FLAGS[code] = shapes

# --- flat tribands / bicolours -------------------------------------------------------
flag("de", hbands([("#000000", 6), ("#DD0000", 6), ("#FFCE00", 6)]))
flag("fr", vbands([("#0055A4", 8), ("#FFFFFF", 8), ("#EF4135", 8)]))
flag("it", vbands([("#009246", 8), ("#FFFFFF", 8), ("#CE2B37", 8)]))
flag("ie", vbands([("#169B62", 8), ("#FFFFFF", 8), ("#FF883E", 8)]))
flag("be", vbands([("#000000", 8), ("#FDDA24", 8), ("#EF3340", 8)]))
flag("ro", vbands([("#002B7F", 8), ("#FCD116", 8), ("#CE1126", 8)]))
flag("nl", hbands([("#AE1C28", 6), ("#FFFFFF", 6), ("#21468B", 6)]))
flag("ru", hbands([("#FFFFFF", 6), ("#0039A6", 6), ("#D52B1E", 6)]))
flag("pl", hbands([("#FFFFFF", 9), ("#DC143C", 9)]))
flag("id", hbands([("#CE1126", 9), ("#FFFFFF", 9)]))
flag("at", hbands([("#ED2939", 6), ("#FFFFFF", 6), ("#ED2939", 6)]))
flag("hu", hbands([("#CE2939", 6), ("#FFFFFF", 6), ("#477050", 6)]))
flag("bg", hbands([("#FFFFFF", 6), ("#00966E", 6), ("#D62612", 6)]))
flag("lt", hbands([("#FDB913", 6), ("#006A44", 6), ("#C1272D", 6)]))
flag("lv", hbands([("#9E3039", 7.2), ("#FFFFFF", 3.6), ("#9E3039", 7.2)]))
flag("ee", hbands([("#0072CE", 6), ("#000000", 6), ("#FFFFFF", 6)]))
flag("co", hbands([("#FCD116", 9), ("#003893", 4.5), ("#CE1126", 4.5)]))
flag("pe", vbands([("#D91023", 8), ("#FFFFFF", 8), ("#D91023", 8)]))
flag("mx", vbands([("#006847", 8), ("#FFFFFF", 8), ("#CE1126", 8)]) + [circle(12, 9, 2.1, "#8B5A2B")])
flag("th", hbands([("#A51931", 3), ("#F4F5F8", 3), ("#2D2A4A", 6),
                   ("#F4F5F8", 3), ("#A51931", 3)]))
flag("es", hbands([("#AA151B", 4.5), ("#F1BF00", 9), ("#AA151B", 4.5)]))
flag("ir", hbands([("#239F40", 6), ("#FFFFFF", 6), ("#DA0000", 6)]) + [circle(12, 9, 1.6, "#DA0000")])
flag("ua", hbands([("#0057B7", 9), ("#FFD700", 9)]))
flag("ar", hbands([("#74ACDF", 6), ("#FFFFFF", 6), ("#74ACDF", 6)]) + [circle(12, 9, 1.6, "#F6B40E")])
flag("ae", hbands([("#00732F", 6), ("#FFFFFF", 6), ("#000000", 6)]) + [rect(0, 0, 6, 18, "#FF0000")])
flag("in", hbands([("#FF9933", 6), ("#FFFFFF", 6), ("#138808", 6)]) + [
    circle(12, 9, 2.2, "#000080"), circle(12, 9, 1.7, "#FFFFFF")])

# --- Nordic crosses -----------------------------------------------------------------
flag("no", [rect(0, 0, 24, 18, "#BA0C2F")] + cross(9, 6, 6.75, 4.5, "#FFFFFF")
     + cross(10.2, 3.6, 7.65, 2.7, "#00205B"))
flag("dk", [rect(0, 0, 24, 18, "#C60C30")] + cross(7, 4.5, 7.5, 3, "#FFFFFF"))
flag("fi", [rect(0, 0, 24, 18, "#FFFFFF")] + cross(8, 5, 7, 4, "#002F6C"))
flag("se", [rect(0, 0, 24, 18, "#006AA7")] + cross(8, 5, 7, 4, "#FECC00"))
flag("is", [rect(0, 0, 24, 18, "#02529C")] + cross(8, 5, 7, 4, "#FFFFFF")
     + cross(9.2, 2.6, 7.7, 2.6, "#DC1E35"))
flag("ch", [rect(0, 0, 24, 18, "#FF0000"), rect(10, 3, 4, 12, "#FFFFFF"),
            rect(5, 7.5, 14, 3, "#FFFFFF")])

# --- Union-flag family --------------------------------------------------------------
def union_canton(w=12, h=9):
    out = [rect(0, 0, w, h, "#012169")]
    out.append(("M0,0L" + f"{n(w)},{n(h)}" + "L" + f"{n(w)},0L0,{n(h)}z", "#FFFFFF"))
    out.append(("M0,0L" + f"{n(w / 2)},{n(h / 2)}" + "L0," + f"{n(h)}" + "z", "#C8102E"))
    out.append(("M" + f"{n(w)},0L{n(w / 2)},{n(h / 2)}L" + f"{n(w)},{n(h)}z", "#C8102E"))
    out.append(rect(w * 0.36, 0, w * 0.28, h, "#FFFFFF"))
    out.append(rect(0, h * 0.34, w, h * 0.32, "#FFFFFF"))
    out.append(rect(w * 0.42, 0, w * 0.16, h, "#C8102E"))
    out.append(rect(0, h * 0.40, w, h * 0.20, "#C8102E"))
    return out

flag("gb", union_canton(24, 18))
flag("au", [rect(0, 0, 24, 18, "#00008B")] + union_canton(12, 9) + [
    star(18, 4, 1.7, "#FFFFFF"), star(15, 12, 1.2, "#FFFFFF"),
    star(21, 9.5, 1.2, "#FFFFFF"), star(19.5, 15, 1.2, "#FFFFFF")])
flag("nz", [rect(0, 0, 24, 18, "#00247D")] + union_canton(12, 9) + [
    star(18, 5, 1.4, "#C8102E"), star(15.5, 11, 1.3, "#C8102E"),
    star(21, 9, 1.3, "#C8102E"), star(18, 14.5, 1.3, "#C8102E")])

# --- Stars, circles and crescents ---------------------------------------------------
flag("us", [rect(0, 0, 24, 18, "#FFFFFF")] + [
    rect(0, i * 18 / 13, 24, 18 / 13, "#B22234") for i in range(0, 13, 2)] + [
    rect(0, 0, 10, 18 * 7 / 13, "#3C3B6E")] + [
    circle(1.5 + 1.8 * c, 1.0 + 1.8 * r, 0.45, "#FFFFFF")
    for r in range(4) for c in range(5) if (r + c) % 2 == 0])
flag("jp", [rect(0, 0, 24, 18, "#FFFFFF"), circle(12, 9, 5.4, "#BC002D")])
flag("kr", [rect(0, 0, 24, 18, "#FFFFFF"), ("M7,9a5,5 0 0,1 10,0z", "#CD2E3A"),
            ("M7,9a5,5 0 0,0 10,0z", "#0047A0")] + [
    rect(3, 4, 3, 1.1, "#000000"), rect(3, 5.6, 3, 1.1, "#000000"),
    rect(18, 4, 3, 1.1, "#000000"), rect(18, 5.6, 3, 1.1, "#000000"),
    rect(3, 11.4, 3, 1.1, "#000000"), rect(3, 13, 3, 1.1, "#000000"),
    rect(18, 11.4, 3, 1.1, "#000000"), rect(18, 13, 3, 1.1, "#000000")])
flag("cn", [rect(0, 0, 24, 18, "#EE1C25"), star(5, 5, 3, "#FFDE00"),
            star(9.5, 2.2, 1, "#FFDE00"), star(10.6, 4.4, 1, "#FFDE00"),
            star(10.6, 7, 1, "#FFDE00"), star(9.5, 9.2, 1, "#FFDE00")])
flag("vn", [rect(0, 0, 24, 18, "#DA251D"), star(12, 9, 4.4, "#FFFF00")])
flag("tr", [rect(0, 0, 24, 18, "#E30A17"), circle(9.5, 9, 4.6, "#FFFFFF"),
            circle(11.2, 9, 3.7, "#E30A17"), star(16, 9, 2, "#FFFFFF")])
flag("pk", [rect(0, 0, 24, 18, "#01411C"), rect(0, 0, 6, 18, "#FFFFFF"),
            circle(14, 9, 4.2, "#FFFFFF"), circle(15.6, 8.4, 3.5, "#01411C"),
            star(17.6, 5.4, 1.5, "#FFFFFF")])
flag("sg", [rect(0, 0, 24, 18, "#FFFFFF"), rect(0, 0, 24, 9, "#EF3340"),
            circle(5.4, 4.5, 3.2, "#FFFFFF"), circle(6.6, 4.5, 2.7, "#EF3340")] + [
    circle(9.4 + 1.4 * (i % 2), 2.4 + 1.5 * (i // 2), 0.5, "#FFFFFF") for i in range(5)])
flag("hk", [rect(0, 0, 24, 18, "#DE2910")] + [
    circle(12 + 3.2 * math.cos(math.pi / 2 + i * 2 * math.pi / 5),
           9 + 3.2 * math.sin(math.pi / 2 + i * 2 * math.pi / 5), 1.9, "#FFFFFF")
    for i in range(5)])
flag("tw", [rect(0, 0, 24, 18, "#FE0000"), rect(0, 0, 12, 9, "#000095"),
            circle(6, 4.5, 2.7, "#FFFFFF"), circle(6, 4.5, 1.7, "#000095"),
            circle(6, 4.5, 0.9, "#FFFFFF")])
flag("br", [rect(0, 0, 24, 18, "#009C3B"),
            polygon([(12, 2.5), (22, 9), (12, 15.5), (2, 9)], "#FFDF00"),
            circle(12, 9, 3.6, "#002776"),
            ("M9.2,8.4a3.6,3.6 0 0,0 5.6,2.6", "#FFFFFF")]
     if False else [rect(0, 0, 24, 18, "#009C3B"),
                    polygon([(12, 2.5), (22, 9), (12, 15.5), (2, 9)], "#FFDF00"),
                    circle(12, 9, 3.6, "#002776")])
flag("cl", [rect(0, 0, 24, 9, "#FFFFFF"), rect(0, 9, 24, 9, "#D52B1E"),
            rect(0, 0, 8, 9, "#0039A6"), star(4, 4.5, 2, "#FFFFFF")])
flag("il", [rect(0, 0, 24, 18, "#FFFFFF"), rect(0, 0, 24, 2.5, "#0038B8"),
            rect(0, 15.5, 24, 2.5, "#0038B8"),
            polygon([(12, 4.5), (15.2, 10), (8.8, 10)], "#0038B8"),
            polygon([(12, 13.5), (8.8, 8), (15.2, 8)], "#0038B8")])
flag("za", [rect(0, 0, 24, 18, "#007A4D"), rect(0, 0, 24, 6, "#DE3831"),
            rect(0, 12, 24, 6, "#002395"),
            polygon([(0, 0), (10, 9), (0, 18)], "#000000"),
            polygon([(0, 4), (7, 9), (0, 14)], "#FFB612"),
            ("M0,4L7,9L0,14", "#FFFFFF"), ("M0,2L9,9L0,16", "#007A4D")])
flag("ca", [rect(0, 0, 6, 18, "#D52B1E"), rect(18, 0, 6, 18, "#D52B1E"),
            polygon([(12, 3), (13.2, 6.2), (16, 6), (14.2, 8.4), (15.4, 11),
                     (12.6, 10.4), (12, 14), (11.4, 10.4), (8.6, 11),
                     (9.8, 8.4), (8, 6), (10.8, 6.2)], "#D52B1E")])

HEADER = """<?xml version="1.0" encoding="utf-8"?>
<!-- Bundled vector flag, flat paths only (24x18 viewport = 4:3). -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="18dp"
    android:viewportWidth="24"
    android:viewportHeight="18">
"""
FOOTER = "</vector>\n"


def write(code, shapes):
    body = []
    for data, color in shapes:
        body.append('    <path\n        android:fillColor="%s"\n        android:pathData="%s" />\n'
                    % (color, data))
    path = os.path.join(OUT, "flag_%s.xml" % code)
    with open(path, "w", encoding="utf-8") as f:
        f.write(HEADER + "".join(body) + FOOTER)
    return path


def main():
    os.makedirs(OUT, exist_ok=True)
    for code in sorted(FLAGS):
        write(code, FLAGS[code])
    print("wrote %d flags: %s" % (len(FLAGS), " ".join(sorted(FLAGS))))


if __name__ == "__main__":
    main()
