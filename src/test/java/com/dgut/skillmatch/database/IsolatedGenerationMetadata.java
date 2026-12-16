package com.dgut.skillmatch.database;

import com.dgut.skillmatch.database.GenerationWriteStructure.Projection;
import com.dgut.skillmatch.database.GenerationWriteStructure.Status;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.dgut.skillmatch.database.GenerationWriteStructure.Status.HOLD_METADATA;

/**
 * Test fixture only. No connection creation, role switching, user-supplied SQL or business rows.
 * The trusted instance owner must pin both sessions and hold an uninterrupted exclusive lease
 * over the disposable server, sessions, DDL and grants; equality at two instants cannot establish that.
 * Attestations must come from that owner, never the inspected account or application.
 */
final class IsolatedGenerationMetadata {
    private IsolatedGenerationMetadata() {}

    interface FrozenFixture {
        Connection installer() throws SQLException;
        Connection observer() throws SQLException;

        // Out-of-band fixture evidence for these exact borrowed sessions, before and after A/B/A'.
        // Bind both to the same randomly generated ASCII database even for a no-default-DB login.
        Attestation attest(Connection installer, Connection observer) throws SQLException;
    }

    enum Proof {
        DISPOSABLE_EMPTY_SERVER, PINNED_PID_AND_UUID, STOCK_DDL_MANIFEST,
        UNINTERRUPTED_DDL_AND_GRANT_FREEZE, BOTH_SESSIONS_TLS_VERIFY_IDENTITY,
        BOTH_AUTHENTICATED_PRINCIPALS, NO_ROLES_NO_RECONNECT_NO_SELECT_LIMIT,
        INSTALLER_ONLY_CREATE_INDEX_REFERENCES, OBSERVER_ONLY_LISTED_TABLE_REFERENCES
    }

    record Session(UUID server, long sessionId, String principal, String schema, String version) {
        @Override public String toString() { return "Session[redacted]"; }
    }

    record Attestation(Session installer, Session observer, long leaseEpoch,
                       Set<Proof> proofs, Set<String> observerReferences) {
        Attestation {
            proofs = Set.copyOf(proofs);
            observerReferences = Set.copyOf(observerReferences);
        }

        @Override public String toString() { return "Attestation[redacted]"; }

        private boolean trusted() {
            return proofs.equals(Set.of(Proof.values())) && leaseEpoch > 0
                    && TABLES.containsAll(observerReferences)
                    && installer.server != null && !installer.server.equals(new UUID(0, 0))
                    && installer.server.equals(observer.server)
                    && installer.sessionId > 0 && observer.sessionId > 0 && installer.sessionId != observer.sessionId
                    && !installer.principal.isBlank() && !observer.principal.isBlank()
                    && !installer.principal.equalsIgnoreCase(observer.principal)
                    && installer.schema.matches("[A-Za-z][A-Za-z0-9_]{0,63}") && installer.schema.equals(observer.schema)
                    && installer.version.matches("8[.]4[.](0|[1-9][0-9]{0,3})") && installer.version.equals(observer.version);
        }
    }

    private static final Set<String> TABLES = Set.of("users", "students", "jobs",
            "recommendation_runs", "match_results", "audit_logs");

    static Status verify(FrozenFixture fixture) {
        try {
            Connection a = fixture.installer();
            Connection b = fixture.observer();
            require(a != b && !a.isClosed() && !b.isClosed());
            Attestation before = fixture.attest(a, b);
            require(before.trusted());
            String schema = before.installer.schema;
            var first = capture(a, schema);
            var observed = capture(b, schema);
            var last = capture(a, schema);
            Attestation after = fixture.attest(a, b);
            require(after.trusted() && before.equals(after) && !a.isClosed() && !b.isClosed());
            require(a.getWarnings() == null && b.getWarnings() == null);
            boolean complete = before.observerReferences.equals(TABLES)
                    && first.equals(observed) && first.equals(last);
            require(complete);
            var tables = GenerationFixtureManifest.checkedTables(observed, schema);
            return GenerationWriteStructure.evaluate(new Projection(before.trusted(), complete,
                    before.installer.version, schema, tables));
        } catch (SQLException | RuntimeException ignored) {
            // Never relay raw driver errors, warnings, values, accounts or fixture details.
            return HOLD_METADATA;
        }
    }

    enum View {
        TABLES("TABLE_NAME,TABLE_SCHEMA,TABLE_TYPE,ENGINE,TABLE_COLLATION,ROW_FORMAT,CREATE_OPTIONS"),
        COLUMNS("TABLE_NAME,TABLE_SCHEMA,ORDINAL_POSITION,COLUMN_NAME,COLUMN_DEFAULT,IS_NULLABLE,DATA_TYPE,"
                + "CHARACTER_MAXIMUM_LENGTH,CHARACTER_OCTET_LENGTH,NUMERIC_PRECISION,NUMERIC_SCALE,DATETIME_PRECISION,"
                + "CHARACTER_SET_NAME,COLLATION_NAME,COLUMN_TYPE,COLUMN_KEY,EXTRA,GENERATION_EXPRESSION,SRS_ID"),
        STATISTICS("TABLE_NAME,TABLE_SCHEMA,INDEX_SCHEMA,INDEX_NAME,SEQ_IN_INDEX,NON_UNIQUE,COLUMN_NAME,"
                + "COLLATION,SUB_PART,PACKED,NULLABLE,INDEX_TYPE,IS_VISIBLE,EXPRESSION"),
        TABLE_CONSTRAINTS("TABLE_NAME,TABLE_SCHEMA,CONSTRAINT_SCHEMA,CONSTRAINT_NAME,CONSTRAINT_TYPE,ENFORCED"),
        KEY_COLUMN_USAGE("TABLE_NAME,TABLE_SCHEMA,CONSTRAINT_SCHEMA,CONSTRAINT_NAME,ORDINAL_POSITION,COLUMN_NAME,"
                + "POSITION_IN_UNIQUE_CONSTRAINT,REFERENCED_TABLE_SCHEMA,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME"),
        REFERENTIAL_CONSTRAINTS("TABLE_NAME,CONSTRAINT_SCHEMA,CONSTRAINT_NAME,UNIQUE_CONSTRAINT_SCHEMA,"
                + "UNIQUE_CONSTRAINT_NAME,MATCH_OPTION,UPDATE_RULE,DELETE_RULE,REFERENCED_TABLE_NAME");

        private final List<String> labels;
        private final String sql;

        View(String columns) {
            labels = Arrays.asList(columns.split(","));
            sql = "SELECT " + columns + " FROM information_schema." + name()
                    + " WHERE CAST(" + labels.get(1) + " AS BINARY)=CAST(? AS BINARY)"
                    + " AND CAST(TABLE_NAME AS BINARY) IN "
                    + "('users','students','jobs','recommendation_runs','match_results','audit_logs')";
        }
    }

    record Row(Map<String, String> fields) {
        Row {
            // Map.copyOf would reject SQL NULL. Keep a private defensive copy instead.
            fields = Collections.unmodifiableMap(new HashMap<>(fields));
        }

        String get(String key) {
            require(fields.containsKey(key));
            return fields.get(key);
        }

        int positive(String key) {
            String value = get(key);
            require(value != null && value.matches("[1-9][0-9]{0,9}"));
            return Integer.parseInt(value);
        }

        @Override public String toString() { return "Row[redacted]"; }
    }

    // Equality includes every field and multiplicity; the server need not return a stable row order.
    private static Map<View, Map<Row, Integer>> capture(Connection connection, String schema) throws SQLException {
        var result = new EnumMap<View, Map<Row, Integer>>(View.class);
        for (View view : View.values()) {
            require(connection.getWarnings() == null);
            var counts = new HashMap<Row, Integer>();
            try (var statement = connection.prepareStatement(view.sql)) {
                // Connector/J 9.1 initially uses maxAllowedPacket. Only touch this fresh statement.
                statement.setMaxFieldSize(0);
                statement.setString(1, schema);
                require(statement.getMaxFieldSize() == 0 && statement.getMaxRows() == 0
                        && statement.getLargeMaxRows() == 0 && statement.getWarnings() == null);
                try (var rows = statement.executeQuery()) {
                    var labels = rows.getMetaData();
                    int size = view.labels.size();
                    require(labels.getColumnCount() == size);
                    for (int i = 0; i < size; i++) {
                        require(view.labels.get(i).equals(labels.getColumnLabel(i + 1)));
                    }
                    require(rows.getWarnings() == null);
                    int seen = 0;
                    while (rows.next()) {
                        require(++seen <= 128);  // largest fixture view: 72 rows; never accept a truncated prefix
                        var values = new HashMap<String, String>();
                        for (int i = 0; i < size; i++) {
                            String value = rows.getString(i + 1);
                            require(rows.wasNull() == (value == null));
                            values.put(view.labels.get(i), value);
                        }
                        // ResultSet.next() clears the previous row's warning chain.
                        require(rows.getWarnings() == null);
                        counts.merge(new Row(values), 1, Integer::sum);
                    }
                    require(rows.getWarnings() == null && statement.getWarnings() == null);
                }
                require(statement.getMaxFieldSize() == 0 && statement.getMaxRows() == 0
                        && statement.getLargeMaxRows() == 0 && statement.getWarnings() == null);
            }
            require(connection.getWarnings() == null);
            result.put(view, Map.copyOf(counts));
        }
        return Map.copyOf(result);
    }

    static void require(boolean condition) {
        if (!condition) throw new IllegalStateException();
    }
}
