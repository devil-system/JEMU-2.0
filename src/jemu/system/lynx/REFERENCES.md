# Lynx implementation references

The Java implementation uses JEMU's existing Z80, 6845, audio and WD controller
framework. It executes original system ROMs; no BASIC replacement or ROM tape
loader patch is installed.

Hardware and media-format cross-checks:

- MAME `src/mame/camputers/camplynx.cpp` (Robbbert, BSD-3-Clause):
  https://github.com/mamedev/mame/blob/master/src/mame/camputers/camplynx.cpp
- MAME `src/lib/formats/camplynx_cas.cpp` (Robbbert, Nigel Barnes, BSD-3-Clause):
  https://github.com/mamedev/mame/blob/master/src/lib/formats/camplynx_cas.cpp
- MAME `src/lib/formats/camplynx_dsk.cpp` (Robbbert, BSD-3-Clause).
- Lynx schematics/manuals and cassette/disk preservation:
  https://github.com/ukscone/Camputers-Lynx
- ROM images from the MiSTer preservation repository, SHA1 checked against MAME:
  https://github.com/MiSTer-devel/Lynx48_MiSTer/tree/master/roms/src
- Jynx hardware notes were consulted for the physical 48K user-RAM reflections,
  cassette/CRTC control and ROM TAPE speed variables:
  https://github.com/jonathan-markland/Jynx
  No Jynx implementation code is included in JEMU's production classes/JAR.

ROMs/software retain their original copyrights. Reference downloads are under
`references/lynx`; only the new Java classes and ROM resources enter the JAR.

## BSD reference attribution

MAME Lynx hardware/format work: copyright Robbbert and Nigel Barnes.
Redistribution and use in source and binary forms, with or without modification,
are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.
2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.
3. Neither the name of the copyright holder nor the names of its contributors
   may be used to endorse or promote products derived from this software without
   specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR
ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
(INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON
ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
