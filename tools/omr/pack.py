"""把 homr 的识别结果和原照片打成交换文件（格式见 docs/score-format.md）。

用法: pack.py 识别结果.musicxml 原照片 识别所用图片宽 高 曲名 作者 输出.mxl
"""
import datetime, json, re, struct, sys, zipfile

xml_path, photo, w, h, title, composer, out = sys.argv[1:8]
w, h = float(w), float(h)
xml = open(xml_path, encoding="utf-8").read()
positions, n = {}, 0


def number(m):
    """给每个音符编号；homr 把大致位置写在注释 <!-- imgpos: x, y --> 里。"""
    global n
    body = m.group(0)
    if "<pitch>" not in body:
        return body
    nid = f"n{n}"; n += 1
    p = re.search(r"imgpos:\s*(-?[\d.]+),\s*(-?[\d.]+)", body)
    if p:
        positions[nid] = [0, round(min(max(float(p[1]) / w, 0), 1), 4), round(min(max(float(p[2]) / h, 0), 1), 4)]
    return re.sub(r"^<note\b", f'<note id="{nid}"', body, count=1)


xml = re.sub(r"<note\b.*?</note>", number, xml, flags=re.S)
data = open(photo, "rb").read()
ext = "png" if data[:4] == b"\x89PNG" else "jpg"
size = struct.unpack(">II", data[16:24]) if ext == "png" else (int(w), int(h))
page = f"pianomaster/pages/1.{ext}"
manifest = {
    "format": 1, "generator": "tools/omr/pack.py", "title": title, "composer": composer,
    "createdAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "source": {"kind": "photo", "name": photo.split("/")[-1]},
    "pages": [{"file": page, "width": size[0], "height": size[1], "reviewed": False}], "positions": positions,
}
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr(zipfile.ZipInfo("mimetype"), "application/vnd.recordare.musicxml", zipfile.ZIP_STORED)
    z.writestr("META-INF/container.xml", '<?xml version="1.0" encoding="UTF-8"?>\n<container><rootfiles><rootfile full-path="score.musicxml" media-type="application/vnd.recordare.musicxml+xml"/></rootfiles></container>\n')
    z.writestr("score.musicxml", xml)
    z.writestr("pianomaster/manifest.json", json.dumps(manifest, ensure_ascii=False, indent=1))
    z.write(photo, page)
print(f"{n} 个音符，{len(positions)} 个有位置 → {out}")
