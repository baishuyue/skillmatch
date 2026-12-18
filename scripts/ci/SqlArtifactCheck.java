import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipFile;

/** Read-only check of application SQL bytes. Does not load classes from the candidate JAR. */
class SqlArtifactCheck {
    private static final Set<String> REQUIRED = Set.of(
            "schema.sql", "seed.sql", "application_events.sql", "job_alerts.sql",
            "resume_analyses.sql", "graph_tables.sql", "recommendation-policy.sql",
            "action-journal-v1.sql", "intake-v1.sql", "intake-review-v1.sql",
            "intake-snapshot-v1.sql", "source-index-v1.sql");
    private static final int MAX_SQL_BYTES = 1024 * 1024;

    private static void require(boolean ok, String code) throws Rejected {
        if (!ok) throw new Rejected(code);
    }
    private static class Rejected extends Exception {
        Rejected(String code) { super(code); }
    }

    static void check(Path source, Path artifact) throws Rejected, IOException {
        require(Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS), "SOURCE");
        Set<String> names = new HashSet<>();
        try (var paths = Files.newDirectoryStream(source)) {
            for (var p : paths) {
                require(Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS), "SOURCE");
                names.add(p.getFileName().toString());
            }
        }
        require(names.equals(REQUIRED), "SOURCE_INVENTORY");
        require(Files.isRegularFile(artifact, LinkOption.NOFOLLOW_LINKS), "ARTIFACT");
        Set<String> seen = new HashSet<>();
        try (var jar = new ZipFile(artifact.toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var e = entries.nextElement();
                var name = e.getName();
                // A multi-release JAR must not replace SQL behind the base inventory.
                require(!name.matches("META-INF/versions/[0-9]+/sql/.+"), "VERSIONED_SQL");
                if (name.equals("sql/") || !name.startsWith("sql/")) continue;
                var shortName = name.substring(4);
                require(!e.isDirectory() && REQUIRED.contains(shortName), "UNEXPECTED_SQL");
                require(seen.add(shortName), "DUPLICATE_SQL");
                var file = source.resolve(shortName);
                long len = Files.size(file);
                require(len > 0 && len <= MAX_SQL_BYTES && e.getSize() == len, "SQL_CONTENT");
                try (var in = jar.getInputStream(e); var ref = Files.newInputStream(file)) {
                    var bytes = in.readNBytes((int)len + 1);
                    var expected = ref.readNBytes((int)len + 1);
                    require(bytes.length == len && Arrays.equals(bytes, expected), "SQL_CONTENT");
                }
            }
        }
        require(seen.equals(REQUIRED), "MISSING_SQL");
    }

    public static void main(String[] args) {
        String error;
        try {
            require(args.length == 2, "ARGUMENTS");
            check(Path.of(args[0]), Path.of(args[1]));
            System.out.println("SQL_ARTIFACT_PASS files=" + REQUIRED.size());
            return;
        } catch (Rejected ex) {
            error = ex.getMessage();
        } catch (IOException | IllegalArgumentException ex) {
            error = "UNREADABLE";
        }
        System.err.println("SQL_ARTIFACT_HOLD " + error);
        System.exit(1);
    }
}
