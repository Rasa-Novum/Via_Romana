# Local development

[Settings](../settings.gradle.kts) declare the [target matrix](../README.md#development-targets). Each target reads `versions/<target>/gradle.properties`. The three library projects share [library-common.gradle.kts](../gradle/library-common.gradle.kts).

## Rosetta 0.2.4

The tracked [Gradle properties](../gradle.properties) default to the remote Rosetta Maven repository. Uncomment the local Rosetta lines (or set `rosetta.maven=local` in the ignored `rosetta-local.properties`) to build against a sibling checkout, and refresh dependencies when reusing a version.

```powershell
& '../../Rosetta_Library/gradlew.bat' -p '../../Rosetta_Library' publishMavenArtifacts --max-workers=2
.\gradlew.bat :1.21.1-fabric:build "-Prosetta.maven=local" --refresh-dependencies
.\gradlew.bat :1.21.1-fabric:runClient
```

| Gradle property | Local override | Purpose |
| --- | --- | --- |
| `rosetta.gradle.path` | `../../Rosetta_Library/rosetta-gradle` | Included plugin build in either Maven mode |
| `rosetta.maven` | `local` | Select `local` or `remote` (default) for dependencies |
| `rosetta.maven.path` | `../../Rosetta_Library/build/maven-repository` | Local artifact directory |

[Repository selection](../gradle/rosetta-repositories.gradle.kts) checks Gradle properties before the ignored `rosetta-local.properties`, then defaults to remote. Missing artifacts fail in the selected repository.

Rosetta Config supplies MidnightLib. Forge resolves the matching API explicitly because its remapper skips transitive dependencies. Put extra Forge development mods in `libs/runtime`.

## Stonecutter and checks

Stonecutter 0.9.7 needs explicit `//? if ... {` and `//?}` scopes around multiline branches. Check legacy and modern targets after changing shared rules.

```powershell
.\gradlew.bat :1.19.2-forge:compileJava :1.21.1-neoforge:compileJava :26.1-fabric:compileJava
.\gradlew.bat :nexus:core:verifyNetwork
.\gradlew.bat :1.21.1-fabric:persistenceRoundtrip --init-script tests/path/persistence-roundtrip.init.gradle.kts
python tests/mapview/run.py --save-benchmark
```

The map benchmark measures synthetic store writes and reopen checks. Verify rendering, input and multiplayer latency in game.
