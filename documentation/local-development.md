# Local development

Build [all targets](../README.md#supported-versions) with `./gradlew build` or verify one JAR with `./gradlew :1.20.1-forge:verifyReleaseJar`. Verify release JARs in Axon Production mode.

## Rosetta

The [mod](../build.mod.gradle.kts) and [libraries](../artifacts/build.library.gradle.kts) load plugins from `../../Rosetta_Library/rosetta-gradle` (override with `rosetta.gradle.path`). [Runtime dependencies](../gradle.properties) default to remote Maven.

For local artifacts, set `rosetta.maven=local` in the ignored `rosetta-local.properties`. Gradle properties take precedence.

```powershell
& '../../Rosetta_Library/gradlew.bat' -p '../../Rosetta_Library' publishMavenArtifacts
.\gradlew.bat :1.21.1-fabric:runClient
```

Use `rosetta.maven.path` for a custom repository and `--refresh-dependencies` when reusing a version.

## Profiling a map opening

Enable debug logging for sign-to-frame timings. For per-pass timings, set `-Dcartography.profile=true` or create `map_frame_audit.flag` in the game directory before launch.
