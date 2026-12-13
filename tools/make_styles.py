#!/usr/bin/env python3
"""Makes the Scanner and Code Rain map styles from the dark minimap style"""
import copy
import json

SRC = "app/src/main/assets/minimap_dark.json"

THEMES = {
    "scanner_style.json": {
        "bg": "#070404", "landuse-residential": "#0e0807", "landuse-industrial": "#120908", "park": "#0c0b06",
        "landcover-green": "#0b0a06", "landcover-sand": "#130c06", "water": "#12060a", "waterway": "#2a0a12",
        "aeroway": "#150a08", "building": "#1b0d0b", "building-3d": "#210f0c",
        "road-casing": "#000000", "road-minor": "#3a1410", "road-tertiary": "#5c1a12", "road-secondary": "#7e2414",
        "road-primary": "#b0321a", "road-motorway": "#ff3b1f", "rail": "#3a1d14",
        "road-label": ("#ffb000", "#000000"), "place-minor": ("#c98f7f", "#000000"), "place-major": ("#ffd8c0", "#000000"),
    },
    "code_style.json": {
        "bg": "#000000", "landuse-residential": "#010603", "landuse-industrial": "#020804", "park": "#001a07",
        "landcover-green": "#00140a", "landcover-sand": "#060a02", "water": "#00110d", "waterway": "#003322",
        "aeroway": "#030a05", "building": "#031a09", "building-3d": "#042610",
        "road-casing": "#000000", "road-minor": "#0b3d16", "road-tertiary": "#0f5a1f", "road-secondary": "#128a2a",
        "road-primary": "#19c23c", "road-motorway": "#00ff41", "rail": "#0a3a14",
        "road-label": ("#00ff41", "#000000"), "place-minor": ("#3dbb55", "#000000"), "place-major": ("#b6ffb6", "#000000"),
    },
}

KEYS = {"background": "background-color", "fill": "fill-color", "line": "line-color", "fill-extrusion": "fill-extrusion-color"}

base = json.load(open(SRC))
for out, colours in THEMES.items():
    style = copy.deepcopy(base)
    style["name"] = out.replace("_style.json", "").title()
    for layer in style["layers"]:
        want = colours.get(layer["id"])
        if want is None:
            raise SystemExit(f"{out}: no colour for layer {layer['id']}")
        paint = layer.setdefault("paint", {})
        if layer["type"] == "symbol":
            paint["text-color"], paint["text-halo-color"] = want
        else:
            paint[KEYS[layer["type"]]] = want
    json.dump(style, open("app/src/main/assets/" + out, "w"), indent=1)
    print("wrote", out)
