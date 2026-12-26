"""Compile and exercise the dependency-free production vector geometry."""
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build/vector-tests"
SOURCE = ROOT / "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map"
BUILD.mkdir(parents=True, exist_ok=True)
subprocess.run(["javac", "-d", str(BUILD), *(str(SOURCE / name) for name in (
    "MapVectorPath.java", "MapVectorStyle.java", "MapVectorLayer.java", "MapVectorTriangulation.java"
)), str(Path(__file__).with_name("MapVectorTest.java"))], check=True)
subprocess.run(["java", "-cp", str(BUILD), "net.rasanovum.cartography.client.map.MapVectorTest"], check=True)
