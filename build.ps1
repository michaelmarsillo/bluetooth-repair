param(
    [string]$JdkHome = $env:JAVA_HOME,
    [string]$OutputDirectory = (Join-Path $PSScriptRoot (Join-Path 'build' (Get-Date -Format 'yyyyMMdd-HHmmss')))
)

$ErrorActionPreference = 'Stop'

if ($JdkHome) {
    $jdkBin = Join-Path $JdkHome 'bin'
} else {
    $jdkBin = Split-Path -Parent (Get-Command jpackage.exe -ErrorAction Stop).Source
}

foreach ($tool in 'javac', 'java', 'jar', 'jpackage') {
    if (-not (Test-Path -LiteralPath (Join-Path $jdkBin "$tool.exe") -PathType Leaf)) {
        throw "Pass -JdkHome with a Windows JDK 17 or later that includes jpackage. Missing $tool.exe."
    }
}

if (Test-Path -LiteralPath $OutputDirectory) {
    throw 'Build output already exists. Choose a new -OutputDirectory.'
}
$build = (New-Item -ItemType Directory -Path $OutputDirectory).FullName
$classes = Join-Path $build 'classes'
$tests = Join-Path $build 'tests'
$inputDir = Join-Path $build 'input'
$image = Join-Path $build 'image'
$temp = Join-Path $build 'temp'
New-Item -ItemType Directory -Path $classes,$tests,$inputDir,$image,$temp | Out-Null

function Invoke-Jdk {
    param([string]$Tool, [string[]]$Arguments)
    & (Join-Path $jdkBin "$Tool.exe") @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Tool failed with exit code $LASTEXITCODE." }
}

$mainSource = Join-Path $PSScriptRoot 'BluetoothRepair.java'
$testSource = Join-Path $PSScriptRoot 'BluetoothRepairTest.java'
$jar = Join-Path $inputDir 'BluetoothRepair.jar'

Invoke-Jdk -Tool javac -Arguments @('--release', '17', '-Xlint:all', '-Werror', '-d', $classes, $mainSource)
Invoke-Jdk -Tool javac -Arguments @('--release', '17', '-Xlint:all', '-Werror', '-cp', $classes, '-d', $tests, $testSource)
Invoke-Jdk -Tool java -Arguments @('-cp', ($classes + [IO.Path]::PathSeparator + $tests), 'BluetoothRepairTest')
Invoke-Jdk -Tool jar -Arguments @('--create', '--file', $jar, '--main-class', 'BluetoothRepair', '-C', $classes, '.')
Invoke-Jdk -Tool jpackage -Arguments @('--type', 'app-image', '--name', 'Repair Bluetooth', '--input', $inputDir,
    '--dest', $image, '--temp', $temp, '--main-jar', 'BluetoothRepair.jar', '--add-modules', 'java.base', '--win-console')

Write-Output (Join-Path $image 'Repair Bluetooth\Repair Bluetooth.exe')
