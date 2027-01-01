package me.ros;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class ProjectStore {

    static final String FILE = "project.ros";

    private final Workspace workspace;

    final List<String> warnings = new ArrayList<>();

    record Entry(
        Path dir,
        String name,
        int bpm,
        int tracks,
        long modified
    ) {
        @Override
        public String toString() {
            return name
            + "    /    "
            + bpm
            + " BPM    /    "
            + tracks
            + " tracks";
        }
    }

    ProjectStore(Workspace workspace) {
        this.workspace = workspace;
    }

    // =====================================================
    // PROJECT DISCOVERY
    // =====================================================

    List<Entry> list() throws IOException {
        warnings.clear();

        List<Entry> result = new ArrayList<>();

        try (var dirs = Files.list(workspace.projects)) {

            for (Path dir : dirs.toList()) {

                if (!Files.isDirectory(
                    dir,
                    NOFOLLOW_LINKS
                    )) {
                    continue;
                }

                Path f = dir.resolve(FILE);

                if (!Files.exists(f, NOFOLLOW_LINKS)) {
                    f = dir.resolve("song.ros");
                }

                if (!Files.exists(f, NOFOLLOW_LINKS)) {
                    continue;
                }

                try {
                    Project p = readDirectory(dir);

                    result.add(
                        new Entry(
                        dir,
                        p.name,
                        p.bpm,
                        p.tracks.size(),
                        Files.getLastModifiedTime(
                        f,
                        NOFOLLOW_LINKS
                        ).toMillis()
                        )
                    );
                } catch (IOException | RuntimeException ex) {

                    warnings.add(
                        dir + " — " + ex.getMessage()
                    );
                }
            }
        }

        result.sort(
            Comparator.comparingLong(Entry::modified)
            .reversed()
            .thenComparing(Entry::name)
        );

        return result;
    }

    // =====================================================
    // UNIFIED LOADING
    // =====================================================

    static Project readDirectory(
        Path dir
    ) throws IOException {

        Path file = dir.resolve(FILE);

        if (Files.exists(file, NOFOLLOW_LINKS)) {
            return readFile(file);
        }

        return Project.legacy(dir);
    }

    static Project readFile(
        Path file
    ) throws IOException {

        if (!Files.isRegularFile(
            file,
            NOFOLLOW_LINKS
            )) {

            throw new IOException(
                "Invalid project file: " + file
            );
        }

        Project p = Project.load(file);

        Path base = file.toAbsolutePath()
        .normalize()
        .getParent();

        for (Project.Track t : p.tracks) {

            if (t.sample.isBlank()) {
                t.sample = "";
                continue;
            }

            Path path = Path.of(t.sample);

            if (!path.isAbsolute()) {
                path = base.resolve(path).normalize();
            }

            t.sample = path.toString();
        }

        for (AudioTrack t : p.audioTracks) t.regions.replaceAll(r -> r.asset(base.resolve(r.asset()).normalize().toString()));
        return p;
    }

    // =====================================================
    // AUTOMATIC LEGACY MIGRATION
    // =====================================================

    Project open(Path dir) throws IOException {
        Project p = readDirectory(dir);

        if (!Files.exists(
            dir.resolve(FILE),
            NOFOLLOW_LINKS
            )) {

            save(dir, p);
        }

        return p;
    }

    // =====================================================
    // CREATE / DUPLICATE
    // =====================================================

    Path create(Project p) throws IOException {
        return create(p, null);
    }

    Path create(
        Project p,
        Path source
    ) throws IOException {

        Path dir = Files.createDirectory(
            workspace.projects.resolve(
            UUID.randomUUID().toString()
            )
        );

        try {
            copyScripts(source, dir);

            save(dir, p);

            return dir;
        } catch (IOException | RuntimeException e) {

            try (var paths = Files.walk(dir)) {

                for (Path path : paths.sorted(
                    Comparator.reverseOrder()
                    ).toList()) {

                    Files.deleteIfExists(path);
                }
            } catch (IOException cleanup) {

                e.addSuppressed(cleanup);
            }

            throw e;
        }
    }

    private static void copyScripts(
        Path source,
        Path target
    ) throws IOException {

        if (source == null) {
            return;
        }

        Path scripts = source.resolve("Scripts");

        if (!Files.isDirectory(
            scripts,
            NOFOLLOW_LINKS
            )) {
            return;
        }

        Path dest = Files.createDirectory(
            target.resolve("Scripts")
        );

        try (var files = Files.list(scripts)) {

            for (Path f : files.toList()) {

                if (Files.isRegularFile(
                    f,
                    NOFOLLOW_LINKS
                    )) {

                    Files.copy(
                        f,
                        dest.resolve(f.getFileName())
                    );
                }
            }
        }
    }

    // =====================================================
    // PORTABLE PROJECT SAVING
    // =====================================================

    void save(
        Path dir,
        Project p
    ) throws IOException {

        p.validate();

        Path base = dir.toAbsolutePath().normalize();

        if (!Files.isDirectory(
            base,
            NOFOLLOW_LINKS
            )) {

            throw new IOException(
                "Invalid project directory"
            );
        }

        Path target = base.resolve(FILE);

        Path samples = base.resolve("Samples");

        if (
            Files.isSymbolicLink(target)
            || Files.isSymbolicLink(samples)
        ) {

            throw new IOException(
                "Unexpected symbolic link"
            );
        }

        Files.createDirectories(samples);

        Project disk = p.copy();

        Map<Path, Path> assets = new HashMap<>();

        List<Path> created = new ArrayList<>();

        try {

            for (Project.Track t : disk.tracks) {

                if (t.sample.isBlank()) {
                    t.sample = "";
                    continue;
                }

                Path source = Path.of(t.sample)
                .toAbsolutePath()
                .normalize();

                if (!Files.isRegularFile(source)) {

                    throw new IOException(
                        "Missing audio source: " + source
                    );
                }

                Path asset = assets.get(source);

                if (asset == null) {

                    if (
                        samples.equals(source.getParent())
                        && !Files.isSymbolicLink(source)
                    ) {

                        asset = source;
                    } else {

                        String name = source.getFileName()
                        .toString();

                        int dot = name.lastIndexOf('.');

                        String ext = dot >= 0

                        ? name.substring(dot)
                        .toLowerCase(Locale.ROOT)

                        : ".audio";

                        if (!ext.matches(
                            "[.][a-z0-9]{1,8}"
                            )) {
                            ext = ".audio";
                        }

                        asset = samples.resolve(
                            UUID.randomUUID() + ext
                        );

                        created.add(asset);

                        Files.copy(
                            source,
                            asset
                        );
                    }

                    assets.put(
                        source,
                        asset
                    );
                }

                t.sample = base.relativize(asset)
                .toString()
                .replace(
                    java.io.File.separatorChar,
                    '/'
                );
            }

            for (AudioTrack t : disk.audioTracks) for (int i = 0; i < t.regions.size(); i++) {
                var r = t.regions.get(i);
                Path source = Path.of(r.asset()).toAbsolutePath().normalize();
                if ((long) r.offset() + r.frames() > AudioAsset.inspect(source)) throw new IOException("Invalid audio region");
                Path asset = assets.get(source);
                if (asset == null) {
                    if (samples.equals(source.getParent()) && !Files.isSymbolicLink(source)) asset = source;
                    else {
                        asset = samples.resolve("backing-" + UUID.randomUUID() + ".wav");
                        created.add(asset);
                        Files.copy(source, asset);
                    }
                    assets.put(source, asset);
                }
                t.regions.set(i, r.asset(base.relativize(asset).toString().replace(java.io.File.separatorChar, '/')));
            }

            // The project model performs its existing
            // temporary-file and atomic-replacement save.

            disk.save(target);
        } catch (IOException | RuntimeException e) {

            for (Path path : created) {

                try {
                    Files.deleteIfExists(path);
                } catch (IOException cleanup) {

                    e.addSuppressed(cleanup);
                }
            }

            throw e;
        }

        // Update the active project to reference its own
        // managed assets only after saving succeeds.

        AudioTrack.copyInto(disk.audioTracks, p.audioTracks, path -> base.resolve(path).normalize().toString());
        for (int i = 0; i < p.tracks.size(); i++) {

            String sample =
            disk.tracks.get(i).sample;

            p.tracks.get(i).sample = sample.isEmpty()

            ? ""

            : base.resolve(sample)
            .normalize()
            .toString();
        }
    }

    // =====================================================
    // ARCHIVE
    // =====================================================

    void archive(Path dir) throws IOException {

        Files.move(
            dir,
            workspace.archive.resolve(
            UUID.randomUUID().toString()
            )
        );
    }
}
