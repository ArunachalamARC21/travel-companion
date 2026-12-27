"""Builds the offline road file for an area, to be imported on the phone.

Run from the project folder:
    tools/.venv/Scripts/python.exe tools/build_road_files.py
Optional: --bbox WEST SOUTH EAST NORTH
"""
import argparse
import os
import pathlib
import subprocess
import sys
import urllib.request

import osmium
import valhalla

SOURCE = "https://download.geofabrik.de/asia/india/southern-zone-latest.osm.pbf"
# An example area in Tamil Nadu and Kerala; give your own with --bbox.
DEFAULT_BBOX = (76.35, 10.20, 77.20, 11.50)

DATA = pathlib.Path("offline-data")


def download(target):
    if target.exists():
        return
    print("Downloading", SOURCE, flush=True)
    request = urllib.request.Request(SOURCE, headers={"User-Agent": "TravelAssistant/0.1"})
    partial = target.with_suffix(".part")
    with urllib.request.urlopen(request) as reply, open(partial, "wb") as out:
        while chunk := reply.read(1 << 20):
            out.write(chunk)
    partial.rename(target)


def clip(source, target, bbox):
    """Keeps every road that has a point inside the box, with all of its points."""
    west, south, east, north = bbox
    target.unlink(missing_ok=True)
    kept = 0
    with osmium.BackReferenceWriter(str(target), ref_src=str(source), overwrite=True) as writer:
        roads = (
            osmium.FileProcessor(str(source))
            .with_locations()
            .with_filter(osmium.filter.KeyFilter("highway", "route"))
        )
        for item in roads:
            if not item.is_way():
                continue
            if any(
                n.location.valid() and west <= n.location.lon <= east and south <= n.location.lat <= north
                for n in item.nodes
            ):
                writer.add_way(item)
                kept += 1
    print("Kept", kept, "roads", flush=True)


def build(clipped):
    tiles = DATA / "tiles"
    config = DATA / "valhalla.json"
    tar = DATA / "roads.tar"
    tiles.mkdir(exist_ok=True)
    # get_config insists that both paths exist already.
    tar.touch()
    settings = valhalla.get_config(tile_extract=str(tar.resolve()), tile_dir=str(tiles.resolve()))
    config.write_text(__import__("json").dumps(settings))
    # Called directly: the package's own launcher does not find its programs on Windows.
    package = pathlib.Path(valhalla.__file__).parent
    libraries = str(package.parent / "pyvalhalla.libs")
    env = dict(os.environ, PATH=libraries + os.pathsep + os.environ.get("PATH", ""))
    subprocess.run([package / "bin" / "valhalla_build_tiles.exe", "-c", config, clipped], check=True, env=env)
    extract = [sys.executable, "-m", "valhalla.valhalla_build_extract"]
    subprocess.run([*extract, "-c", config, "-v", "--overwrite"], check=True, env=env)
    print(f"Wrote {tar} ({tar.stat().st_size / 1e6:.0f} MB)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--bbox", nargs=4, type=float, default=DEFAULT_BBOX)
    bbox = parser.parse_args().bbox
    DATA.mkdir(exist_ok=True)
    source = DATA / "southern-zone.osm.pbf"
    clipped = DATA / "area.osm.pbf"
    download(source)
    clip(source, clipped, bbox)
    build(clipped)
