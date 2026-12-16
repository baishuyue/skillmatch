package com.dgut.skillmatch.database;

import com.dgut.skillmatch.database.GenerationWriteStructure.*;
import com.dgut.skillmatch.database.IsolatedGenerationMetadata.Row;
import com.dgut.skillmatch.database.IsolatedGenerationMetadata.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static com.dgut.skillmatch.database.IsolatedGenerationMetadata.View.*;
import static com.dgut.skillmatch.database.IsolatedGenerationMetadata.require;

/**
 * Independent completeness manifest for db/schema.sql (Git blob db5a134d).
 * This is not a general DDL parser. Only the six fixture tables and their single-column
 * references are supported. The two out-of-scope primary keys are fixture facts, not reads.
 */
final class GenerationFixtureManifest {
    private GenerationFixtureManifest() {}

    private record Key(String kind, List<String> columns) {}
    private record Shape(List<String> columns, Set<Key> keys, Map<String, String> parents, Set<String> checks) {}

    private static Key key(String kind, String... columns) {
        return new Key(kind, List.of(columns));
    }

    private static Key btree(String... columns) { return key("BTREE", columns); }
    private static Key unique(String... columns) { return key("UNIQUE", columns); }
    private static final Key PRIMARY = key("PRIMARY KEY", "id");

    // Include implicit child indexes (category_id and job_id), not their server-assigned names.
    private static final Map<String, Shape> DDL = Map.of(
            "users", new Shape(List.of("id", "username", "password_hash", "role", "real_name", "phone",
                    "email", "status", "created_at", "updated_at"),
                    Set.of(PRIMARY, unique("username"), btree("role"), btree("status")), Map.of(), Set.of()),
            "students", new Shape(List.of("id", "user_id", "student_no", "name", "major_id", "grade",
                    "education_level", "graduation_year", "bio", "share_with_advisor", "created_at", "updated_at"),
                    Set.of(PRIMARY, unique("user_id"), unique("student_no"), btree("major_id"),
                            btree("graduation_year"), btree("share_with_advisor")),
                    Map.of("user_id", "users", "major_id", "majors"), Set.of("chk_students_share")),
            "jobs", new Shape(List.of("id", "title", "category_id", "company_name", "city", "salary_min",
                    "salary_max", "education_requirement", "graduation_year_min", "graduation_year_max",
                    "description", "responsibilities", "employment_type", "work_mode", "status", "source",
                    "published_at", "created_at", "updated_at"),
                    Set.of(PRIMARY, btree("status", "category_id"), btree("city"), btree("published_at"),
                            key("FULLTEXT", "title", "description"), btree("category_id")),
                    Map.of("category_id", "job_categories"), Set.of("chk_jobs_salary")),
            "recommendation_runs", new Shape(List.of("id", "student_id", "algorithm_version", "profile_hash",
                    "candidate_count", "top_n", "created_at"),
                    Set.of(PRIMARY, btree("student_id", "created_at")), Map.of("student_id", "students"), Set.of()),
            "match_results", new Shape(List.of("id", "run_id", "student_id", "job_id", "rank_no", "total_score",
                    "skill_score", "preference_score", "background_score", "experience_score", "potential_score",
                    "confidence", "match_level", "strengths", "gaps", "explanation", "created_at"),
                    Set.of(PRIMARY, unique("run_id", "job_id"), btree("run_id", "total_score"),
                            btree("student_id", "created_at"), btree("job_id")),
                    Map.of("run_id", "recommendation_runs", "student_id", "students", "job_id", "jobs"),
                    Set.of("chk_mr_total", "chk_mr_confidence")),
            "audit_logs", new Shape(List.of("id", "user_id", "action", "entity_type", "entity_id", "detail", "created_at"),
                    Set.of(PRIMARY, btree("user_id", "created_at"), btree("entity_type", "entity_id"), btree("created_at")),
                    Map.of("user_id", "users"), Set.of()));

    // id is included for all six tables; these are the other twelve generation-write columns.
    private static final Map<String, Set<String>> WRITE_COLUMNS = Map.of(
            "users", Set.of("username", "role", "status"),
            "students", Set.of("user_id", "share_with_advisor"),
            "jobs", Set.of(),
            "recommendation_runs", Set.of("student_id"),
            "match_results", Set.of("run_id", "student_id", "job_id", "rank_no", "match_level"),
            "audit_logs", Set.of("user_id"));

    static List<Table> checkedTables(Map<View, Map<Row, Integer>> snapshot, String schema) {
        var tables = new HashMap<String, State>();
        for (var entry : DDL.entrySet()) {
            tables.put(entry.getKey(), new State(schema, entry.getKey(), entry.getValue()));
        }
        for (View view : View.values()) {
            for (var entry : snapshot.get(view).entrySet()) {
                require(entry.getValue() == 1);
                Row row = entry.getKey();
                State owner = tables.get(row.get("TABLE_NAME"));
                require(owner != null);
                require(schema.equals(row.get(view == REFERENTIAL_CONSTRAINTS ? "CONSTRAINT_SCHEMA" : "TABLE_SCHEMA")));
                if (view == TABLE_CONSTRAINTS || view == KEY_COLUMN_USAGE) {
                    require(schema.equals(row.get("CONSTRAINT_SCHEMA")));
                }
                owner.rows.computeIfAbsent(view, ignored -> new ArrayList<>()).add(row);
            }
        }
        // First certify every PK/UQ against its own TC, KCU and STATISTICS, then resolve FKs.
        for (State state : tables.values()) state.readLocalKeys();
        var result = new ArrayList<Table>();
        var foreignNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (State state : tables.values()) result.add(state.resolve(tables, foreignNames));
        return List.copyOf(result);
    }

    private static String identifier(String name) {
        require(name != null && name.matches("[a-zA-Z0-9_]{1,64}"));
        return name;
    }

    private static List<Row> ordered(List<Row> input, String ordinal) {
        var ordered = new Row[input.size()];
        for (Row row : input) {
            int slot = row.positive(ordinal) - 1;
            require(slot < ordered.length && ordered[slot] == null);
            ordered[slot] = row;
        }
        return List.of(ordered);
    }

    private static Column column(Row row) {
        String type = row.get("COLUMN_TYPE");
        require(type != null && !type.isBlank() && type.split("[ (]", 2)[0].equals(row.get("DATA_TYPE")));
        require("".equals(row.get("GENERATION_EXPRESSION")) && row.get("SRS_ID") == null);
        require(Set.of("PRI", "UNI", "MUL", "").contains(row.get("COLUMN_KEY")));
        require("id".equals(row.get("COLUMN_NAME")) == "PRI".equals(row.get("COLUMN_KEY")));
        String collation = row.get("COLLATION_NAME");
        String charset = row.get("CHARACTER_SET_NAME");
        boolean text = Set.of("varchar", "enum", "text").contains(row.get("DATA_TYPE"));
        require(text ? "utf8mb4".equals(charset) && collation != null : charset == null && collation == null);
        for (String field : List.of("CHARACTER_MAXIMUM_LENGTH", "CHARACTER_OCTET_LENGTH",
                "NUMERIC_PRECISION", "NUMERIC_SCALE", "DATETIME_PRECISION")) {
            String value = row.get(field);
            require(value == null || value.matches("0|[1-9][0-9]{0,19}"));
        }
        return new Column(row.get("COLUMN_NAME"), type, row.get("IS_NULLABLE"),
                row.get("EXTRA"), collation, row.get("COLUMN_DEFAULT"));
    }

    // MySQL permits a foreign key and an index of the same name. Never conflate their KCU rows.
    private record Constraint(String name, boolean foreign) {}

    private static final class State {
        final String schema;
        final String table;
        final Shape shape;
        final Map<View, List<Row>> rows = new HashMap<>();
        final Map<String, Column> columns = new HashMap<>();
        final Map<String, Index> indexes = new HashMap<>();
        final Map<Constraint, String> constraints = new HashMap<>();
        final Map<Constraint, List<Row>> usage = new HashMap<>();

        State(String schema, String table, Shape shape) {
            this.schema = schema;
            this.table = table;
            this.shape = shape;
        }

        List<Row> view(View view) { return rows.getOrDefault(view, List.of()); }

        void readLocalKeys() {
            require(view(TABLES).size() == 1);
            Row tableRow = view(TABLES).getFirst();
            require("utf8mb4_0900_ai_ci".equals(tableRow.get("TABLE_COLLATION"))
                    && tableRow.get("ROW_FORMAT") != null && tableRow.get("CREATE_OPTIONS") != null);
            var ordered = ordered(view(COLUMNS), "ORDINAL_POSITION");
            require(ordered.size() == shape.columns.size());
            for (int i = 0; i < ordered.size(); i++) {
                Column column = column(ordered.get(i));
                require(shape.columns.get(i).equals(column.name()));
                columns.put(column.name(), column);
            }
            var checks = new HashSet<>(shape.checks);
            for (Row row : view(TABLE_CONSTRAINTS)) {
                String name = identifier(row.get("CONSTRAINT_NAME"));
                String type = row.get("CONSTRAINT_TYPE");
                require("YES".equals(row.get("ENFORCED")));
                if ("CHECK".equals(type)) {
                    require(checks.remove(name));  // CHECK has neither KCU nor RC
                } else {
                    require(Set.of("PRIMARY KEY", "UNIQUE", "FOREIGN KEY").contains(type));
                    require(constraints.put(new Constraint(name, type.equals("FOREIGN KEY")), type) == null);
                }
            }
            require(checks.isEmpty());
            for (Row row : view(KEY_COLUMN_USAGE)) {
                boolean foreign = row.get("REFERENCED_TABLE_NAME") != null;
                for (String field : List.of("POSITION_IN_UNIQUE_CONSTRAINT", "REFERENCED_TABLE_SCHEMA",
                        "REFERENCED_COLUMN_NAME")) {
                    require(foreign == (row.get(field) != null));
                }
                Constraint key = new Constraint(identifier(row.get("CONSTRAINT_NAME")), foreign);
                require(constraints.containsKey(key));
                usage.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
            }
            var remaining = new HashSet<>(shape.keys);
            var names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            var groups = view(STATISTICS).stream().collect(Collectors.groupingBy(r -> identifier(r.get("INDEX_NAME"))));
            for (var group : groups.entrySet()) {
                require(names.add(group.getKey()));
                readIndex(group.getKey(), ordered(group.getValue(), "SEQ_IN_INDEX"), remaining);
            }
            require(remaining.isEmpty());
            for (Row row : ordered) {
                String name = row.get("COLUMN_NAME");
                if ("id".equals(name) || WRITE_COLUMNS.get(table).contains(name)) {
                    require(columnKey(name).equals(row.get("COLUMN_KEY")));
                    verifyWidths(row);
                }
            }
        }

        // MySQL 8.4 dd_table.cc (fill_dd_index_elements_from_key_parts): only the first
        // column of a non-primary key gets marked. A multi-column unique gives MUL to
        // its first component, not UNI. Other indexes may independently mark later columns.
        private String columnKey(String name) {
            boolean multiple = false;
            boolean unique = false;
            for (Index index : indexes.values()) {
                if (index.name().equals("PRIMARY")
                        && index.parts().stream().anyMatch(part -> part.column().equals(name))) return "PRI";
                if (index.parts().getFirst().column().equals(name)) {
                    if (index.nonUnique() == 0 && index.partCount() == 1) unique = true;
                    else multiple = true;
                }
            }
            return unique ? "UNI" : multiple ? "MUL" : "";
        }

        // Test-only corroboration of the narrow ASCII/utf8mb4 fixture types. COLUMN_TYPE
        // still goes to the interpreter unchanged; this checks the independent length fields.
        private static void verifyWidths(Row row) {
            String type = row.get("COLUMN_TYPE");
            String characters = null;
            String octets = null;
            String precision = null;
            String scale = null;
            if (type.matches("varchar[(][1-9][0-9]{0,4}[)]")) {
                int width = Integer.parseInt(type.substring(8, type.length() - 1));
                characters = Integer.toString(width);
                octets = Integer.toString(width * 4);
            } else if (type.matches("enum[(]'[A-Za-z0-9_]+'(?:,'[A-Za-z0-9_]+')*[)]")) {
                // create_field.cc computes the longest enum label, not its numeric storage size.
                int width = 0;
                for (String token : type.substring(5, type.length() - 1).split(",")) {
                    width = Math.max(width, token.length() - 2);
                }
                characters = Integer.toString(width);
                octets = Integer.toString(width * 4);
            } else {
                require(type.matches("(bigint|int|tinyint)(?:[(][0-9]{1,3}[)])?(?: unsigned)?"));
                precision = switch (row.get("DATA_TYPE")) {
                    case "bigint" -> type.endsWith(" unsigned") ? "20" : "19";
                    case "int" -> "10";
                    case "tinyint" -> "3";
                    default -> throw new IllegalStateException();
                };
                scale = "0";
            }
            require(Objects.equals(characters, row.get("CHARACTER_MAXIMUM_LENGTH"))
                    && Objects.equals(octets, row.get("CHARACTER_OCTET_LENGTH"))
                    && Objects.equals(precision, row.get("NUMERIC_PRECISION"))
                    && Objects.equals(scale, row.get("NUMERIC_SCALE"))
                    && row.get("DATETIME_PRECISION") == null);
        }

        void readIndex(String name, List<Row> group, Set<Key> remaining) {
            Row first = group.getFirst();
            String type = first.get("INDEX_TYPE");
            String visible = first.get("IS_VISIBLE");
            String nonUnique = first.get("NON_UNIQUE");
            require(Set.of("YES", "NO").contains(visible) && Set.of("0", "1").contains(nonUnique));
            require(Set.of("BTREE", "FULLTEXT").contains(type));
            boolean unique = nonUnique.equals("0");
            require(!unique || type.equals("BTREE"));
            String kind = !unique ? type : name.equals("PRIMARY") ? "PRIMARY KEY" : "UNIQUE";
            var parts = new ArrayList<Part>();
            for (Row row : group) {
                require(schema.equals(row.get("INDEX_SCHEMA")) && type.equals(row.get("INDEX_TYPE"))
                        && visible.equals(row.get("IS_VISIBLE")) && nonUnique.equals(row.get("NON_UNIQUE")));
                require(row.get("EXPRESSION") == null && row.get("PACKED") == null);
                String column = row.get("COLUMN_NAME");
                require(columns.containsKey(column));
                String nullable = "YES".equals(columns.get(column).isNullable()) ? "YES" : "";
                require(nullable.equals(row.get("NULLABLE")));
                String order = row.get("COLLATION");
                if (type.equals("FULLTEXT")) {
                    require(order == null || "A".equals(order));
                } else {
                    boolean desc = table.equals("match_results") && column.equals("total_score");
                    require((desc ? "D" : "A").equals(order));
                }
                Integer prefix = row.get("SUB_PART") == null ? null : row.positive("SUB_PART");
                require(prefix == null || (unique && table.equals("users") && column.equals("username")));
                parts.add(new Part(row.positive("SEQ_IN_INDEX"), column, prefix, null));
            }
            Key actual = new Key(kind, parts.stream().map(Part::column).toList());
            Key expected = remaining.stream().filter(actual::equals).findFirst().orElse(null);
            // Only these two alternate unique groups are known complete negative controls.
            if (table.equals("match_results") && (actual.equals(unique("job_id", "run_id"))
                    || actual.equals(unique("run_id", "job_id", "student_id")))) {
                require(remaining.remove(unique("run_id", "job_id")));
                expected = actual.columns.size() == 2 ? unique("job_id", "run_id")
                        : unique("run_id", "job_id", "student_id");
            } else {
                require(expected != null && remaining.remove(expected));
            }
            if (unique) {
                Constraint key = new Constraint(name, false);
                require(kind.equals(constraints.remove(key)));
                var entries = ordered(usage.remove(key), "ORDINAL_POSITION");
                require(entries.stream().map(r -> r.get("COLUMN_NAME")).toList().equals(expected.columns));
            }
            indexes.put(name, new Index(name, Integer.parseInt(nonUnique), visible, type,
                    expected.columns.size(), parts));
        }

        Table resolve(Map<String, State> owners, Set<String> foreignNames) {
            var links = new ArrayList<ForeignKey>();
            var remaining = new HashMap<>(shape.parents);
            for (Row rc : view(REFERENTIAL_CONSTRAINTS)) {
                String name = identifier(rc.get("CONSTRAINT_NAME"));
                Constraint key = new Constraint(name, true);
                require(foreignNames.add(name) && "FOREIGN KEY".equals(constraints.remove(key)));
                var group = usage.remove(key);
                require(group != null && group.size() == 1); // no composite FK inference
                Row child = group.getFirst();
                String source = child.get("COLUMN_NAME");
                String parent = remaining.remove(source);
                require(parent != null && parent.equals(rc.get("REFERENCED_TABLE_NAME"))
                        && parent.equals(child.get("REFERENCED_TABLE_NAME"))
                        && schema.equals(rc.get("UNIQUE_CONSTRAINT_SCHEMA"))
                        && schema.equals(child.get("REFERENCED_TABLE_SCHEMA"))
                        && "NONE".equals(rc.get("MATCH_OPTION")));
                require(indexes.values().stream().anyMatch(index -> index.type().equals("BTREE")
                        && index.parts().getFirst().column().equals(source)
                        && index.parts().getFirst().prefixLength() == null));

                // MySQL 8.4 derives both KCU ordinals from fkcu.ordinal_position. They do not
                // prove the target key: resolve RC against the independently verified parent.
                int ordinal = child.positive("ORDINAL_POSITION");
                int targetOrdinal = child.positive("POSITION_IN_UNIQUE_CONSTRAINT");
                String target = child.get("REFERENCED_COLUMN_NAME");
                String parentKey = rc.get("UNIQUE_CONSTRAINT_NAME");
                require(ordinal == 1 && targetOrdinal == 1 && "PRIMARY".equals(parentKey) && "id".equals(target));
                if (owners.containsKey(parent)) {
                    Index pk = owners.get(parent).indexes.get(parentKey);
                    require(pk != null && pk.nonUnique() == 0 && pk.type().equals("BTREE") && pk.partCount() == 1);
                    Part part = pk.parts().get(targetOrdinal - 1);
                    require(part.prefixLength() == null && target.equals(part.column()));
                } else {
                    // Both parents are independently pinned by the eight-table fixture.
                    require(Set.of("majors", "job_categories").contains(parent));
                }
                links.add(new ForeignKey(name, schema, parent, rc.get("DELETE_RULE"), rc.get("UPDATE_RULE"),
                        1, List.of(new Link(ordinal, source, targetOrdinal, target))));
            }
            require(remaining.isEmpty() && constraints.isEmpty() && usage.isEmpty());
            Row meta = view(TABLES).getFirst();
            return new Table(schema, table, meta.get("TABLE_TYPE"), meta.get("ENGINE"), List.copyOf(columns.values()),
                    List.copyOf(indexes.values()), links);
        }
    }
}
