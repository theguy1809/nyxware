# Nyxware Payload (Minecraft 1.8.9 Forge)

Memory-only loader for the Nyxware client. `NyxwarePayload.dll` defines every
payload class directly into Forge's `LaunchClassLoader` through JNI and starts
`xyz.nyxware.inject.ClientBootstrap`; no `.jar` is written to disk.

## Layout

| Path | Purpose |
| --- | --- |
| `src/java/xyz/nyxware/inject/` | Bootstrap, native bridge, in-memory asset handler |
| `src/stubs/` | MCP-named compile stubs for Minecraft APIs |
| `native/payload/` | DLL source and generated `nyxware_classes.hpp` |
| `native/injector/` | Standalone `NyxwareInjector.exe` source |
| `tools/` | Jar rebrand, SRG remapper, asset generator, packer, LinkCheck, verification, smoke test |
| `lib/` | Forge/MC SRG jars, ASM, launchwrapper, runtime libraries, client jar |
| `output/` | Final `NyxwareInjector.exe`, `NyxwarePayload.dll`, and loader log |

## Building

Requirements:

* JDK 8 (default `C:\Program Files\Eclipse Adoptium\jdk-8.0.504.1-hotspot`,
  override with `NYXWARE_JDK`)
* MinGW-w64 g++ (default `C:\msys64\ucrt64\bin\g++.exe`, override with
  `NYXWARE_GXX`)
* Python 3 on `PATH`
* Source client jar (default `lib\nyxware-client.jar`, override with
  `NYXWARE_JAR`)

Run from any directory:

```bat
C:\cheat\nyxware-native\build_all.bat
```

The script builds the Java payload, remaps MCP member names to SRG, publicizes
every payload class and event handler, rebrands the client jar into
`xyz.nyxware.*`, regenerates the embedded assets and XOR class table, compiles
the 64-bit DLL and injector, runs LinkCheck, and verifies the PE headers plus
payload contents.

## Usage

1. Start Minecraft 1.8.9 with Forge.
2. Run `output\NyxwareInjector.exe`.

```text
NyxwareInjector.exe                 auto-detect the best Minecraft 1.8.9 process
NyxwareInjector.exe --list          list Java processes with Minecraft scores
NyxwareInjector.exe --pid <pid>     target a specific process
NyxwareInjector.exe --dll <path>    use an alternate payload DLL
```

The injector validates the target architecture, loads the DLL with
`LoadLibraryW`, and reports success. The Java side waits for
`Launch.classLoader`, defines the classes, registers the native bridge, and
calls `ClientBootstrap.init()`.

## Other injectors

`NyxwarePayload.dll` has no exported functions. It starts its work in
`DllMain` when an injector loads it with `LoadLibrary`. Any standard 64-bit
injector that uses `LoadLibrary` (for example `CreateRemoteThread` +
`LoadLibrary`, Xenos, Process Hacker, or Cheat Engine) can load it.

The following must match:

* **Target process:** the 64-bit `javaw.exe` that runs Minecraft 1.8.9 with
  Forge. Do not inject into the launcher or into another Java process.
* **Injector type:** use standard `LoadLibrary` injection. Do not use manual
  mapping or reflective loaders. The DLL unloads itself with
  `FreeLibraryAndExitThread`, which needs a module that was loaded with
  `LoadLibrary`.
* **Timing:** the DLL waits up to 60 seconds for `jvm.dll` and
  `Launch.classLoader`. If you inject too early or into the wrong process, the
  bootstrap fails.
* **Log:** `NyxwarePayload.log` is written next to the DLL file. Check it if
  another injector fails.

## Self-destruct

Hold **Right Shift** and press **End** in game. The handler runs on the client
thread and:

* disables every enabled module,
* unbinds module hotkeys and clears GUI key state,
* closes any open payload screen,
* saves the config (unless storage is memory-only),
* unregisters every payload listener from both Forge buses,
* clears the client's static roots,
* signals the DLL, which unregisters its natives and unloads itself.

`.panic` only disables modules; it does not unload the DLL.

Injecting again after a completed self-destruct is supported: the classes stay
in `LaunchClassLoader`, the new DLL instance reuses them, and `init()` resets
its shutdown latch for a fresh session.

## Config storage

By default the client writes to `%APPDATA%\nyxware\keystrokes`. Add the JVM
argument `-Dnyxware.storage=memory` to keep configuration in memory only, or
`-Dnyxware.storage=minecraft` to use the original `.minecraft/keystrokes` path.

The DLL writes `NyxwarePayload.log` next to itself.

## Verification

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\smoke_test.ps1
```

The smoke test starts a dummy JVM, injects the built DLL, verifies class
definition, in-memory asset serving, native registration, `init()`,
`selfDestruct()`, and clean unload.

## Known limitation

Injection happens after Forge has started, so mixin transformers cannot be
applied at runtime. Mixin implementation classes are not packed; only the three
accessor interfaces used by ordinary client code are retained. Behaviour that
depends on mixin-injected members may therefore be missing. A test against a
real Forge client is still required; only the dummy-JVM smoke test has run in
this environment.
