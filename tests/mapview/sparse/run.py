"""Fast proofs by default; expensive benchmarks and real GL tests are opt-in."""
import argparse
import os
import subprocess
import sys
from pathlib import Path
from datetime import datetime

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE.parent))
from dependencies import mvstore_jar

parser = argparse.ArgumentParser()
parser.add_argument("--gpu", action="store_true")
parser.add_argument("--recovery", action="store_true")
parser.add_argument("--real-fixture", type=Path)
parser.add_argument("--dense", type=int, help="number of synthetic dense regions to write")
parser.add_argument("--scattered", action="store_true")
args = parser.parse_args()
build = ROOT / "build/sparse-terrain"
classes = build / "proof-classes"
classes.mkdir(parents=True, exist_ok=True)
terrain = ROOT / "artifacts/cartography/src/main/java/net/rasanovum/cartography/map/terrain"
cp = os.pathsep.join([str(classes), str(mvstore_jar())])
sources = [terrain / "TerrainPyramid.java", terrain / "TerrainSectionCodec.java"]
tests = ("SparseTerrainModelTest", "TerrainHierarchyTest", "SparseSelectionSpike", "TerrainTextureSpike")
sources += [HERE / (name + ".java") for name in (*tests, "SparseHierarchySpike", "SectionStoreSpike", "StoreRecoverySpike")]
subprocess.run(["javac", "--release", "17", "-cp", cp, "-d", str(classes), *map(str, sources)], check=True)


def java(main, *arguments):
    subprocess.run(["java", "-ea", "-Xmx512m", "-cp", cp, main, *map(str, arguments)], check=True)


for test in tests:
    java(test)
if args.gpu:
    subprocess.run([sys.executable, str(HERE / "gpu_compare.py")], check=True)
if args.recovery or args.real_fixture or args.dense or args.scattered:
    output = build / ("run-" + datetime.now().strftime("%Y%m%d-%H%M%S-%f"))
    output.mkdir()
    if args.recovery:
        java("StoreRecoverySpike", output / "recovery", 500)
    if args.real_fixture:
        java("SectionStoreSpike", "real", output / "real.mv", args.real_fixture)
    if args.dense:
        java("SectionStoreSpike", "dense", output / "dense.mv", args.dense)
    if args.scattered:
        java("SectionStoreSpike", "scattered", output / "scattered.mv", 5000)
