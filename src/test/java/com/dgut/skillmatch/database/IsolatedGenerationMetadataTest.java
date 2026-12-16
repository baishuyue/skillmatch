package com.dgut.skillmatch.database;

import com.dgut.skillmatch.database.GenerationWriteStructure.Status;
import com.dgut.skillmatch.database.IsolatedGenerationMetadata.*;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import static com.dgut.skillmatch.database.GenerationWriteStructure.Status.*;
import static com.dgut.skillmatch.database.IsolatedGenerationMetadata.verify;
import static com.dgut.skillmatch.database.SyntheticGenerationViews.*;
import static org.junit.jupiter.api.Assertions.*;

/** Pure JDBC contract tests. The proxies have no database, account, environment or network fallback. */
class IsolatedGenerationMetadataTest {
    private static final UUID SERVER = new UUID(20, 26);
    private static final Session OWNER = new Session(SERVER, 11, "synthetic_owner", SCHEMA, "8.4.13");
    private static final Session READER = new Session(SERVER, 12, "synthetic_observer", SCHEMA, "8.4.13");

    @FunctionalInterface
    private interface Method {
        Object call(String name, Object[] args) throws SQLException;
    }

    private static <T> T stub(Class<T> type, Method handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (object, method, args) -> handler.call(method.getName(), args)));
    }

    private static final class Fixture implements FrozenFixture {
        final SyntheticGenerationViews data = new SyntheticGenerationViews();
        final Connection a = connection(false);
        Connection b = connection(true);
        Session observer = READER;
        Set<Proof> proofs = new HashSet<>(Set.of(Proof.values()));
        Set<String> grants = new HashSet<>(TABLES);
        UnaryOperator<Attestation> after = UnaryOperator.identity();
        String fault = "";
        int preparations, queries, statementsClosed, cursorsClosed, attestations;

        @Override public Connection installer() { return a; }
        @Override public Connection observer() { return b; }
        @Override public Attestation attest(Connection installer, Connection reader) {
            assertSame(a, installer);
            assertSame(b, reader);
            var proof = new Attestation(OWNER, observer, 1, proofs, grants);
            return ++attestations == 1 ? proof : after.apply(proof);
        }

        Connection connection(boolean restricted) {
            return stub(Connection.class, (name, args) -> switch (name) {
                case "isClosed" -> fault.equals("closed");
                case "getWarnings" -> warning("connectionWarning");
                case "prepareStatement" -> {
                    int round = preparations / 6;
                    int view = preparations++ % 6;
                    assertEquals(round == 1, restricted);
                    assertEquals(1, args.length);
                    String filter = view == 5 ? "CONSTRAINT_SCHEMA" : "TABLE_SCHEMA";
                    assertEquals("SELECT " + HEADERS.get(view) + " FROM information_schema." + VIEWS.get(view)
                            + " WHERE CAST(" + filter + " AS BINARY)=CAST(? AS BINARY)"
                            + " AND CAST(TABLE_NAME AS BINARY) IN ('users','students','jobs',"
                            + "'recommendation_runs','match_results','audit_logs')", args[0]);
                    yield statement(round, view);
                }
                default -> throw new AssertionError(name);  // includes close, switch, rollback and arbitrary SQL
            });
        }

        private SQLWarning warning(String key) {
            return fault.equals(key) ? new SQLWarning("fixture-warning") : null;
        }

        PreparedStatement statement(int round, int view) {
            int[] maxField = {65536};
            boolean[] bound = {false};
            return stub(PreparedStatement.class, (name, args) -> switch (name) {
                case "getMaxRows" -> fault.equals("maxRows") || queries > 0 && fault.equals("lateRows") ? 9 : 0;
                case "getLargeMaxRows" -> fault.equals("largeMaxRows") || queries > 0 && fault.equals("lateLarge") ? 9L : 0L;
                case "getMaxFieldSize" -> queries > 0 && fault.equals("lateField") ? 10 : maxField[0];
                case "setMaxFieldSize" -> {
                    if (!fault.equals("fieldLimit")) maxField[0] = (int) args[0];
                    yield null;
                }
                case "getWarnings" -> queries > 0 ? warning("statementWarning") : null;
                case "setString" -> {
                    assertFalse(bound[0]);
                    assertArrayEquals(new Object[]{1, SCHEMA}, args);
                    bound[0] = true;
                    yield null;
                }
                case "executeQuery" -> {
                    assertNull(args);
                    assertTrue(bound[0]);
                    if (fault.equals("query" + ++queries)) throw new SQLException("fixture-error");
                    yield cursor(round, view);
                }
                case "close" -> {
                    statementsClosed++;
                    if (fault.equals("statementClose")) throw new SQLException("fixture-error");
                    yield null;
                }
                default -> throw new AssertionError(name);
            });
        }

        ResultSet cursor(int round, int view) {
            String[] labels = HEADERS.get(view).split(",");
            var metadata = stub(ResultSetMetaData.class, (name, args) -> switch (name) {
                case "getColumnCount" -> labels.length + (fault.equals("size") ? 1 : 0);
                case "getColumnLabel" -> fault.equals("label") ? "OTHER" : labels[(int) args[0] - 1];
                default -> throw new AssertionError(name);
            });
            var rows = new ArrayList<>(data.data.get(view));
            if (round == 1) Collections.reverse(rows);
            if (fault.equals("omit" + round) && view == 1) rows.removeLast();
            if (fault.equals("duplicate" + round) && view == 2) rows.add(rows.getLast());
            if (fault.equals("case" + round) && view == 0) {
                String[] changed = rows.getFirst().clone();
                changed[5] = "dynamic";
                rows.set(0, changed);
            }
            int[] pos = {-1};
            boolean[] wasNull = {false};
            return stub(ResultSet.class, (name, args) -> switch (name) {
                case "getMetaData" -> metadata;
                case "next" -> {
                    if (pos[0] == 2 && fault.equals("stream")) throw new SQLException("fixture-error");
                    yield ++pos[0] < rows.size();
                }
                case "getString" -> {
                    String value = rows.get(pos[0])[(int) args[0] - 1];
                    wasNull[0] = value == null;
                    yield value;
                }
                case "wasNull" -> fault.equals("nullFlag") != wasNull[0];
                case "getWarnings" -> pos[0] == 2 ? warning("rowWarning")
                        : pos[0] == rows.size() ? warning("endWarning") : null;
                case "close" -> {
                    cursorsClosed++;
                    if (fault.equals("cursorClose")) throw new SQLException("fixture-error");
                    yield null;
                }
                default -> throw new AssertionError(name);
            });
        }
    }

    private static void expect(Status expected, Consumer<SyntheticGenerationViews> change) {
        Fixture f = new Fixture();
        change.accept(f.data);
        assertEquals(expected, verify(f));
        assertEquals(18, f.queries);
        assertEquals(18, f.cursorsClosed);
        assertEquals(18, f.statementsClosed);
        assertEquals(2, f.attestations);
    }

    @Test
    void readsExactlySixFixedViewsThreeTimesAndAcceptsReorderedRowsAndRenamedKeys() {
        expect(GENERATION_WRITE_STRUCTURE_MATCH, views -> {
            assertEquals(List.of(6, 72, 35, 22, 19, 8), views.data.stream().map(List::size).toList());
            assertEquals(65, HEADERS.stream().mapToInt(h -> h.split(",").length).sum());
            views.find(1, "jobs", "description")[8] = "4294967295";
        });
    }

    @Test
    void missingAnyProofOrOvergrantNeverOpensAStatement() {
        assertEquals(HOLD_METADATA, verify(null));
        for (Proof proof : Proof.values()) {
            Fixture f = new Fixture();
            f.proofs.remove(proof);
            assertEquals(HOLD_METADATA, verify(f));
            assertEquals(0, f.preparations);
        }
        Fixture f = new Fixture();
        f.grants.add("majors");
        assertEquals(HOLD_METADATA, verify(f));
        assertEquals(0, f.preparations);
        f = new Fixture();
        f.b = f.a;
        assertEquals(HOLD_METADATA, verify(f));
        assertEquals(0, f.preparations);
    }

    @Test
    void differentDatabaseServerVersionOrSameSessionOrIdentityCannotProveIsolation() {
        for (Session observer : List.of(OWNER,
                new Session(SERVER, 11, "reader", SCHEMA, "8.4.13"),
                new Session(SERVER, 12, "SYNTHETIC_OWNER", SCHEMA, "8.4.13"),
                new Session(SERVER, 12, "reader", "other", "8.4.13"),
                new Session(SERVER, 12, "reader", SCHEMA, "8.4.13-extra"),
                new Session(new UUID(1, 2), 12, "reader", SCHEMA, "8.4.13"))) {
            Fixture f = new Fixture();
            f.observer = observer;
            assertEquals(HOLD_METADATA, verify(f));
            assertEquals(0, f.preparations);
        }
    }

    @Test
    void allSevenPermissionNegativesHoldEvenWithIdenticalRows() {
        for (int i = -1; i < TABLES.size(); i++) {
            Fixture f = new Fixture();
            if (i < 0) f.grants.clear();
            else f.grants.remove(TABLES.get(i));
            assertEquals(HOLD_METADATA, verify(f));
            assertEquals(18, f.queries);
        }
    }

    @Test
    void identicalSnapshotsDoNotReplaceContinuousFreezeAndPostflight() {
        Fixture f = new Fixture();
        f.after = p -> new Attestation(OWNER, READER, 2, p.proofs(), p.observerReferences());
        assertEquals(HOLD_METADATA, verify(f));
        assertEquals(18, f.queries);
        f = new Fixture();
        f.after = p -> new Attestation(OWNER, READER, 1, Set.of(), p.observerReferences());
        assertEquals(HOLD_METADATA, verify(f));
        assertEquals(18, f.queries);
    }

    @Test
    void rejectsOmissionsRepetitionsAndChangesEvenInFieldsOutsideTheInterpreter() {
        for (int round = 0; round < 3; round++) {
            for (String fault : List.of("omit", "duplicate", "case")) {
                Fixture f = new Fixture();
                f.fault = fault + round;
                assertEquals(HOLD_METADATA, verify(f));
                assertEquals(18, f.queries);
            }
        }
    }

    @Test
    void driverFailuresAtEverySelectAndMetadataAnomaliesAreClosedAndFailQuietly() {
        for (int query = 1; query <= 18; query++) {
            Fixture f = new Fixture();
            f.fault = "query" + query;
            assertEquals(HOLD_METADATA, verify(f));
            assertEquals(query, f.statementsClosed);
            assertEquals(query - 1, f.cursorsClosed);
        }
        for (String fault : List.of("size", "label", "fieldLimit", "maxRows", "largeMaxRows", "nullFlag",
                "closed", "rowWarning", "endWarning", "statementWarning", "connectionWarning",
                "cursorClose", "statementClose", "stream", "lateRows", "lateLarge", "lateField")) {
            Fixture f = new Fixture();
            f.fault = fault;
            assertEquals(HOLD_METADATA, verify(f), fault);
            assertEquals(f.preparations, f.statementsClosed);
            assertEquals(f.queries, f.cursorsClosed);
        }
        assertFalse(READER.toString().contains(SCHEMA));
        assertFalse(new Row(Map.of("FIELD", "private")).toString().contains("private"));
    }

    @Test
    void allReadersMissingATailEntireGroupOrEqualCountSubstitutionCannotPass() {
        for (int i = 0; i < VIEWS.size(); i++) {
            int view = i;
            expect(HOLD_METADATA, d -> d.data.get(view).removeLast());
            expect(HOLD_METADATA, d -> d.data.get(view).add(d.data.get(view).getFirst()));
            expect(HOLD_METADATA, d -> d.data.get(view).set(1, d.data.get(view).getFirst()));
        }
        expect(HOLD_METADATA, d -> d.data.get(2).removeIf(r -> r[3].equals("history")));
        expect(HOLD_METADATA, d -> d.data.get(2).removeIf(r -> r[3].equals("pair") && r[4].equals("2")));
        expect(HOLD_METADATA, d -> d.find(2, "users", "idx_role")[6] = "real_name");
        expect(HOLD_METADATA, d -> d.find(1, "jobs", "source")[2] = "016");
    }

    @Test
    void inconsistentIndexPartsConstraintsSchemasAndUnsupportedExpressionsFailClosed() {
        expect(HOLD_METADATA, d -> d.find(2, "jobs", "listing")[12] = "NO");
        expect(HOLD_METADATA, d -> d.find(2, "jobs", "listing")[5] = null);
        expect(HOLD_METADATA, d -> d.find(2, "jobs", "listing")[4] = "2");
        expect(HOLD_METADATA, d -> d.find(2, "students", "uq_owner")[2] = "other");
        expect(HOLD_METADATA, d -> d.find(2, "match_results", "pair")[13] = "expression");
        expect(HOLD_METADATA, d -> d.find(2, "users", "idx_role")[3] = "IDX_STATUS");
        expect(HOLD_METADATA, d -> d.find(3, "jobs", "chk_jobs_salary")[5] = null);
        expect(HOLD_METADATA, d -> d.find(3, "students", "uq_no")[4] = "FOREIGN KEY");
        expect(HOLD_METADATA, d -> d.find(4, "students", "uq_no")[6] = "1");
        expect(HOLD_METADATA, d -> d.find(4, "match_results", "pair")[5] = "job_id");
        expect(HOLD_METADATA, d -> d.find(1, "users", "username")[17] = "expression");
    }

    @Test
    void rejectsWrongParentIdentityBoundaryMissingReferenceAndCompositeFk() {
        expect(HOLD_METADATA, d -> d.find(5, "students", "uq_owner")[4] = "uq_login");
        expect(HOLD_METADATA, d -> d.find(5, "jobs", "fk_cat")[4] = "other_parent_key");
        expect(HOLD_METADATA, d -> d.find(5, "jobs", "fk_cat")[3] = "other");
        expect(HOLD_METADATA, d -> d.find(4, "students", "fk_major")[8] = "users");
        expect(HOLD_METADATA, d -> d.find(4, "audit_logs", "fk_actor")[9] = "username");
        expect(HOLD_METADATA, d -> d.find(4, "audit_logs", "fk_actor")[6] = null);
        expect(HOLD_METADATA, d -> d.find(4, "match_results", "fk_batch")[6] = "2");
        expect(HOLD_METADATA, d -> {
            var extra = d.find(4, "match_results", "fk_batch").clone();
            extra[4] = extra[6] = "2";
            extra[5] = "student_id";
            d.data.get(4).add(extra);
        });
    }

    @Test
    void distinguishesSqlNullEmptyAndZeroAndReportsInterpreterFailures() {
        expect(HOLD_COLUMN, d -> d.find(1, "students", "share_with_advisor")[4] = null);
        expect(HOLD_COLUMN, d -> d.find(1, "students", "share_with_advisor")[4] = "1");
        expect(HOLD_COLUMN, d -> d.find(1, "users", "username")[4] = "");
        expect(HOLD_COLUMN, d -> d.find(1, "match_results", "rank_no")[5] = "NO");
        expect(HOLD_COLUMN, d -> d.find(1, "users", "role")[14] = "enum('ADVISOR','STUDENT','ADMIN')");
        expect(HOLD_INDEX_NOT_VISIBLE, d -> d.find(2, "users", "uq_login")[12] = "NO");
        expect(HOLD_INDEX, d -> d.find(2, "users", "uq_login")[8] = "20");
        expect(HOLD_FOREIGN_KEY, d -> d.find(5, "match_results", "fk_batch")[7] = "RESTRICT");
        expect(HOLD_TABLE, d -> d.data.get(0).getFirst()[3] = "MyISAM");
    }

    @Test
    void matchingSnapshotsStillRejectImpossibleColumnKeyOrWidthPairs() {
        expect(HOLD_METADATA, d -> d.find(1, "users", "username")[15] = "");
        expect(HOLD_METADATA, d -> d.find(1, "users", "username")[7] = "9");
        expect(HOLD_METADATA, d -> d.find(1, "users", "username")[8] = "50");
        expect(HOLD_METADATA, d -> d.find(1, "users", "id")[9] = null);
        expect(HOLD_METADATA, d -> d.find(1, "audit_logs", "user_id")[9] = "19");
        expect(HOLD_METADATA, d -> d.find(1, "students", "share_with_advisor")[9] = "1");
        expect(HOLD_METADATA, d -> d.find(1, "match_results", "rank_no")[10] = null);
        expect(HOLD_METADATA, d -> d.find(1, "users", "role")[7] = "2");
        expect(HOLD_METADATA, d -> d.find(1, "match_results", "run_id")[15] = "UNI");
        expect(HOLD_METADATA, d -> d.find(1, "match_results", "match_level")[15] = "MUL");
    }

    @Test
    void recognizesSqlColumnKeyPriorityAndSaneWidthsWithoutMaskingContractDrift() {
        expect(GENERATION_WRITE_STRUCTURE_MATCH, d -> {
            assertEquals("PRI", d.find(1, "jobs", "id")[15]);
            assertEquals("UNI", d.find(1, "students", "user_id")[15]);
            assertEquals("MUL", d.find(1, "match_results", "run_id")[15]); // composite UQ leader
            assertEquals("MUL", d.find(1, "match_results", "job_id")[15]); // separate supporting index
            assertEquals("", d.find(1, "match_results", "rank_no")[15]); // nullable and unindexed
        });
        expect(HOLD_COLUMN, d -> {
            String[] r = d.find(1, "users", "username");
            r[7] = "45";
            r[8] = "180";
            r[14] = "varchar(45)";
        });
        expect(HOLD_COLUMN, d -> {
            String[] r = d.find(1, "users", "role");
            r[7] = "8";
            r[8] = "32";
            r[14] = "enum('STUDENT','ADVISOR','MANAGERS')";
        });
    }

    @Test
    void neverDropsExtraOrReorderedPartsOfThePair() {
        expect(HOLD_INDEX, d -> {
            for (int view : List.of(2, 4)) {
                for (var row : d.data.get(view)) {
                    if ("pair".equals(row[3])) row[4] = row[4].equals("1") ? "2" : "1";
                }
            }
        });
        expect(HOLD_INDEX, d -> {
            for (int view : List.of(2, 4)) {
                var extra = d.find(view, "match_results", "pair").clone();
                extra[4] = "3";
                extra[view == 2 ? 6 : 5] = "student_id";
                d.data.get(view).add(extra);
            }
        });
    }
}
