# RaveOS

**A desktop music studio for making electronic music, with a soft spot
for classic rave.**

RaveOS is built for getting ideas down quickly. Start with a blank
project or a template, put together drum patterns and melodies, shape
your instruments, bring in vocals or other recordings, and arrange
everything into a track.

## What you can do

-   Build drum patterns and melodies with a pattern based sequencer.
-   Work with dedicated tracks for Kick, Clap / Snare, Closed Hat, Open
    Hat, Bass, 303 Acid, Rave Stab and Hoover Lead.
-   Choose from styles including Euro rave, Acid techno, Hard trance,
    Breakbeat, Happy hardcore and Classic trance.
-   Shape sounds with built in synth engines, instrument presets and
    custom sample instruments.
-   Edit notes with high resolution timing at 480 PPQ, including chords,
    overlapping notes, triplets, different note lengths and slides.
-   Bring vocals, loops and full recordings into the audio remix
    timeline.
-   Estimate source tempo and work with original speed, time stretching
    or repitching.
-   Arrange audio with waveform editing, trimming, splitting,
    duplicating, repeating, snapping and zoom controls.
-   Save projects, undo and redo edits, loop playback and export
    finished tracks as 24 bit WAV files.
-   Use the built in scripting editor to generate and edit arrangements
    with a sandboxed Java like language.

## Getting started

You will need a full JDK 21 installed. The Gradle wrapper is included in
the repository, so there is no need to install Gradle separately.

### Run from source on Windows

``` powershell
.\gradlew.bat run
```

### Run from source on macOS or Linux

``` bash
./gradlew run
```

## Build and test

Run the test suite with the Gradle wrapper.

### Windows

``` powershell
.\gradlew.bat clean test
```

### macOS or Linux

``` bash
./gradlew clean test
```

## Build the Windows installer

RaveOS can build both a Windows installer and a portable ZIP. Build
these on a Windows x64 machine with a full JDK 21 installation that
includes `jpackage`.

Run this from the project folder.

``` powershell
.\gradlew.bat clean test jpackage
```

The build creates the following output.

-   `build/installer/` contains the Windows setup EXE.
-   `build/portable/` contains a ZIP with the RaveOS launcher,
    application libraries and bundled Java runtime.
-   `build/app-image/RaveOS/` contains the self contained application
    folder.

The installer supports a per user installation and can create Start menu
and desktop shortcuts. The build downloads and verifies the WiX tools
needed to create the installer.

## Working with projects

When you open RaveOS, you will land on the project screen. You can
create a project from scratch or start with one of the built in
templates. Your workspace keeps your projects organised and lets you
reopen, rename or duplicate them.

Inside the studio, set your tempo, key and style, then build up your
tracks. Use the instrument library to manage presets or add your own
samples. When you are ready to bring in vocals or other recordings, open
the Remix timeline and arrange them alongside your patterns.

Save your project as you work, then export a WAV file when you are
ready.

## Scripting

RaveOS includes a small scripting editor for people who want more
control over their arrangements.

Scripts use a `ProjectScript` class with a `run(Song song)` method. The
editor understands a restricted subset of Java like syntax. It does not
compile or run arbitrary Java bytecode, and it blocks access to things
such as the filesystem, network, reflection and unrestricted Java
methods.

The workflow is designed to let you check things before changing a
project. Run Preview works against the last saved version and does not
save anything. If the result looks right, use Apply Changes to commit
it. RaveOS checks that the project has not changed in the meantime and
creates a backup before applying the script.

## Built with

-   Java 21
-   Java Swing
-   FlatLaf for the desktop interface
-   Gradle for building and packaging
-   JAVE for audio decoding and conversion

## Project layout

-   `src/main/java/me/ros/` contains the application source code.
-   `packaging/` contains packaging assets, including the Windows
    application icon.
-   `.github/workflows/windows-package.yml` contains the GitHub Actions
    workflow for building Windows packages.
-   `build.gradle` contains the Gradle build and packaging
    configuration.

## Contributing

RaveOS is being developed in the open. If you run into a bug, have an
idea for a feature or want to contribute, feel free to open an issue or
pull request. For larger changes, opening an issue first is a good way
to discuss the approach.

## License

The original RaveOS source code is licensed under the MIT License.

See [LICENSE](LICENSE) for details.

Third-party dependencies retain their respective licenses.
See THIRD-PARTY-NOTICES.md for details.