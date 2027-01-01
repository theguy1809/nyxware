$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$jdk = $env:NYXWARE_JDK
if (-not $jdk) {
    $jdk = 'C:\Program Files\Eclipse Adoptium\jdk-8.0.504.1-hotspot'
}
$java = Join-Path $jdk 'bin\java.exe'
$javac = Join-Path $jdk 'bin\javac.exe'
$injector = Join-Path $root 'output\NyxwareInjector.exe'
$dll = Join-Path $root 'output\NyxwarePayload.dll'
$log = Join-Path $root 'output\NyxwarePayload.log'
$smoke = Join-Path $root 'build\smoke'
$classes = Join-Path $smoke 'classes'
$game = Join-Path $smoke 'game'
$stdout = Join-Path $smoke 'stdout.txt'
$stderr = Join-Path $smoke 'stderr.txt'
$manifest = Join-Path $root 'native\payload\nyxware_classes.hpp.txt'

foreach ($required in @($java, $javac, $injector, $dll, $manifest)) {
    if (-not (Test-Path $required)) {
        Write-Host "[-] Missing build output: $required"
        exit 1
    }
}

if (Test-Path $classes) {
    Remove-Item -Recurse -Force $classes
}
New-Item -ItemType Directory -Force $classes | Out-Null
New-Item -ItemType Directory -Force $game | Out-Null
Remove-Item -Force $stdout, $stderr, $log -ErrorAction SilentlyContinue

Write-Host '[*] Compiling JVM smoke harness'
& $javac -source 8 -target 8 -cp (Join-Path $root 'lib\launchwrapper-1.12.jar') `
    -d $classes (Join-Path $root 'tools\smoke\net\minecraft\launchwrapper\Launch.java')
if ($LASTEXITCODE -ne 0) {
    Write-Host '[-] Smoke harness compilation failed'
    exit 1
}

$classpath = @(
    $classes,
    (Join-Path $root 'lib\mc-srg.jar'),
    (Join-Path $root 'lib\forge-srg.jar'),
    (Join-Path $root 'lib\launchwrapper-1.12.jar'),
    (Join-Path $root 'lib\gson-2.2.4.jar'),
    (Join-Path $root 'lib\guava-17.0.jar'),
    (Join-Path $root 'lib\runtime\*')
) -join ';'

Write-Host '[*] Starting test JVM'
$process = Start-Process -FilePath $java -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput $stdout -RedirectStandardError $stderr `
    -ArgumentList @('-cp', $classpath, 'net.minecraft.launchwrapper.Launch',
        '--version', '1.8.9', '--gameDir', $game)

$ready = $false
for ($attempt = 0; $attempt -lt 120; $attempt++) {
    Start-Sleep -Milliseconds 250
    if ($process.HasExited) {
        break
    }
    if (Test-Path $stdout) {
        $text = Get-Content $stdout -Raw -ErrorAction SilentlyContinue
        if ($text -match 'classLoader=') {
            $ready = $true
            break
        }
    }
}
if (-not $ready) {
    Write-Host '[-] Test JVM did not become ready'
    if (-not $process.HasExited) {
        Stop-Process -Id $process.Id -Force
    }
    Get-Content $stdout -ErrorAction SilentlyContinue
    Get-Content $stderr -ErrorAction SilentlyContinue
    exit 1
}

Write-Host "[*] Injecting into smoke JVM PID $($process.Id)"
& $injector --pid $process.Id --dll $dll --no-gui
$injectExit = $LASTEXITCODE
if ($injectExit -ne 0) {
    Write-Host "[-] Injector exited with code $injectExit"
    if (-not $process.HasExited) {
        Stop-Process -Id $process.Id -Force
    }
    exit 1
}

if (-not $process.WaitForExit(40000)) {
    Write-Host '[-] Test JVM did not exit after self-destruct'
    Stop-Process -Id $process.Id -Force
    Get-Content $stdout -ErrorAction SilentlyContinue
    Get-Content $stderr -ErrorAction SilentlyContinue
    Get-Content $log -ErrorAction SilentlyContinue
    exit 1
}

$stdoutText = Get-Content $stdout -Raw -ErrorAction SilentlyContinue
$stderrText = Get-Content $stderr -Raw -ErrorAction SilentlyContinue
$logText = Get-Content $log -Raw -ErrorAction SilentlyContinue
$payloadCount = @(Get-Content $manifest | Where-Object { $_.Trim() }).Count

$checks = @(
    @{ Name = 'payload defined in LaunchClassLoader'; Text = $stdoutText; Pattern = 'payload defined: xyz\.nyxware\.inject\.ClientBootstrap' },
    @{ Name = 'in-memory assets installed'; Text = $stdoutText; Pattern = 'in-memory resource handler installed \((\d+) assets\)' },
    @{ Name = 'asset served from memory'; Text = $stdoutText; Pattern = 'asset modules\.json bytes=[1-9][0-9]+' },
    @{ Name = 'native class table readable'; Text = $stdoutText; Pattern = 'payloadClassNames=[1-9][0-9]+' },
    @{ Name = 'native class bytes readable'; Text = $stdoutText; Pattern = 'payloadClassBytes=[1-9][0-9]+' },
    @{ Name = 'mixin config visible to game loader'; Text = $stdoutText; Pattern = 'mixinClassAccess=.*clickgui\.mixins\.json' },
    @{ Name = 'mixin class bytes prepared'; Text = $stdoutText; Pattern = 'mixin class bytes prepared: [1-9][0-9]*' },
    @{ Name = 'mixin runtime booted and transformed EntityPlayerSP'; Text = $stdoutText; Pattern = 'mixinEntityPlayerSP=true' },
    @{ Name = 'client self-mixin applied to Hooks'; Text = $stdoutText; Pattern = 'hooksMixed=true' },
    @{ Name = 'client self-mixin applied to KillAuraModule'; Text = $stdoutText; Pattern = 'killAuraMixed=true' },
    @{ Name = 'selfDestruct returned'; Text = $stdoutText; Pattern = 'selfDestruct returned' },
    @{ Name = "all $payloadCount payload classes retained"; Text = $logText; Pattern = "payload ready: $payloadCount classes \([1-9][0-9]* bootstrap defined, [1-9][0-9]* deferred for Mixin transform\)" },
    @{ Name = 'native methods registered'; Text = $logText; Pattern = 'NativeBridge\.signalUnload/isLoaded/payloadClassBytes/payloadClassNames registered' },
    @{ Name = 'bootstrap init called'; Text = $logText; Pattern = 'ClientBootstrap\.init\(\) returned; payload is active' },
    @{ Name = 'self-destruct signalled'; Text = $logText; Pattern = 'self-destruct signalled from Java' },
    @{ Name = 'DLL unloaded cleanly'; Text = $logText; Pattern = 'worker exiting \(0\); unloading NyxwarePayload\.dll' }
)

$failed = @()
foreach ($check in $checks) {
    if ($check.Text -match $check.Pattern) {
        Write-Host "[+] $($check.Name)"
    } else {
        Write-Host "[-] $($check.Name)"
        $failed += $check.Name
    }
}

if ($failed.Count -ne 0) {
    Write-Host ''
    Write-Host '--- smoke stdout ---'
    Write-Host $stdoutText
    Write-Host '--- smoke stderr ---'
    Write-Host $stderrText
    Write-Host '--- DLL log ---'
    Write-Host $logText
    Write-Host '[-] Smoke test failed'
    exit 1
}

Write-Host '[+] JVM smoke test passed: memory definition, init, self-destruct and unload.'
exit 0
