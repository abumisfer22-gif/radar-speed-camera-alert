"""Adds the camera described in an issue form (env ISSUE_BODY) to cameras/cameras.json."""
import json, math, os, re

PATH = "cameras/cameras.json"
body = os.environ.get("ISSUE_BODY", "")
issue = os.environ.get("ISSUE_NUMBER", "")
# The app also writes everything into the title ("كاميرا جديدة: lat, lon • الحد 120 • اتجاه 45°"),
# which survives when the form is not shown (e.g. opened in the GitHub mobile app).
title = os.environ.get("ISSUE_TITLE", "").translate(str.maketrans("٠١٢٣٤٥٦٧٨٩", "0123456789"))


def field(key):
    # issue forms render as "### Label (key)\n\nvalue"
    m = re.search(r"###[^\n]*\(" + key + r"\)[^\n]*\n+(.*?)(?=\n###|\Z)", body, re.S)
    v = m.group(1).strip() if m else ""
    return "" if v in ("_No response_", "None") else v


def out(added, message):
    with open(os.environ.get("GITHUB_OUTPUT", "/dev/null"), "a") as f:
        f.write(f"added={'true' if added else 'false'}\n")
        f.write("message<<EOF\n" + message + "\nEOF\n")
    print(message)


def num(s):
    s = s.replace("،", ".").replace(",", ".").strip()
    s = s.translate(str.maketrans("٠١٢٣٤٥٦٧٨٩", "0123456789"))
    return float(s)


def dist(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * 6371000 * math.asin(math.sqrt(h))


def from_title(pattern):
    m = re.search(pattern, title)
    return m.groups() if m else None


try:
    if field("lat") and field("lon"):
        lat, lon = num(field("lat")), num(field("lon"))
    else:
        lat, lon = map(float, from_title(r"(-?\d{1,2}\.\d+)\s*[,،]\s*(-?\d{1,3}\.\d+)") or ("x", "x"))
    if not (-90 <= lat <= 90 and -180 <= lon <= 180):
        raise ValueError
except ValueError:
    out(False, "❌ ما قدرت أقرأ الإحداثيات (خط العرض وخط الطول). عدّل الطلب وأعد إضافة الوسم approved.")
    raise SystemExit(0)

speed = re.sub(r"\D", "", field("maxspeed").translate(str.maketrans("٠١٢٣٤٥٦٧٨٩", "0123456789")))
if not speed:
    speed = (from_title(r"الحد\s*(\d+)") or ("",))[0]
direction = (from_title(r"اتجاه\s*(\d+)") or ("",))[0]
kind = field("type")
if not kind:
    for k in ("إشارة", "متحركة", "متوسط", "ثابتة"):
        if "كاميرا " + k in title:
            kind = {"إشارة": "إشارة مرور", "متوسط": "متوسط سرعة"}.get(k, k)
            break
cams = json.load(open(PATH, encoding="utf-8"))
for c in cams:
    if dist((lat, lon), (c["lat"], c["lon"])) < 30:
        out(False, "ℹ️ هذه الكاميرا موجودة في القاعدة من قبل. شكراً!")
        raise SystemExit(0)

cam = {"lat": round(lat, 6), "lon": round(lon, 6)}
if speed:
    cam["maxspeed"] = speed
if direction:
    cam["dir"] = int(direction) % 360
if kind and kind != "غير متأكد":
    cam["type"] = "كاميرا " + kind
cam["issue"] = int(issue) if issue.isdigit() else issue
cams.append(cam)
with open(PATH, "w", encoding="utf-8") as f:
    f.write("[\n" + ",\n".join(json.dumps(c, ensure_ascii=False) for c in cams) + "\n]\n")
out(True, f"✅ تمت إضافة الكاميرا ({lat:.5f}, {lon:.5f}) إلى القاعدة المشتركة، وبتوصل لكل المستخدمين خلال ساعات. شكراً!")
