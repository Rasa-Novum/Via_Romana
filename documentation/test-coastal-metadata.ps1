$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$testBuild = Join-Path $repo 'build/coastal-tests'
New-Item -ItemType Directory -Force $testBuild | Out-Null
$init = Join-Path $testBuild 'test.init.gradle'
@'
gradle.projectsEvaluated {
    def target = gradle.rootProject.project(':1.21.1-fabric')
    target.tasks.register('compileCoastalTests', JavaCompile) {
        dependsOn target.tasks.named('classes')
        source = gradle.rootProject.fileTree('tests/map') { include '*.java' }
        classpath = target.sourceSets.main.runtimeClasspath
        destinationDirectory = gradle.rootProject.layout.buildDirectory.dir('coastal-tests/classes')
        javaCompiler = target.javaToolchains.compilerFor { languageVersion = JavaLanguageVersion.of(21) }
    }
    target.tasks.register('coastalTests', JavaExec) {
        dependsOn target.tasks.named('compileCoastalTests')
        classpath = target.sourceSets.main.runtimeClasspath + gradle.rootProject.files(gradle.rootProject.layout.buildDirectory.dir('coastal-tests/classes'))
        workingDir = gradle.rootProject.layout.buildDirectory.dir('coastal-tests').get().asFile
        mainClass = 'CoastalMetadataTest'
        javaLauncher = target.javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
    }
}
'@ | Set-Content -LiteralPath $init
Push-Location $repo
try {
    & ./gradlew.bat -I $init :1.21.1-fabric:coastalTests --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Coastal metadata tests failed' }
} finally { Pop-Location }
