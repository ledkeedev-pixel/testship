param(
    [Parameter(Mandatory=$true)][string]$PaperDirectory,
    [string]$OutputDirectory = (Join-Path $PSScriptRoot 'build')
)
$ErrorActionPreference = 'Stop'
$paper = (Resolve-Path -LiteralPath $PaperDirectory).Path
$server = Join-Path $paper 'versions/26.4/paper-26.4.jar'
if (!(Test-Path -LiteralPath $server) -or !(Test-Path -LiteralPath (Join-Path $paper 'libraries'))) {
    throw 'Use a Paper 26.4 server directory that has completed its first startup.'
}
$libs = @($server) + @(Get-ChildItem -LiteralPath (Join-Path $paper 'libraries') -Recurse -Filter '*.jar' -File |
    ForEach-Object FullName)
$out = (New-Item -ItemType Directory -Force -Path $OutputDirectory).FullName
$classes = (New-Item -ItemType Directory -Path (Join-Path $out ('classes-' + [guid]::NewGuid().ToString('N')))).FullName
$argFile = Join-Path $out 'javac.args'
$manifest = Join-Path $out 'manifest.mf'
@('--release','25','-encoding','UTF-8','-classpath',('"' + (($libs -join ';').Replace('\','/')) + '"'),
    '-d',('"' + $classes.Replace('\','/') + '"')) + @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src/main/java') -Recurse -Filter '*.java' -File |
    ForEach-Object { '"' + $_.FullName.Replace('\','/') + '"' }) | Set-Content -Encoding utf8 $argFile
& javac "@$argFile"
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }
'Manifest-Version: 1.0','paperweight-mappings-namespace: mojang','' | Set-Content -Encoding ascii $manifest
$jar = Join-Path $out 'AncientShips-0.1.4-paper-26.4.jar'
& jar cfm $jar $manifest -C $classes . -C (Join-Path $PSScriptRoot 'src/main/resources') .
if ($LASTEXITCODE -ne 0) { throw "jar failed ($LASTEXITCODE)" }
Write-Output "Built $jar"

