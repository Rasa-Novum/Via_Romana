"""Compare direct and pre-baked procedural sampling with the same saved presentation shader."""
import os
import pathlib
import re
import subprocess
import sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from dependencies import lwjgl_jars

ROOT = pathlib.Path(__file__).resolve().parents[3]
BUILD = ROOT / "build/sparse-terrain/gpu"
BUILD.mkdir(exist_ok=True, parents=True)
SHADERS = "artifacts/cartography/src/main/resources/assets/cartography/shaders/core/"
CHECKPOINT = "da0425e9a410d248e10ae04fc6d0d1976362d8fc"


def saved(name, untracked=False):
    revision = CHECKPOINT + ("^3" if untracked else "")
    # The checkpoint predates the current resource namespace.
    files = subprocess.check_output(["git", "ls-tree", "-r", "--name-only", revision], cwd=ROOT, text=True)
    path, = (path for path in files.splitlines() if path.endswith("/shaders/core/" + name))
    return subprocess.check_output(["git", "show", revision + ":" + path], cwd=ROOT, text=True)


hash_body = saved("map_hash.glsl", True)
bake_body = saved("map_tile_bake_body.glsl", True)
light = (ROOT / SHADERS / "map_lightmap.glsl").read_text()
presentation = saved("map_composite_body.glsl")
bake = saved("map_tile_bake.fsh", True).replace('#moj_import "map_hash.glsl"', hash_body).replace(
    '#moj_import "map_tile_bake_body.glsl"', bake_body)
wrapper = saved("map_composite.fsh").replace('#moj_import "map_hash.glsl"', hash_body).replace(
    '#moj_import "map_lightmap.glsl"', light)
direct_functions = bake_body[:bake_body.index("void main()")]
direct_functions = re.sub(r"\bSampler([012])\b", r"Native\1", direct_functions)
direct_functions += """
vec4 directAt(ivec2 pixel, int sampleStep) {
    ivec2 corner = TileOrigin + (pixel - ivec2(3)) * sampleStep;
    int raw = sampleId(sourceAt(corner >> 3));
    if (raw == 0) return vec4(0.0);
    return vec4(float(terrainColour(corner,raw,sampleStep)), float(coastAt(corner,sampleStep)), 255.0, 255.0) / 255.0;
}
"""
# These literals match the archived checkpoint shader, not the current biome/world shader.
direct_presentation = presentation.replace(
    "vec4 ld = tileTexel(Sampler0, p, ldOrigin);", "vec4 ld = directAt(p - ldOrigin, sampleStep);").replace(
    "vec4 ld = tileTexel(Sampler0, tap, ldOrigin);",
    "vec4 ld = directAt(tap - ldOrigin, sampleStep);")
direct_presentation = ("uniform sampler2D Native0;\nuniform sampler2D Native1;\nuniform sampler2D Native2;\n"
                       "uniform vec4 SourceBounds;\nuniform ivec2 TileOrigin;\n" + direct_functions + direct_presentation)
for name, content in (
        ("bake", bake), ("cached", wrapper.replace('#moj_import "map_composite_body.glsl"', presentation)),
        ("direct", wrapper.replace('#moj_import "map_composite_body.glsl"', direct_presentation))):
    (BUILD / (name + ".frag")).write_text(content)
(BUILD / "screen.vert").write_text("""#version 150
uniform vec2 AtlasSpan;
out vec2 texCoord;
out vec2 atlasPixel;
flat out ivec3 tileData;
void main() {
    texCoord = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    gl_Position = vec4(texCoord * 2.0 - 1.0,0,1);
    atlasPixel = vec2(3.0) + texCoord * AtlasSpan;
    tileData = ivec3(0,0,1);
}
""")
for name in ("bake", "cached", "direct"):
    subprocess.run(["glslangValidator", "-l", str(BUILD / "screen.vert"), str(BUILD / (name + ".frag"))], check=True)
jars = lwjgl_jars()
cp = os.pathsep.join(jars)
subprocess.run(["javac", "-cp", cp, "-d", str(BUILD),
                str(ROOT / "tests/mapview/sparse/ProceduralGpuSpike.java")], check=True)
subprocess.run(["java", "--enable-native-access=ALL-UNNAMED", "-cp", os.pathsep.join([str(BUILD), cp]),
                "ProceduralGpuSpike", str(BUILD)], check=True)

model_classes = ROOT / "build/sparse-terrain"
combined_cp = os.pathsep.join([str(BUILD), str(model_classes), cp])
subprocess.run(["javac", "--release", "17", "-cp", combined_cp, "-d", str(BUILD),
                str(ROOT / "artifacts/cartography/src/main/java/net/rasanovum/cartography/map/terrain/TerrainPyramid.java"),
                *[str(ROOT / "tests/mapview/sparse" / name) for name in
                  ("SparseHierarchySpike.java", "TerrainTextureSpike.java",
                   "SparsePartitionGpuSpike.java")]], check=True)
subprocess.run(["java", "-Xmx512m", "--enable-native-access=ALL-UNNAMED", "-cp", combined_cp,
                "SparsePartitionGpuSpike"], check=True)
