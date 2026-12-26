from pathlib import Path
import os
import hashlib
import urllib.request

ROOT = Path(__file__).resolve().parents[2]

def mvstore_jar():
    path = ROOT / "build/sparse-terrain/h2-mvstore-2.3.232.jar"
    if not path.exists():
        cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
        candidates = list((cache / "caches/modules-2/files-2.1/com.h2database/h2-mvstore/2.3.232").rglob("h2-mvstore-2.3.232.jar"))
        if candidates:
            path = candidates[0]
        else:
            path.parent.mkdir(exist_ok=True, parents=True)
            urllib.request.urlretrieve("https://repo.maven.apache.org/maven2/com/h2database/h2-mvstore/2.3.232/h2-mvstore-2.3.232.jar", path)
    assert hashlib.sha256(path.read_bytes()).hexdigest() == "2c8225cd73b2394382b9d0016d9278a00291562224a594eef00c00a6ac50bc04"
    return path



def lwjgl_jars(version="3.3.3"):
    import sys
    platform = {"win32": "windows", "linux": "linux", "darwin": "macos"}[sys.platform]
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1/org.lwjgl"
    return [str(next((cache / module / version).rglob(f"{module}-{version}{suffix}.jar")))
            for module in ("lwjgl", "lwjgl-glfw", "lwjgl-opengl") for suffix in ("", "-natives-" + platform)]
