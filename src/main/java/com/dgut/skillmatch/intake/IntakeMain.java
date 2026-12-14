package com.dgut.skillmatch.intake;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Offline preview by default. Only an operator-installed, explicitly enabled daily job can fetch. */
public final class IntakeMain {
    public static void main(String[] args) {
        int code = run(args, System.getenv());
        if (code != 0) System.exit(code);
    }

    static int run(String[] args, Map<String, String> env) {
        try {
            if (args.length == 5 && "--preview".equals(args[0])) {
                var board = new IntakeAdapter.Board(IntakeAdapter.Provider.valueOf(args[1]), args[2], args[3]);
                var snapshot = IntakeAdapter.parse(board, file(args[4], IntakeAdapter.MAX_BYTES), Instant.now());
                print(IntakeWorker.Receipt.from(board.key(), "PREVIEW_ONLY", null, snapshot));
                return 0;
            }
            if (args.length != 2 || !"--sync".equals(args[0]) || !"YES".equals(env.get("SKILLMATCH_INTAKE_ENABLED"))) {
                System.err.println("Use --preview PROVIDER BOARD EMPLOYER SNAPSHOT.json; daily sync is disabled by default.");
                return 2;
            }
            var grants = grants(file(args[1], 32_768));
            String db = env.getOrDefault("SKILLMATCH_INTAKE_DB_NAME", "");
            String port = env.getOrDefault("SKILLMATCH_INTAKE_DB_PORT", "3307");
            String password = env.getOrDefault("SKILLMATCH_INTAKE_DB_PASSWORD", "");
            if (!db.matches("skillmatch_(?:intake|test)[a-z0-9_]{0,20}") || password.isBlank()
                    || !port.matches("[1-9][0-9]{3,4}") || Integer.parseInt(port) < 1024
                    || Integer.parseInt(port) > 65535) throw new IllegalArgumentException("DB");
            String url = "jdbc:mysql://127.0.0.1:" + port + "/" + db
                    + "?sslMode=REQUIRED&connectionTimeZone=UTC&characterEncoding=UTF-8&connectTimeout=3000&socketTimeout=8000";
            int code = 0;
            for (var grant : grants) {
                try (var connection = DriverManager.getConnection(url, "skillmatch_intake", password)) {
                    var receipt = IntakeWorker.sync(connection, grant, IntakeFeed::official);
                    print(receipt);
                    if (!Set.of("READY", "ALREADY_ATTEMPTED").contains(receipt.status())) code = 1;
                } catch (SQLException e) {
                    print(IntakeWorker.Receipt.from(grant.board().key(), "FAILED_DB", null, null));
                    code = 1;
                }
            }
            return code;
        } catch (RuntimeException | IOException e) {
            // Do not report raw untrusted JSON, database URLs, paths or access credentials.
            System.err.println("Invalid intake command, authorization manifest or incomplete snapshot; no fallback source.");
            return 2;
        }
    }

    static List<IntakeWorker.Grant> grants(byte[] bytes) throws IOException {
        var rows = IntakeAdapter.JSON.readTree(bytes);
        if (!rows.isArray() || rows.isEmpty() || rows.size() > 10) throw new IllegalArgumentException("SIZE");
        var grants = new ArrayList<IntakeWorker.Grant>();
        var sources = new HashSet<String>();
        for (var row : rows) {
            if (!row.isObject() || row.size() != 5) throw new IllegalArgumentException("SHAPE");
            for (String key : List.of("provider", "board", "employer", "approvalRef", "approvedThrough")) {
                if (!row.path(key).isTextual()) throw new IllegalArgumentException("TYPE");
            }
            var board = new IntakeAdapter.Board(IntakeAdapter.Provider.valueOf(row.get("provider").textValue()),
                    row.get("board").textValue(), row.get("employer").textValue());
            var until = LocalDate.parse(row.get("approvedThrough").textValue());
            if (!sources.add(board.key()) || until.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(90))) {
                throw new IllegalArgumentException("AUTHORIZATION");
            }
            grants.add(new IntakeWorker.Grant(board, row.get("approvalRef").textValue(), until));
        }
        return List.copyOf(grants);
    }

    private static byte[] file(String name, int max) throws IOException {
        Path path = Path.of(name);
        if (!Files.isRegularFile(path) || Files.isSymbolicLink(path)) throw new IOException("FILE");
        try (var stream = Files.newInputStream(path)) {
            byte[] bytes = stream.readNBytes(max + 1);
            if (bytes.length > max) throw new IOException("LIMIT");
            return bytes;
        }
    }

    private static void print(IntakeWorker.Receipt receipt) throws IOException {
        System.out.println(IntakeAdapter.JSON.writeValueAsString(receipt));
    }

    private IntakeMain() { }
}
