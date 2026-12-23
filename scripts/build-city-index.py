#!/usr/bin/env python3
"""Maintainer-only. Build the shared GeoNames snapshot from local CC BY 4.0 extracts."""
import argparse
import json
from pathlib import Path
import re
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "apps/user-web/src/weather/cities.json"
CHINESE = re.compile(r"[\u3400-\u9fff·]+")
PROVINCES = dict(zip(
    "01 02 03 04 05 06 07 08 09 10 11 12 13 14 15 16 18 19 20 21 22 23 24 25 26 28 29 30 31 32 33".split(),
    "安徽 浙江 江西 江苏 吉林 青海 福建 黑龙江 河南 河北 湖南 湖北 新疆 西藏 甘肃 广西 贵州 辽宁 内蒙古 宁夏 北京 上海 山西 山东 陕西 天津 云南 广东 海南 四川 重庆".split()))
# Some international rows list an older name, a transliteration or only a traditional spelling.
LABELS = {
    5128581: "纽约", 5368361: "洛杉矶", 5391959: "旧金山", 5809844: "西雅图", 4887398: "芝加哥",
    4140963: "华盛顿", 4930956: "波士顿", 6173331: "温哥华", 6167865: "多伦多", 6077243: "蒙特利尔",
    2147714: "悉尼", 2158177: "墨尔本", 2193733: "奥克兰", 1880252: "新加坡", 1609350: "曼谷",
    1850147: "东京", 1853909: "大阪", 1835848: "首尔", 1819729: "香港", 1821274: "澳门",
    1668341: "台北", 1642911: "雅加达", 1581130: "河内", 1735161: "吉隆坡", 1701668: "马尼拉",
    2643743: "伦敦", 2988507: "巴黎", 2950159: "柏林", 3169070: "罗马", 3117735: "马德里",
    3143244: "奥斯陆", 524901: "莫斯科", 745044: "伊斯坦布尔", 1273294: "德里", 292223: "迪拜",
    2314302: "金沙萨", 993800: "约翰内斯堡", 3936456: "利马", 3448439: "圣保罗"
}


def chinese_names(archive, ids):
    names = {}
    with ZipFile(archive) as z, z.open("CN.txt") as rows:
        for raw in rows:
            fields = raw.decode().rstrip("\r\n").split("\t")
            if fields[1] not in ids or fields[2] not in ("zh", "zh-CN", "zh-Hans"):
                continue
            name = fields[3]
            if fields[7] or fields[9] or not CHINESE.fullmatch(name):
                continue
            priority = (fields[4] != "1", fields[2] == "zh", bool(fields[6]), int(fields[0]))
            if fields[1] not in names or priority < names[fields[1]][0]:
                names[fields[1]] = (priority, name)
    return {int(key): value for key, (_, value) in names.items()}


def build(cities, regions, aliases):
    with ZipFile(cities) as z:
        rows = [line.split("\t") for line in z.read("cities15000.txt").decode().splitlines()]
    names = chinese_names(aliases, {r[0] for r in rows if r[8] == "CN"})
    names.update(LABELS)
    areas = {r[0]: r[1] for r in (line.split("\t") for line in regions.read_text(encoding="utf-8").splitlines())}
    used, result = {}, []
    for row in sorted(rows, key=lambda r: (-int(r[14]), int(r[0]))):
        if "DUPLICATE OF" in row[1]:
            continue
        key = int(row[0])
        region = row[8] + "." + row[10]
        if region in areas:
            used[region] = [areas[region], PROVINCES.get(row[10], "") if row[8] == "CN" else ""]
        alternatives = [n for n in row[3].split(",") if CHINESE.fullmatch(n)]
        zh = names.get(key) or next(iter(alternatives), "")
        if row[8] == "CN" and len(zh) > 2 and zh.endswith("市"):
            zh = zh[:-1]
        item = [key, round(float(row[4]) * 100), round(float(row[5]) * 100), region, row[1], zh]
        # CN.txt identifies historic names. Avoid reintroducing obsolete district names from the flat list.
        if row[8] != "CN":
            variants = sorted({n.removesuffix("市") for n in alternatives} - {"", zh})
            if variants:
                item.append(variants)
        result.append(item)
    if len(result) != len({r[0] for r in result}) or len(result) < 30000:
        raise ValueError("Incomplete city snapshot")
    return {"source": "GeoNames · https://www.geonames.org/ · CC BY 4.0",
            "regions": used, "cities": result}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cities", type=Path, help="cities15000.zip")
    parser.add_argument("regions", type=Path, help="admin1CodesASCII.txt")
    parser.add_argument("aliases", type=Path, help="alternatenames/CN.zip")
    snapshot = build(**vars(parser.parse_args()))
    # One record per line to keep snapshot changes reviewable.
    def compact(value):
        return json.dumps(value, ensure_ascii=False, separators=(",", ":"))
    content = '{"source":' + compact(snapshot["source"]) + ',\n"regions":{\n'
    content += ",\n".join(compact(k) + ":" + compact(v) for k, v in sorted(snapshot["regions"].items()))
    content += '},\n"cities":[\n' + ",\n".join(map(compact, snapshot["cities"])) + "]}\n"
    if len(content.encode()) > 2 * 1024 * 1024:
        raise ValueError("City index exceeds the repository file budget")
    OUTPUT.parent.mkdir(exist_ok=True)
    OUTPUT.write_text(content, encoding="utf-8")
    print(len(snapshot["cities"]), "cities,", len(content.encode()), "bytes")
