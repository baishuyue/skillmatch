package com.dgut.skillmatch.database;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Offline JDBC rows, not measurements. Deliberately independent of the collector's manifest. */
final class SyntheticGenerationViews {
    static final String SCHEMA = "isolated_2026";
    static final List<String> TABLES = List.of("users", "students", "jobs",
            "recommendation_runs", "match_results", "audit_logs");
    static final List<String> VIEWS = List.of("TABLES", "COLUMNS", "STATISTICS", "TABLE_CONSTRAINTS",
            "KEY_COLUMN_USAGE", "REFERENTIAL_CONSTRAINTS");
    static final List<String> HEADERS = List.of(
            "TABLE_NAME,TABLE_SCHEMA,TABLE_TYPE,ENGINE,TABLE_COLLATION,ROW_FORMAT,CREATE_OPTIONS",
            "TABLE_NAME,TABLE_SCHEMA,ORDINAL_POSITION,COLUMN_NAME,COLUMN_DEFAULT,IS_NULLABLE,DATA_TYPE,"
                    + "CHARACTER_MAXIMUM_LENGTH,CHARACTER_OCTET_LENGTH,NUMERIC_PRECISION,NUMERIC_SCALE,DATETIME_PRECISION,"
                    + "CHARACTER_SET_NAME,COLLATION_NAME,COLUMN_TYPE,COLUMN_KEY,EXTRA,GENERATION_EXPRESSION,SRS_ID",
            "TABLE_NAME,TABLE_SCHEMA,INDEX_SCHEMA,INDEX_NAME,SEQ_IN_INDEX,NON_UNIQUE,COLUMN_NAME,"
                    + "COLLATION,SUB_PART,PACKED,NULLABLE,INDEX_TYPE,IS_VISIBLE,EXPRESSION",
            "TABLE_NAME,TABLE_SCHEMA,CONSTRAINT_SCHEMA,CONSTRAINT_NAME,CONSTRAINT_TYPE,ENFORCED",
            "TABLE_NAME,TABLE_SCHEMA,CONSTRAINT_SCHEMA,CONSTRAINT_NAME,ORDINAL_POSITION,COLUMN_NAME,"
                    + "POSITION_IN_UNIQUE_CONSTRAINT,REFERENCED_TABLE_SCHEMA,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME",
            "TABLE_NAME,CONSTRAINT_SCHEMA,CONSTRAINT_NAME,UNIQUE_CONSTRAINT_SCHEMA,UNIQUE_CONSTRAINT_NAME,"
                    + "MATCH_OPTION,UPDATE_RULE,DELETE_RULE,REFERENCED_TABLE_NAME");

    final List<List<String[]>> data = new ArrayList<>();
    private static final String TEXT = "utf8mb4_0900_ai_ci";
    private String current;
    private final Map<String, String[]> columns = new LinkedHashMap<>();

    SyntheticGenerationViews() {
        for (int i = 0; i < VIEWS.size(); i++) data.add(new ArrayList<>());
        table("users", "username password_hash role real_name phone? email? status created_at updated_at");
        index("uq_login", "UNIQUE", "username");
        secondary("role", "status");
        table("students", "user_id student_no name major_id? grade? education_level graduation_year? bio? "
                + "share_with_advisor created_at updated_at");
        index("uq_owner", "UNIQUE", "user_id");
        index("uq_no", "UNIQUE", "student_no");
        secondary("major_id", "graduation_year", "share_with_advisor");
        check("chk_students_share");
        fk("uq_owner", "user_id", "users", "RESTRICT"); // same name as the independent unique key
        fk("fk_major", "major_id", "majors", "SET NULL");
        table("jobs", "title category_id company_name city salary_min? salary_max? education_requirement "
                + "graduation_year_min? graduation_year_max? description responsibilities? employment_type work_mode "
                + "status source? published_at? created_at updated_at");
        index("listing", "BTREE", "status", "category_id");
        secondary("city", "published_at", "category_id");
        index("search", "FULLTEXT", "title", "description");
        check("chk_jobs_salary");
        fk("fk_cat", "category_id", "job_categories", "NO ACTION");
        table("recommendation_runs", "student_id algorithm_version profile_hash candidate_count top_n created_at");
        index("runs", "BTREE", "student_id", "created_at");
        fk("fk_profile", "student_id", "students", "RESTRICT");
        table("match_results", "run_id student_id job_id rank_no? total_score skill_score preference_score "
                + "background_score experience_score potential_score confidence match_level strengths gaps explanation created_at");
        index("pair", "UNIQUE", "run_id", "job_id");
        index("scores", "BTREE", "run_id", "total_score");
        index("history", "BTREE", "student_id", "created_at");
        secondary("job_id");
        check("chk_mr_total");
        check("chk_mr_confidence");
        fk("fk_batch", "run_id", "recommendation_runs", "CASCADE");
        fk("fk_student", "student_id", "students", "NO ACTION");
        fk("fk_job", "job_id", "jobs", "RESTRICT");
        table("audit_logs", "user_id? action entity_type entity_id? detail? created_at");
        index("actors", "BTREE", "user_id", "created_at");
        index("entities", "BTREE", "entity_type", "entity_id");
        secondary("created_at");
        fk("fk_actor", "user_id", "users", "SET NULL");
    }

    String[] find(int view, String table, String value) {
        return data.get(view).stream().filter(r -> r[0].equals(table) && r[view == 5 ? 2 : 3].equals(value))
                .findFirst().orElseThrow();
    }

    private void table(String table, String names) {
        current = table;
        columns.clear();
        data.get(0).add(new String[]{table, SCHEMA, "BASE TABLE", "InnoDB", TEXT, "Dynamic", ""});
        for (String token : ("id " + names).split(" ")) {
            String name = token.replace("?", "");
            String type = switch (name) {
                case "id", "user_id", "student_id", "run_id", "job_id", "major_id", "category_id", "entity_id" -> "bigint unsigned";
                case "username" -> "varchar(50)";
                case "role" -> "enum('STUDENT','ADVISOR','ADMIN')";
                case "status" -> "enum('ACTIVE','DISABLED')";
                case "match_level" -> "enum('HIGH','GOOD','MEDIUM','LOW')";
                case "share_with_advisor" -> "tinyint(1)";
                case "rank_no" -> "int";
                case "total_score" -> "decimal(5,1)";
                default -> "varchar(100)"; // non-contract types are placeholders
            };
            String base = type.split("[ (]", 2)[0];
            boolean text = Set.of("varchar", "enum").contains(base);
            // Measured shape for the 18 contract columns; placeholder varchar(100) elsewhere.
            String width = switch (name) {
                case "username" -> "50";
                case "role" -> "7";
                case "status" -> "8";
                case "match_level" -> "6";
                default -> text ? "100" : null;
            };
            String precision = switch (base) {
                case "bigint" -> "20";
                case "tinyint" -> "3";
                case "int" -> "10";
                case "decimal" -> "5";
                default -> null;
            };
            String defaultValue = switch (name) {
                case "status" -> "ACTIVE";
                case "share_with_advisor" -> "0";
                default -> null;
            };
            String[] column = {current, SCHEMA, Integer.toString(columns.size() + 1), name, defaultValue,
                    token.endsWith("?") ? "YES" : "NO", base, width,
                    width == null ? null : Integer.toString(Integer.parseInt(width) * 4),
                    precision, precision == null ? null : base.equals("decimal") ? "1" : "0", null,
                    text ? "utf8mb4" : null,
                    text ? TEXT : null, type, "", name.equals("id") ? "auto_increment" : "", "", null};
            columns.put(name, column);
            data.get(1).add(column);
        }
        index("PRIMARY", "PRIMARY KEY", "id");
    }

    private void secondary(String... names) {
        for (String name : names) index("idx_" + name, "BTREE", name);
    }

    private void index(String name, String kind, String... names) {
        boolean unique = Set.of("PRIMARY KEY", "UNIQUE").contains(kind);
        boolean fulltext = kind.equals("FULLTEXT");
        if (unique) data.get(3).add(new String[]{current, SCHEMA, SCHEMA, name, kind, "YES"});
        for (int i = 0; i < names.length; i++) {
            String column = names[i];
            String seq = Integer.toString(i + 1);
            String order = fulltext ? null : column.equals("total_score") ? "D" : "A";
            String nullable = columns.get(column)[5].equals("YES") ? "YES" : "";
            if (i == 0) {
                var field = columns.get(column);
                // In this fixture a later ordinary path doesn't displace a single-column UQ.
                if (kind.equals("PRIMARY KEY")) field[15] = "PRI";
                else if (unique && names.length == 1 && !"PRI".equals(field[15])) field[15] = "UNI";
                else if (field[15].isEmpty()) field[15] = "MUL";
            }
            data.get(2).add(new String[]{current, SCHEMA, SCHEMA, name, seq, unique ? "0" : "1", column, order,
                    null, null, nullable, fulltext ? "FULLTEXT" : "BTREE", "YES", null});
            if (unique) data.get(4).add(new String[]{current, SCHEMA, SCHEMA, name, seq, column, null, null, null, null});
        }
    }

    private void check(String name) {
        data.get(3).add(new String[]{current, SCHEMA, SCHEMA, name, "CHECK", "YES"});
    }

    private void fk(String name, String source, String target, String delete) {
        data.get(3).add(new String[]{current, SCHEMA, SCHEMA, name, "FOREIGN KEY", "YES"});
        data.get(4).add(new String[]{current, SCHEMA, SCHEMA, name, "1", source, "1", SCHEMA, target, "id"});
        data.get(5).add(new String[]{current, SCHEMA, name, SCHEMA, "PRIMARY", "NONE", "NO ACTION", delete, target});
    }
}
