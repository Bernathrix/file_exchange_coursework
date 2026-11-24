[CmdletBinding()]
param(
    [ValidateRange(0, 65535)]
    [int] $Port = 8090,
    [string] $Driver,
    [switch] $BuildOnly
)

$ErrorActionPreference = 'Stop'
$driverVersion = '3.41.2.2'
$jarName = "sqlite-jdbc-$driverVersion.jar"

if (-not $Driver) {
    $candidates = @(
        (Join-Path $PSScriptRoot "lib/$jarName"),
        (Join-Path $HOME ".m2/repository/org/xerial/sqlite-jdbc/$driverVersion/$jarName")
    )
    $Driver = $candidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
    if (-not $Driver) {
        $gradleCache = Join-Path $HOME ".gradle/caches/modules-2/files-2.1/org.xerial/sqlite-jdbc/$driverVersion"
        if (Test-Path -LiteralPath $gradleCache -PathType Container) {
            $Driver = Get-ChildItem -LiteralPath $gradleCache -Filter $jarName -Recurse -File |
                Select-Object -First 1 -ExpandProperty FullName
        }
    }
}

if (-not $Driver -or -not (Test-Path -LiteralPath $Driver -PathType Leaf)) {
    throw "SQLite JDBC not found. Use Maven or pass -Driver with the path to $jarName."
}

$driverPath = (Resolve-Path -LiteralPath $Driver).Path
$jdkHome = $env:JAVA_HOME
if (-not $jdkHome) {
    $javaFolder = Join-Path $env:ProgramFiles 'Java'
    if (Test-Path -LiteralPath $javaFolder -PathType Container) {
        $jdkHome = Get-ChildItem -LiteralPath $javaFolder -Filter 'jdk-*' -Directory |
            Where-Object { $_.Name -match '^jdk-(\d+)' -and [int]$Matches[1] -ge 17 } |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
    }
}
$bin = if ($jdkHome) { Join-Path $jdkHome 'bin' }
$javac = if ($bin) { Join-Path $bin 'javac.exe' } else { (Get-Command javac.exe).Source }
$java = if ($bin) { Join-Path $bin 'java.exe' } else { (Get-Command java.exe).Source }
$classes = Join-Path $PSScriptRoot 'target/classes'
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src/main/java') -Filter '*.java' -Recurse -File |
    Select-Object -ExpandProperty FullName)
New-Item -Path $classes -ItemType Directory -Force | Out-Null
& $javac --release 17 -encoding UTF-8 -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw "javac failed with exit code $LASTEXITCODE." }
Copy-Item -Path (Join-Path $PSScriptRoot 'src/main/resources/*') -Destination $classes -Recurse -Force
if ($BuildOnly) { return }

Push-Location -LiteralPath $PSScriptRoot
try {
    & $java '--enable-native-access=ALL-UNNAMED' '-Dfile.encoding=UTF-8' -cp "$classes;$driverPath" ru.coursework.files.App $Port
    if ($LASTEXITCODE -ne 0) { throw "Application stopped with exit code $LASTEXITCODE." }
} finally {
    Pop-Location
}
