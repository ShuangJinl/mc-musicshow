$ErrorActionPreference = "Stop"
$vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
if (-not (Test-Path $vswhere)) {
	throw "vswhere.exe not found; install Visual Studio 2022 with C++ tools."
}
$vsPath = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (-not $vsPath) {
	throw "Visual Studio C++ x64 tools not found."
}
$vcvars = Join-Path $vsPath "VC\Auxiliary\Build\vcvars64.bat"
if (-not (Test-Path $vcvars)) {
	throw "vcvars64.bat not found at $vcvars"
}

$outDir = Join-Path $PSScriptRoot "out"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$src = Join-Path $PSScriptRoot "smtc_bridge.cpp"
$dll = Join-Path $outDir "smtc_bridge.dll"
$obj = Join-Path $outDir "smtc_bridge.obj"
$kitIncludeRoot = "C:\Program Files (x86)\Windows Kits\10\Include"
$kitVer = Get-ChildItem $kitIncludeRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $kitVer) {
	throw "Windows SDK Include folder not found."
}
$cppwinrt = Join-Path $kitVer.FullName "cppwinrt"

$clCmd = "cl /nologo /O2 /LD /EHsc /std:c++17 /utf-8 /DWIN32 /D_WINDOWS /I`"$cppwinrt`" `"$src`" /Fo`"$obj`" /link WindowsApp.lib runtimeobject.lib ole32.lib /OUT:`"$dll`""
cmd.exe /c "`"$vcvars`" && $clCmd"
if ($LASTEXITCODE -ne 0) {
	throw "cl.exe failed with exit code $LASTEXITCODE"
}
Write-Host "Wrote $dll"
