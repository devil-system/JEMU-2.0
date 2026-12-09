# JEMU Neo Geo Pocket native core

Upstream: https://github.com/Tixul/Ngpcraft_emulator
Pinned commit: d7c662e802028a93a646f44a547ece64ef79efe4
License: MIT, included at vendor/LICENSE and in JEMU.jar.

The upstream C++17 core and clean-room HLE BIOS are vendored unchanged.
bridge.cpp is JEMU's JNI adapter. No Python, Qt, external emulator process,
SNK BIOS, or installed C++ runtime is needed to run it. The Windows build
uses the static Microsoft C++ runtime. Calls are made per frame, rather than
per emulated instruction. Debugger single-step uses a one-instruction call.

Build with 64-bit Java 8 JDK, CMake and Visual Studio 2022 C++ Build Tools:

    $env:JAVA_HOME = 'C:/Program Files/Eclipse Foundation/jdk-8.0.302.8-hotspot'
    cmake -S native/ngp -B build/ngp/native -G 'Visual Studio 17 2022' -A x64
    cmake --build build/ngp/native --config Release

Copy build/ngp/native/Release/jemu_ngp.dll into the JAR resource path
jemu/system/ngp/native/windows-x86_64/jemu_ngp.dll. The Java loader extracts
that resource and loads its absolute path; no java.library.path option is needed.

The initial distributed binary targets Windows x86-64. The bridge/CMake files
can be built elsewhere, but the Java resource loader needs matching platform
resources before other operating systems/architectures are supported.

HLE firmware sources and upstream documentation are under vendor/hle_bios.
