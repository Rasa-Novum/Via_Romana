"""Link both production shader variants and render the actual transition function offscreen."""
import os
import subprocess
from pathlib import Path
from dependencies import lwjgl_jars

ROOT = Path(__file__).resolve().parents[2]
SHADERS = ROOT / "artifacts/cartography/src/main/resources/assets/cartography/shaders/core"
BUILD = ROOT / "build/sparse-terrain/colour-transition-gpu"
BUILD.mkdir(parents=True, exist_ok=True)
body = (SHADERS / "map_composite_body.glsl").read_text()
light = (SHADERS / "map_lightmap.glsl").read_text()
for stem in ("map_composite", "map_composite_pipeline"):
    frag = (SHADERS / (stem + ".fsh")).read_text().replace('#moj_import "map_lightmap.glsl"', light).replace('#moj_import "map_composite_body.glsl"', body)
    vert = BUILD / (stem + ".vert")
    vertex = (SHADERS / (stem + ".vsh")).read_text()
    vert.write_text(vertex)
    fragment = BUILD / (stem + ".frag")
    fragment.write_text(frag)
    subprocess.run(["glslangValidator", "-l", str(vert), str(fragment)], check=True)

# Exercise the exact production biome/world transition instead of a separately reconstructed blend.
probe = (SHADERS / "map_composite.fsh").read_text().replace('#moj_import "map_lightmap.glsl"', light).replace('#moj_import "map_composite_body.glsl"', body[:body.index("void main()")])
probe += """
void main() {
    SampleStep = 1.0;
    HasObserved = true;
    atlasOffset = ivec2(0);
    fragColor = terrainAt(ivec2(gl_FragCoord.xy), CentreFeather);
}
"""
(BUILD / "probe.frag").write_text(probe)
page_probe = probe[:probe.rindex("void main()")]
page_probe += """
void main() {
    int x = int(gl_FragCoord.x);
    ivec2 tile = x == 0 ? ivec2(-1,-1) : x == 1 ? ivec2(0,-1) : x == 2 ? ivec2(-1,0) : ivec2(0,0);
    fragColor = vec4(lookupTerrain(tile)) / 255.0;
}
"""
(BUILD / "page_probe.frag").write_text(page_probe)
(BUILD / "screen.vert").write_text("""#version 150
out vec2 texCoord;
void main() {
    texCoord = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    gl_Position = vec4(texCoord * 2.0 - 1.0, 0.0, 1.0);
}
""")
jars = lwjgl_jars()
cp = os.pathsep.join([str(BUILD), *jars])
subprocess.run(["javac", "-cp", cp, "-d", str(BUILD), str(ROOT / "tests/mapview/sparse/ProceduralGpuSpike.java"),
                str(ROOT / "tests/mapview/ColourTransitionGpuTest.java")], check=True)
subprocess.run(["java", "--enable-native-access=ALL-UNNAMED", "-cp", cp, "ColourTransitionGpuTest", str(BUILD)], check=True)
