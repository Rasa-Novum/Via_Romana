"""Export the pre-extraction graph into the ignored benchmark build directory."""
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
reference = sys.argv[1] if len(sys.argv) > 1 else "4acb4fcce13e75f319b64edcdcd92b12c9c6729b^"
revision = subprocess.check_output(["git", "rev-parse", "--verify", reference + "^{commit}"], cwd=root, text=True).strip()
output = root / "build/network-baseline"
package = "net/rasanovum/viaromana"
for name in (
    "path/Node.java", "path/GraphStorage.java", "path/PathGraph.java", "path/GraphMutationResult.java",
    "path/ScopeNetwork.java", "path/ScopeState.java", "path/DestinationMetadata.java",
    "path/LinkExtensionDataStorage.java", "path/SubnetLinkExtension.java",
    "api/IPathGraph.java", "api/link/LinkExtensionData.java",
):
    source = subprocess.check_output(["git", "show", f"{revision}:src/main/java/{package}/{name}"], cwd=root)
    if name == "path/SubnetLinkExtension.java":
        # The graph never calls the overload for the removed sign editor type.
        start = source.index(b"    public static Optional<Assignment> get(LinkHandler.LinkData")
        end = source.index(b"    public static Optional<Assignment> get(LinkExtensionData", start)
        source = source[:start] + source[end:]
    target = output / "src" / package / name
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(source)

# Translate the shared workload to the historical graph API and original clearance value.
benchmark = (root / "tests/path/GraphBenchmark.java").read_text(encoding="utf-8")
calls = {'0.75F, NodeType.TELEPORT': '0.75F, 3, NodeType.TELEPORT',
 'graph.nearest(position.asLong(), 12)': 'graph.getNearestNode(position, 12)',
 'graph.nearby(SAMPLES.get(i).pos().asLong(), 12)': 'graph.queryNearby(SAMPLES.get(i).pos(), 12)',
 'graph.node(SAMPLES.get(i * 100).pos().asLong())': 'graph.getNodeAt(SAMPLES.get(i * 100).pos())',
 'graph.node(SAMPLES.get(i * 100 + 2000).pos().asLong())': 'graph.getNodeAt(SAMPLES.get(i * 100 + '
                                                           '2000).pos())',
 'graph.findPath(first.getPos(), last.getPos())': 'graph.findPath(first, last)',
 'PathNetwork.TYPE.codec().save(graph, new CompoundTag())': 'graph.serialize(new CompoundTag())',
 'PathNetwork.TYPE.codec().load(loaded, saved)': 'loaded.deserialize(saved)',
 'loaded.node(SAMPLES.get(0).pos().asLong())': 'loaded.getNodeAt(SAMPLES.get(0).pos())'}
for current, historical in calls.items():
    if current not in benchmark:
        raise ValueError(f"Benchmark adapter needs updating: {current}")
    benchmark = benchmark.replace(current, historical)
(output / "src/GraphBenchmark.java").write_text(benchmark, encoding="utf-8")
(output / "revision.txt").write_text(revision + "\n", encoding="utf-8")
print(f"Prepared graph baseline {revision}")
