@echo off
setlocal EnableExtensions EnableDelayedExpansion
cd /d "%~dp0"
title Nyxware Payload Build

set "ROOT=%CD%"
set "BUILD=%ROOT%\build"
set "OUT=%ROOT%\output"

if not defined NYXWARE_JDK set "NYXWARE_JDK=C:\Program Files\Eclipse Adoptium\jdk-8.0.504.1-hotspot"
if not exist "%NYXWARE_JDK%\bin\javac.exe" goto :no_jdk

if not defined NYXWARE_GXX set "NYXWARE_GXX=C:\msys64\ucrt64\bin\g++.exe"
if not exist "%NYXWARE_GXX%" set "NYXWARE_GXX="
if not defined NYXWARE_GXX for /f "delims=" %%G in ('where g++ 2^>nul') do if not defined NYXWARE_GXX set "NYXWARE_GXX=%%G"
if not defined NYXWARE_GXX goto :no_gxx

if not defined NYXWARE_JAR set "NYXWARE_JAR=%ROOT%\lib\nyxware-client.jar"
if not exist "%NYXWARE_JAR%" goto :no_jar

python --version >nul 2>nul
if errorlevel 1 goto :no_python

for %%G in ("%NYXWARE_GXX%") do set "GXX_DIR=%%~dpG"
set "PATH=%GXX_DIR%;%PATH%"

set "ASM_CP=%ROOT%\lib\asm-9.7.1.jar;%ROOT%\lib\asm-tree-9.7.1.jar;%ROOT%\lib\asm-commons-9.7.1.jar"
set "JAVA_CP=%BUILD%\stubs;%ROOT%\lib\forge-srg.jar;%ROOT%\lib\mc-srg.jar;%ROOT%\lib\guava-17.0.jar;%ROOT%\lib\gson-2.2.4.jar;%ROOT%\lib\runtime\lwjgl-2.9.4-nightly-20150209.jar"

echo ============================================================
echo  Nyxware memory payload build
echo  JDK : %NYXWARE_JDK%
echo  G++ : %NYXWARE_GXX%
echo  JAR : %NYXWARE_JAR%
echo ============================================================
echo.

if not exist "%OUT%" mkdir "%OUT%"
if not exist "%BUILD%" mkdir "%BUILD%"

echo [1/11] Compiling MCP-named bootstrap stubs
if exist "%BUILD%\stubs" rmdir /s /q "%BUILD%\stubs"
mkdir "%BUILD%\stubs"
"%NYXWARE_JDK%\bin\javac.exe" -source 8 -target 8 -encoding UTF-8 -cp "%ROOT%\lib\guava-17.0.jar" -d "%BUILD%\stubs" ^
  "%ROOT%\src\stubs\net\minecraft\client\Minecraft.java" ^
  "%ROOT%\src\stubs\net\minecraft\client\gui\GuiScreen.java" ^
  "%ROOT%\src\stubs\net\minecraft\client\entity\EntityPlayerSP.java" ^
  "%ROOT%\src\stubs\net\minecraft\client\multiplayer\WorldClient.java"
if errorlevel 1 goto :failed

echo [2/11] Compiling build tools
if exist "%BUILD%\tools" rmdir /s /q "%BUILD%\tools"
mkdir "%BUILD%\tools"
"%NYXWARE_JDK%\bin\javac.exe" -cp "%ASM_CP%;%ROOT%\lib\gson-2.2.4.jar" -d "%BUILD%\tools" ^
  "%ROOT%\tools\RemapToSrg.java" ^
  "%ROOT%\tools\LinkCheck.java" ^
  "%ROOT%\tools\MakeForgeOverlay.java" ^
  "%ROOT%\tools\RebrandJar.java" ^
  "%ROOT%\tools\PatchClient.java" ^
  "%ROOT%\tools\ModuleCheck.java"
if errorlevel 1 goto :failed

echo [3/11] Rebranding the client jar and publicizing listeners
"%NYXWARE_JDK%\bin\java.exe" -cp "%BUILD%\tools;%ASM_CP%" RebrandJar "%NYXWARE_JAR%" "%BUILD%\nyxware-raw.jar"
if errorlevel 1 goto :failed
python "%ROOT%\tools\fix_listener_access.py" "%BUILD%\nyxware-raw.jar" "%BUILD%\nyxware-client.jar"
if errorlevel 1 goto :failed
python "%ROOT%\tools\patch_modules_json.py" "%BUILD%\nyxware-client.jar"
if errorlevel 1 goto :failed
"%NYXWARE_JDK%\bin\java.exe" -cp "%BUILD%\tools;%ASM_CP%" MakeForgeOverlay "%BUILD%\forge-overlay.jar"
if errorlevel 1 goto :failed

echo [4/11] Generating in-memory assets from the rebranded jar
python "%ROOT%\tools\gen_assets.py" "%BUILD%\nyxware-client.jar" "%BUILD%\gen-src\xyz\nyxware\inject\MemoryAssets.java"
if errorlevel 1 goto :failed

echo [5/11] Compiling ClientBootstrap and native bridge
if exist "%BUILD%\classes" rmdir /s /q "%BUILD%\classes"
mkdir "%BUILD%\classes"
"%NYXWARE_JDK%\bin\javac.exe" -source 8 -target 8 -encoding UTF-8 -cp "%JAVA_CP%" -d "%BUILD%\classes" ^
  "%ROOT%\src\java\xyz\nyxware\inject\ClientBootstrap.java" ^
  "%ROOT%\src\java\xyz\nyxware\inject\MemoryResources.java" ^
  "%ROOT%\src\java\xyz\nyxware\inject\NativeBridge.java" ^
  "%BUILD%\gen-src\xyz\nyxware\inject\MemoryAssets.java"
if errorlevel 1 goto :failed

echo [6/11] Remapping MCP member names to SRG
if exist "%BUILD%\classes-srg" rmdir /s /q "%BUILD%\classes-srg"
"%NYXWARE_JDK%\bin\java.exe" -cp "%BUILD%\tools;%ASM_CP%" RemapToSrg "%BUILD%\classes" "%BUILD%\classes-srg" "%ROOT%\lib\mc-srg.jar" "%ROOT%\lib\methods.csv" "%ROOT%\lib\fields.csv"
if errorlevel 1 goto :failed

echo [7/11] Compiling payload module replacements
if exist "%BUILD%\payload-classes" rmdir /s /q "%BUILD%\payload-classes"
mkdir "%BUILD%\payload-classes"
"%NYXWARE_JDK%\bin\javac.exe" -source 8 -target 8 -encoding UTF-8 -cp "%BUILD%\nyxware-client.jar;%ROOT%\lib\forge-srg.jar;%ROOT%\lib\mc-srg.jar;%ROOT%\lib\runtime\authlib-1.5.21.jar;%ROOT%\lib\runtime\lwjgl-2.9.4-nightly-20150209.jar" -d "%BUILD%\payload-classes" ^
  "%ROOT%\src\payload\xyz\nyxware\client\Clutch.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\TickDriver.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\Legit.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\Compat.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\BlockData.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\BlockPathSearchStrategy.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\ClutchLadderPlanner.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\ClutchPlacementPathUtils.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\ClutchPlacementSearchStrategy.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\ClutchSearchPlanner.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\ClutchSim.java" ^
  "%ROOT%\src\payload\xyz\nyxware\client\clutch\PlacementTarget.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\combat\KnockbackDelayModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\combat\AutoBlockModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\combat\KillAuraModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\network\BacktrackModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\network\BlinkModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\network\FakeLagModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\player\AntiVoidModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\movement\FallbackMovementInput.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\movement\Jump45Module.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\movement\SprintModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\other\ChatBypassModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\other\NameHiderModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\player\AutoToolModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\player\ClutchModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\render\FullbrightModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\player\ScaffoldModule.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\player\RiseTellyScaffold.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\player\RiseScaffoldSearch.java" ^
  "%ROOT%\src\payload\xyz\nyxware\module\player\RiseRotationMath.java"
if errorlevel 1 goto :failed
python "%ROOT%\tools\overlay_classes.py" "%BUILD%\nyxware-client.jar" "%BUILD%\nyxware-patched.jar" "%BUILD%\payload-classes" "xyz/nyxware/client/Clutch$Face.class" "xyz/nyxware/module/network/FakeLagModule$1.class"
if errorlevel 1 goto :failed
python "%ROOT%\tools\patch_modules_json.py" "%BUILD%\nyxware-patched.jar"
if errorlevel 1 goto :failed
"%NYXWARE_JDK%\bin\java.exe" -cp "%BUILD%\tools;%ASM_CP%" PatchClient "%BUILD%\nyxware-patched.jar"
if errorlevel 1 goto :failed
echo [7/11] Packing payload classes
python "%ROOT%\tools\pack_payload.py" "%BUILD%\nyxware-patched.jar" "%BUILD%\classes-srg" "%ROOT%\native\payload\nyxware_classes.hpp"
if errorlevel 1 goto :failed

echo [8/11] Compiling 64-bit NyxwarePayload.dll
"%NYXWARE_GXX%" -std=c++17 -O2 -m64 -shared -static -static-libgcc -static-libstdc++ -Wall -Wextra ^
  -I"%NYXWARE_JDK%\include" -I"%NYXWARE_JDK%\include\win32" ^
  -o "%OUT%\NyxwarePayload.dll" "%ROOT%\native\payload\nyxware_payload.cpp" -luser32
if errorlevel 1 goto :failed

echo [9/11] Compiling 64-bit NyxwareInjector.exe
"%NYXWARE_GXX%" -std=c++17 -O2 -m64 -municode -static -static-libgcc -static-libstdc++ -Wall -Wextra ^
  -o "%OUT%\NyxwareInjector.exe" "%ROOT%\native\injector\nyxware_injector.cpp" ^
  -luser32 -lgdi32 -lgdiplus -ldwmapi -lshell32 -lole32 -luuid
if errorlevel 1 goto :failed

echo [10/11] Running structural link check
set "LC_CP=%ROOT%\lib\mc-srg.jar;%ROOT%\lib\forge-srg.jar;%ROOT%\lib\launchwrapper-1.12.jar;%NYXWARE_JDK%\jre\lib\rt.jar;%NYXWARE_JDK%\jre\lib\jce.jar;%NYXWARE_JDK%\jre\lib\jsse.jar"
for %%J in ("%ROOT%\lib\runtime\*.jar") do set "LC_CP=!LC_CP!;%%~fJ"
set "LC_CP=!LC_CP!;%BUILD%\forge-overlay.jar"
"%NYXWARE_JDK%\bin\java.exe" -cp "%BUILD%\tools;%ASM_CP%" LinkCheck "%BUILD%\nyxware-patched.jar" "%BUILD%\classes-srg" "!LC_CP!"
if errorlevel 1 goto :failed

echo [10b/12] Checking module settings against modules.json
"%NYXWARE_JDK%\bin\java.exe" -cp "%BUILD%\tools;%ASM_CP%;%ROOT%\lib\gson-2.2.4.jar" ModuleCheck "%BUILD%\nyxware-patched.jar"
if errorlevel 1 goto :failed

echo [11/11] Verifying PE architecture and embedded payload
python "%ROOT%\tools\verify_build.py" --dll "%OUT%\NyxwarePayload.dll" --exe "%OUT%\NyxwareInjector.exe" --manifest "%ROOT%\native\payload\nyxware_classes.hpp.txt" --brand nyxware
if errorlevel 1 goto :failed

echo [12/12] Checking for old brand tokens
python "%ROOT%\tools\check_brand.py" "%ROOT%"
if errorlevel 1 goto :failed

if /i "%~1"=="--smoke" (
  echo.
  echo [extra] Running JVM smoke test
  powershell -NoProfile -ExecutionPolicy Bypass -File "%ROOT%\tools\smoke_test.ps1"
  if errorlevel 1 goto :failed
)

echo.
echo [OK] Build completed successfully.
echo      %OUT%\NyxwarePayload.dll
echo      %OUT%\NyxwareInjector.exe
echo.
echo Run "NyxwareInjector.exe" with Minecraft 1.8.9 open.
exit /b 0

:failed
echo.
echo [FAILED] A build step returned an error. See the messages above.
exit /b 1

:no_jdk
echo [ERROR] JDK 8 was not found.
echo         Set NYXWARE_JDK to a JDK 8 home directory and run again.
exit /b 1

:no_gxx
echo [ERROR] MinGW-w64 g++ was not found.
echo         Install MSYS2/MinGW-w64 or set NYXWARE_GXX to g++.exe.
exit /b 1

:no_jar
echo [ERROR] The client jar was not found: "%NYXWARE_JAR%"
echo         Copy the client jar to lib\nyxware-client.jar or set NYXWARE_JAR.
exit /b 1

:no_python
echo [ERROR] Python 3 was not found on PATH.
echo         Install Python 3 (used for asset and payload generation).
exit /b 1
