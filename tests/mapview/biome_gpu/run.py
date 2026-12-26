"""Run the standalone 1.21.1 Minecraft climate -> GPU proof; no game/save is opened."""
import os
import subprocess
import sys
from pathlib import Path
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE.parent))
from dependencies import lwjgl_jars

out = ROOT / 'build/biome-gpu-prototype'
out.mkdir(parents=True, exist_ok=True)
loom = ROOT / 'versions/1.21.1-fabric/.gradle/loom-cache/remapClasspath.txt'
if not loom.exists():
    raise SystemExit('Compile :1.21.1-fabric:compileJava first to create Loom classpath')
libs = [p for p in loom.read_text().split(os.pathsep) if Path(p).is_file()
        and 'minecraft-merged-intermediary' not in p and 'modules-2' in p]
def standalone(path):
    with ZipFile(path) as jar:
        return 'net/minecraft/core/Registry.class' in jar.namelist() and b'FabricRegistry' not in jar.read('net/minecraft/core/Registry.class')
mc = next(p for p in (ROOT / '.gradle/loom-cache/minecraftMaven').rglob('*1.21.1*.jar')
          if 'minecraft-merged-' in p.name and 'sources' not in p.name and standalone(p))
production = ROOT / 'artifacts/cartography/src/main'
java = production / 'java/net/rasanovum/cartography'
classes = production.parents[1] / 'versions/1.21.1-fabric/build/classes/java/main'
rosetta_version = next(line.split('=', 1)[1] for line in (ROOT / 'gradle.properties').read_text().splitlines()
                       if line.startswith('deps.rosetta='))
remapped = ROOT / '.gradle/loom-cache/remapped_mods/remapped/net/rasanovum/rosetta'
rosetta = next(remapped.glob(f'rosetta-1.21.1-fabric-*/{rosetta_version}/*-{rosetta_version}.jar'))
cp = os.pathsep.join([str(out), str(production / 'resources'), str(classes), str(mc), str(rosetta), *libs, *lwjgl_jars()])
# Use an argument file to avoid Windows command-line length limits.
args = out / 'javac.args'
args.write_text('\n'.join(['-cp', '"'+cp.replace('\\', '/')+'"', '-d', '"'+out.as_posix()+'"',
        *['"'+p.as_posix()+'"' for p in [*HERE.glob('*.java'), HERE.parent/'sparse/ProceduralGpuSpike.java', java/'map/biome/BiomeModelCompiler.java', java/'map/biome/ClimateCompiler.java', java/'map/biome/ClimateTree.java', java/'map/biome/BiomeModel.java', java/'client/gui/BiomeShaderSource.java', java/'client/gui/MapFramebuffer.java', java/'map/terrain/TerrainSectionCodec.java', java/'map/TerrainSampleCodec.java', java/'map/BiomePalette.java', java/'map/LandDistanceField.java', java/'map/BiomeRaster.java']]]), encoding='utf-8')
subprocess.run(['javac', '@'+str(args)], check=True)
args = out / 'java.args'
args.write_text('\n'.join(['-ea', '-Xmx2g', '--enable-native-access=ALL-UNNAMED', '-cp', '"'+cp.replace('\\','/')+'"',
                           'BiomeGpuTest', '"'+HERE.as_posix()+'"', '"'+out.as_posix()+'"']), encoding='utf-8')
subprocess.run(['java', '@'+str(args)], check=True)
