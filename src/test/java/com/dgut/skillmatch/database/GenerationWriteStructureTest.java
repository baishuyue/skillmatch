package com.dgut.skillmatch.database;

import com.dgut.skillmatch.database.GenerationWriteStructure.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.dgut.skillmatch.database.GenerationWriteStructure.Status.*;
import static com.dgut.skillmatch.database.GenerationWriteStructure.evaluate;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** 仅合成结构，独立于被测规则，不启动应用或数据库。 */
class GenerationWriteStructureTest {
    private static final String DB = "isolated";
    private static final String TEXT = "utf8mb4_0900_ai_ci";
    private static final String LONG = "bigint unsigned";
    private static final Column ID = new Column("id", LONG, "NO", "auto_increment", null, null);

    private static final class Fixture {
        final String name;
        String schema = DB, type = "BASE TABLE", engine = "InnoDB";
        final List<Column> columns = new ArrayList<>(List.of(ID));
        final List<Index> indexes = new ArrayList<>(List.of(unique("PRIMARY", new Part(1, "id", null, null))));
        final List<ForeignKey> keys = new ArrayList<>();

        Fixture(String name, Column... other) {
            this.name = name;
            columns.addAll(List.of(other));
        }

        Table table() {
            return new Table(schema, name, type, engine, columns, indexes, keys);
        }
    }

    private final Fixture users = new Fixture("users",
            new Column("username", "varchar(50)", "NO", "", TEXT, null),
            new Column("role", "enum('STUDENT','ADVISOR','ADMIN')", "NO", "", TEXT, null),
            new Column("status", "enum('ACTIVE','DISABLED')", "NO", "", TEXT, "ACTIVE"));
    private final Fixture students = new Fixture("students", ref("user_id"),
            new Column("share_with_advisor", "tinyint(1)", "NO", "", null, "0"));
    private final Fixture jobs = new Fixture("jobs");
    private final Fixture runs = new Fixture("recommendation_runs", ref("student_id"));
    private final Fixture results = new Fixture("match_results", ref("run_id"), ref("student_id"), ref("job_id"),
            new Column("rank_no", "int", "YES", "", null, null),
            new Column("match_level", "enum('HIGH','GOOD','MEDIUM','LOW')", "NO", "", TEXT, null));
    private final Fixture audit = new Fixture("audit_logs", new Column("user_id", LONG, "YES", "", null, null));
    private final List<Fixture> tables = new ArrayList<>(List.of(users, students, jobs, runs, results, audit));

    GenerationWriteStructureTest() {
        users.indexes.add(unique("renamed_login", part("username")));
        students.indexes.add(unique("renamed_owner", part("user_id")));
        // 排列不保证；依据 SEQ_IN_INDEX，而非读出的行序。
        results.indexes.add(unique("renamed_pair", new Part(2, "job_id", null, null), part("run_id")));
        students.keys.add(fk("owner", "user_id", "users", "NO ACTION"));
        runs.keys.add(fk("profile", "student_id", "students", "RESTRICT"));
        results.keys.add(fk("history", "run_id", "recommendation_runs", "CASCADE"));
        results.keys.add(fk("student", "student_id", "students", "NO ACTION"));
        results.keys.add(fk("position", "job_id", "jobs", "RESTRICT"));
        audit.keys.add(fk("actor", "user_id", "users", "SET NULL"));
    }

    private static Column ref(String name) { return new Column(name, LONG, "NO", "", null, null); }
    private static Part part(String name) { return new Part(1, name, null, null); }
    private static Index unique(String name, Part... parts) {
        return new Index(name, 0, "YES", "BTREE", parts.length, List.of(parts));
    }
    private static ForeignKey fk(String name, String column, String parent, String delete) {
        return new ForeignKey(name, DB, parent, delete, "NO ACTION", 1, List.of(new Link(1, column, 1, "id")));
    }
    private Projection projection() {
        return new Projection(true, true, "8.4.13", DB, tables.stream().map(Fixture::table).toList());
    }
    private void expect(Status status) { assertEquals(status, evaluate(projection())); }

    @Test
    void acceptsRenamedKeysAndAdditionalUnrelatedRelations() {
        expect(GENERATION_WRITE_STRUCTURE_MATCH);
        students.keys.add(fk("major", "major_id", "majors", "SET NULL"));
        jobs.keys.add(fk("category", "category_id", "job_categories", "RESTRICT"));
        jobs.indexes.add(new Index("search", 1, "YES", "FULLTEXT", 2,
                List.of(part("title"), new Part(2, "description", null, null))));
        students.indexes.add(unique("student_number", part("student_no")));
        expect(GENERATION_WRITE_STRUCTURE_MATCH);
    }

    @Test
    void rejectsUnknownSourceVersionAndPartialMetadata() {
        List<Table> rows = projection().tables();
        assertEquals(HOLD_METADATA, evaluate(null));
        assertEquals(HOLD_METADATA, evaluate(new Projection(false, true, "8.4.13", DB, rows)));
        assertEquals(HOLD_METADATA, evaluate(new Projection(true, false, "8.4.13", DB, rows)));
        assertEquals(HOLD_METADATA, evaluate(new Projection(true, true, "8.4.13", DB, null)));
        for (String version : Arrays.asList(null, "", "8.4", "8.4.x", "8.4.13-other", "8.0.38", "9.0.0")) {
            assertEquals(HOLD_METADATA, evaluate(new Projection(true, true, version, DB, rows)));
        }
    }

    @Test
    void requiresExactlyTheSixBaseTablesAndTheSelectedSchema() {
        for (int i = 0; i < tables.size(); i++) {
            Fixture table = tables.remove(i);
            expect(HOLD_TABLE);
            tables.add(i, table);
        }
        jobs.engine = "MyISAM";
        expect(HOLD_TABLE);
        jobs.engine = "InnoDB";
        jobs.type = "VIEW";
        expect(HOLD_TABLE);
        jobs.type = "BASE TABLE";
        jobs.schema = "other";
        expect(HOLD_TABLE);
        jobs.schema = DB;
        tables.add(users);
        expect(HOLD_TABLE);
    }

    @Test
    void everyProjectedColumnIsRequiredAndUnique() {
        for (Fixture table : tables) {
            for (int i = 0; i < table.columns.size(); i++) {
                Column original = table.columns.remove(i);
                expect(HOLD_COLUMN);
                table.columns.add(i, original);
            }
        }
        users.columns.add(ID);
        expect(HOLD_COLUMN);
    }

    @Test
    void rejectsTypeNullabilityExtraCollationEnumAndDefaultDrift() {
        for (Column changed : List.of(
                new Column("id", "bigint", "NO", "auto_increment", null, null),
                new Column("id", LONG, "NO", "", null, null),
                new Column("id", LONG, "NO", "auto_increment INVISIBLE", null, null),
                new Column("id", LONG, "NO", "STORED GENERATED", null, null))) {
            jobs.columns.set(0, changed);
            expect(HOLD_COLUMN);
        }
        jobs.columns.set(0, ID);
        replaceColumn(users, 1, new Column("username", "varchar(50)", "NO", "", "utf8mb4_bin", null));
        replaceColumn(users, 2, new Column("role", "enum('ADMIN','ADVISOR','STUDENT')", "NO", "", TEXT, null));
        replaceColumn(users, 3, new Column("status", "enum('active','DISABLED')", "NO", "", TEXT, "ACTIVE"));
        replaceColumn(students, 2, new Column("share_with_advisor", "tinyint(1)", "NO", "", null, "1"));
        replaceColumn(results, 1, new Column("run_id", "bigint", "NO", "", null, null));
        replaceColumn(results, 4, new Column("rank_no", "int", "NO", "", null, null));
        replaceColumn(results, 5, new Column("match_level", "enum('HIGH','GOOD','LOW')", "NO", "", TEXT, null));
        replaceColumn(audit, 1, ref("user_id"));
        expect(GENERATION_WRITE_STRUCTURE_MATCH);
    }

    private void replaceColumn(Fixture table, int index, Column changed) {
        Column saved = table.columns.set(index, changed);
        expect(HOLD_COLUMN);
        table.columns.set(index, saved);
    }

    @Test
    void requiresAllPrimaryAndIndependentSecondaryKeys() {
        for (Fixture table : tables) {
            for (int i = 0; i < table.indexes.size(); i++) {
                Index saved = table.indexes.remove(i);
                expect(HOLD_INDEX);
                table.indexes.add(i, saved);
            }
        }
        users.indexes.set(0, unique("PRIMARY", part("id"), new Part(2, "username", null, null)));
        expect(HOLD_INDEX);
    }

    @Test
    void rejectsPrefixesExpressionsExtraColumnsAndNonUniqueSubstitutes() {
        for (Index bad : List.of(
                unique("name", new Part(1, "username", 20, null)),
                unique("name", new Part(1, null, null, "lower(username)")),
                unique("name", part("username"), new Part(2, "id", null, null)),
                new Index("name", 1, "YES", "BTREE", 1, List.of(part("username"))))) {
            users.indexes.set(1, bad);
            expect(HOLD_INDEX);
        }
    }

    @Test
    void doesNotMergePartsAcrossKeysOrAcceptReverseOrder() {
        results.indexes.set(1, unique("pair", part("job_id"), new Part(2, "run_id", null, null)));
        expect(HOLD_INDEX);
        results.indexes.set(1, unique("only_run", part("run_id")));
        results.indexes.add(unique("only_job", part("job_id")));
        expect(HOLD_INDEX);
    }

    @Test
    void separatesInvisibleFromAbsentUnique() {
        students.indexes.set(1, new Index("hidden", 0, "NO", "BTREE", 1, List.of(part("user_id"))));
        expect(HOLD_INDEX_NOT_VISIBLE);
        students.indexes.add(unique("visible", part("user_id")));
        expect(GENERATION_WRITE_STRUCTURE_MATCH);
        jobs.indexes.set(0, new Index("PRIMARY", 0, "NO", "BTREE", 1, List.of(part("id"))));
        expect(HOLD_INDEX_NOT_VISIBLE);
    }

    @Test
    void rejectsTruncatedDuplicateOrMalformedIndexParts() {
        for (Index malformed : List.of(
                new Index("x", 0, "YES", "BTREE", 2, List.of(part("username"))),
                new Index("x", null, "YES", "BTREE", 1, List.of(part("username"))),
                new Index("x", 0, null, "BTREE", 1, List.of(part("username"))),
                unique("x", part("username"), part("id")),
                unique("x", new Part(2, "username", null, null)),
                unique("x", new Part(1, null, null, null)),
                unique("x", new Part(1, "username", null, "lower(username)")))) {
            users.indexes.set(1, malformed);
            expect(HOLD_METADATA);
        }
    }

    @Test
    void requiresEveryCoreForeignKeyAndTreatsRestrictAndNoActionAsEquivalent() {
        for (Fixture table : tables) {
            for (int i = 0; i < table.keys.size(); i++) {
                ForeignKey saved = table.keys.remove(i);
                expect(HOLD_FOREIGN_KEY);
                table.keys.add(i, saved);
            }
        }
        runs.keys.set(0, new ForeignKey("changed", DB, "students", "NO ACTION", "RESTRICT", 1,
                List.of(new Link(1, "student_id", 1, "id"))));
        expect(GENERATION_WRITE_STRUCTURE_MATCH);
    }

    @Test
    void rejectsWrongActionsOtherSchemasParentsAndCompositeOrTruncatedLinks() {
        Link owner = new Link(1, "user_id", 1, "id");
        for (ForeignKey bad : List.of(
                fk("x", "user_id", "users", "CASCADE"),
                fk("x", "user_id", "students", "RESTRICT"),
                new ForeignKey("x", DB, "users", "RESTRICT", "SET NULL", 1, List.of(owner)),
                new ForeignKey("x", "other", "users", "RESTRICT", "RESTRICT", 1, List.of(owner)),
                new ForeignKey("x", DB, "users", "RESTRICT", "RESTRICT", 1,
                        List.of(new Link(1, "user_id", 1, "wrong"))),
                new ForeignKey("x", DB, "users", "RESTRICT", "RESTRICT", 2, List.of(owner)),
                new ForeignKey("x", DB, "users", "RESTRICT", "RESTRICT", 2,
                        List.of(owner, new Link(2, "major_id", 2, "id"))))) {
            students.keys.set(0, bad);
            expect(HOLD_FOREIGN_KEY);
        }
        students.keys.set(0, fk("owner", "user_id", "users", "RESTRICT"));
        results.keys.set(0, fk("history", "run_id", "recommendation_runs", "RESTRICT"));
        expect(HOLD_FOREIGN_KEY);
        results.keys.set(0, fk("history", "run_id", "recommendation_runs", "CASCADE"));
        audit.keys.set(0, fk("actor", "user_id", "users", "NO ACTION"));
        expect(HOLD_FOREIGN_KEY);
    }

    @Test
    void refusesCaseVariantOfCoreForeignKeyChildEvenWithCorrectKeyPresent() {
        students.keys.add(new ForeignKey("case_variant", "other", "users", "RESTRICT", "RESTRICT", 1,
                List.of(new Link(1, "USER_ID", 1, "id"))));
        expect(HOLD_FOREIGN_KEY);
    }

    @Test
    void refusesDuplicateTargetOrdinalsEvenInAnUnrelatedCompositeLink() {
        students.keys.add(new ForeignKey("other_relation", DB, "majors", "RESTRICT", "RESTRICT", 2,
                List.of(new Link(1, "major_id", 1, "id"), new Link(2, "student_no", 2, "student_no"))));
        expect(GENERATION_WRITE_STRUCTURE_MATCH);
        students.keys.removeLast();
        students.keys.add(new ForeignKey("other_relation", DB, "majors", "RESTRICT", "RESTRICT", 2,
                List.of(new Link(1, "major_id", 1, "id"), new Link(2, "student_no", 1, "student_no"))));
        expect(HOLD_FOREIGN_KEY);
    }

    @Test
    void holdsMalformedNullRowsWithoutChangingAnEarlierSnapshot() {
        Projection original = projection();
        students.indexes.add(null);
        expect(HOLD_METADATA);
        audit.keys.add(null);
        expect(HOLD_FOREIGN_KEY);
        assertEquals(GENERATION_WRITE_STRUCTURE_MATCH, evaluate(original));
    }
}
