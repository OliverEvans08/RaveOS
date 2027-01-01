# Third-Party Notices

RaveOS uses third-party software libraries and components. These components remain subject to their respective copyright notices and licence terms. Nothing in the RaveOS licence changes the licensing terms of third-party software.

## 1. FlatLaf

- **Version:** 3.6.1
- **Developer:** FormDev Software GmbH
- **Licence:** Apache License 2.0
- **Project:** https://github.com/JFormDesigner/FlatLaf
- **Licence text:** https://www.apache.org/licenses/LICENSE-2.0

FlatLaf is used to provide the application's Swing look and feel.

## 2. JAVE2

- **Version:** 4.2.0
- **Developer:** Andre Schild and contributors
- **Licence:** GNU General Public License v3.0 (GPL-3.0)
- **Project:** https://github.com/a-schild/jave2
- **Licence text:** https://www.gnu.org/licenses/gpl-3.0.html

JAVE2 is used for audio decoding and conversion.

RaveOS uses the following JAVE2 components, depending on the target platform:

- `jave-core`
- `jave-nativebin-win64` (Windows x64)
- `jave-nativebin-linux64` (Linux x64)
- `jave-all-deps` (fallback configuration)

## 3. FFmpeg

- **Bundled version:** 9.0.1 (through JAVE2 4.2.0 native binaries)
- **Project:** https://ffmpeg.org/
- **Licensing information:** https://ffmpeg.org/legal.html

FFmpeg is used by JAVE2 for audio decoding and conversion.

The applicable licence depends on the configuration of the bundled FFmpeg build. Refer to the corresponding upstream build configuration and licence notices.

## 4. Java Runtime

RaveOS uses Java 21.

The standalone application distribution may include a bundled Java runtime. The runtime's own copyright notices and licensing terms remain applicable.

The JDK vendor and runtime distribution should be identified in the release-specific notices.

---

Third-party components are not relicensed under the RaveOS licence. Their respective licences continue to govern their use and redistribution.