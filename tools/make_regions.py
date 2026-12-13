#!/usr/bin/env python3
"""Makes app/src/main/assets/regions.txt"""
import json, re, sys, unicodedata, collections
from shapely.geometry import shape, MultiPolygon, Polygon
from shapely.ops import unary_union

GROW = 0.03
MAX_POINTS = 80
MAX_LISTED = 60
MIN_KM2 = 150

def slug(s):
    s = unicodedata.normalize("NFKD", s).encode("ascii", "ignore").decode()
    return re.sub(r"[^A-Za-z0-9]+", "-", s).strip("-").upper()[:24] or "X"

def km2(geoms):
    g = unary_union([shape(x) for x in geoms])
    import math
    return g.area * 111.32 * 111.32 * math.cos(math.radians(g.centroid.y))

def parts(g):
    return list(g.geoms) if isinstance(g, MultiPolygon) else [g]

def outline(geoms):
    g = unary_union([shape(x) for x in geoms]).buffer(0)
    ps = sorted(parts(g), key=lambda p: -p.area)
    if not ps: return None
    big = ps[0]
    side = 1 if big.centroid.x >= 0 else -1
    kept = [p for p in ps if p.area >= 0.02 * big.area and (p.centroid.x >= 0) == (side > 0) and p.distance(big) < 5.0]
    shp = kept[0] if len(kept) == 1 else unary_union(kept).convex_hull
    shp = shp.buffer(GROW, join_style=2)
    if isinstance(shp, MultiPolygon): shp = shp.convex_hull
    tol = 0.01
    while True:
        s = shp.simplify(tol, preserve_topology=True)
        if isinstance(s, MultiPolygon): s = s.convex_hull
        pts = list(s.exterior.coords)[:-1]
        if len(pts) <= MAX_POINTS: break
        tol *= 1.6
    return [(round(x, 3), round(y, 3)) for x, y in pts]

NAMES = {"US-DC": "District of Columbia"}

def main(path):
    feats = json.load(open(path, encoding="utf-8"))["features"]
    by_country = collections.defaultdict(list)
    names = {}
    for f in feats:
        p = f["properties"]
        iso2 = p.get("iso_3166_2") or ""
        cc = p.get("iso_a2") or ""
        if not re.fullmatch(r"[A-Z]{2}", cc): cc = iso2[:2] if re.fullmatch(r"[A-Z]{2}-.*", iso2) else ""
        if not cc: continue
        by_country[cc].append(f)
        names.setdefault(cc, p.get("admin") or cc)
    out = []
    for cc in sorted(by_country, key=lambda c: names[c]):
        fs = by_country[cc]
        units = collections.OrderedDict()
        for f in fs:
            p = f["properties"]
            iso2 = p.get("iso_3166_2") or ""
            key = iso2 if re.fullmatch(r"[A-Z]{2}-[A-Z0-9]{1,3}", iso2) else cc + "-" + slug(p.get("name") or "x")
            u = units.setdefault(key, {"name": p.get("name_en") or p.get("name") or key, "geoms": [], "region": p.get("region"), "area": 0})
            a = km2([f["geometry"]])
            u["geoms"].append(f["geometry"]); u["area"] += a
            if a > u.get("main", -1):
                u["main"] = a; u["name"] = p.get("name_en") or p.get("name") or key
        if len(units) > 1:
            big = {k: u for k, u in units.items() if u["area"] >= MIN_KM2}
            if big: units = collections.OrderedDict(big)
        regions = []
        total = sum(u["area"] for u in units.values())
        if len(units) <= MAX_LISTED:
            regions = [(k, u["name"], u["geoms"]) for k, u in units.items()]
        else:
            groups = collections.OrderedDict()
            for k, u in units.items():
                if u["region"]: groups.setdefault(u["region"], []).extend(u["geoms"])
            if 5 <= len(groups) <= 40 and all(u["region"] for u in units.values()) and total < 3_000_000:
                regions = [(cc + "-" + slug(n), n, g) for n, g in groups.items()]
            elif total > 100_000:
                regions = [(k, u["name"], u["geoms"]) for k, u in units.items()]
            else:
                regions = [(cc, names[cc], [g for u in units.values() for g in u["geoms"]])]
        lines = []
        for rid, name, geoms in sorted(regions, key=lambda r: NAMES.get(r[0], r[1])):
            pts = outline(geoms)
            if not pts or len(pts) < 3: continue
            name = NAMES.get(rid, name).replace("|", "/").strip()
            lines.append("R|%s|%s|%s" % (rid, name, ";".join("%g,%g" % xy for xy in pts)))
        if lines:
            out.append("C|%s|%s" % (cc, names[cc].replace("|", "/")))
            out.extend(lines)
    dst = "app/src/main/assets/regions.txt"
    open(dst, "w", encoding="utf-8").write("\n".join(out) + "\n")
    print("countries", sum(1 for l in out if l.startswith("C|")), "regions", sum(1 for l in out if l.startswith("R|")), dst)

if __name__ == "__main__":
    main(sys.argv[1])
