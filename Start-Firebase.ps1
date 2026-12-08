$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if (-not $env:JAVA_HOME) {
    $studioJava = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'
    if (Test-Path (Join-Path $studioJava 'bin\java.exe')) {
        $env:JAVA_HOME = $studioJava
    }
}
if ($env:JAVA_HOME) { $env:Path = "$env:JAVA_HOME\bin;$env:Path" }

$workspace = Join-Path $PSScriptRoot '..\..\work'
$cachedCli = Join-Path $workspace 'firebase-cli\node_modules\firebase-tools\lib\bin\firebase.js'
$nodeRuntime = Join-Path $workspace 'node-runtime\node.exe'
if (-not (Test-Path $nodeRuntime)) {
    $nodeRuntime = (Get-Command node.exe -ErrorAction SilentlyContinue).Source
}
$state = Join-Path $PSScriptRoot '.firebase-demo-data'
$cache = Join-Path $PSScriptRoot '.firebase-emulators'
$env:FIREBASE_EMULATORS_PATH = (New-Item -ItemType Directory -Force $cache).FullName
$arguments = @('emulators:start', '--project', 'demo-portraitid', '--only', 'auth,database,storage',
    '--export-on-exit', $state)
if (Test-Path (Join-Path $state 'firebase-export-metadata.json')) {
    $arguments += @('--import', $state)
}

$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$adb = Join-Path $sdk 'platform-tools\adb.exe'
if (-not (Test-Path $adb)) { $adb = (Get-Command adb.exe -ErrorAction SilentlyContinue).Source }
$bridge = $null
if ($adb) {
    # The database emulator advertises 127.0.0.1 after the first connection.
    # Forward that address so the same Android client can reconnect later.
    $bridge = Start-Job -ArgumentList $adb -ScriptBlock {
        param($adbPath)
        while ($true) {
            foreach ($line in (& $adbPath devices 2>$null)) {
                if ($line -match '^(emulator-\d+)\s+device\s*$') {
                    $serial = $Matches[1]
                    $forwarded = & $adbPath -s $serial reverse --list 2>$null
                    if (-not ($forwarded -match '\btcp:9000\s+tcp:9000\b')) {
                        & $adbPath -s $serial reverse tcp:9000 tcp:9000 2>$null | Out-Null
                    }
                }
            }
            Start-Sleep -Seconds 4
        }
    }
}

try {
    if ((Test-Path $cachedCli) -and $nodeRuntime) {
        $workspaceCache = Join-Path $workspace 'firebase-cache'
        if (Test-Path $workspaceCache) { $env:FIREBASE_EMULATORS_PATH = (Resolve-Path $workspaceCache).Path }
        & $nodeRuntime $cachedCli @arguments
    } elseif (Get-Command firebase.cmd -ErrorAction SilentlyContinue) {
        firebase.cmd @arguments
    } elseif (Get-Command npx.cmd -ErrorAction SilentlyContinue) {
        npx.cmd --yes firebase-tools@14.27.0 @arguments
    } else {
        throw 'Install Node.js LTS or Firebase CLI, then launch this script again.'
    }
    $exitCode = $LASTEXITCODE
} finally {
    if ($bridge) { Remove-Job -Job $bridge -Force }
}
exit $exitCode
