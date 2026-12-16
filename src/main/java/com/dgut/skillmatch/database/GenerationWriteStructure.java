package com.dgut.skillmatch.database;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** generation-write-v1：只解释已核验来源的只读元数据投影，不连接数据库。 */
final class GenerationWriteStructure {
    private GenerationWriteStructure() {}

    enum Status {
        GENERATION_WRITE_STRUCTURE_MATCH,
        HOLD_METADATA, HOLD_TABLE, HOLD_COLUMN, HOLD_INDEX, HOLD_INDEX_NOT_VISIBLE, HOLD_FOREIGN_KEY
    }

    // verifiedIsolatedMySql 与 complete 由采集端独立证明，不能用“查到行”代替。
    record Projection(boolean verifiedIsolatedMySql, boolean complete, String version, String schema,
                      List<Table> tables) {
        Projection { tables = snapshot(tables); }
    }
    record Table(String schema, String name, String type, String engine, List<Column> columns,
                 List<Index> indexes, List<ForeignKey> foreignKeys) {
        Table {
            columns = snapshot(columns);
            indexes = snapshot(indexes);
            foreignKeys = snapshot(foreignKeys);
        }
    }
    record Column(String name, String columnType, String isNullable, String extra,
                  String collation, String defaultValue) {}

    // 按库、表、键名分组，保留原始序号和独立核对的部件数，不预先截掉任何列。
    record Index(String name, Integer nonUnique, String visible, String type, int partCount, List<Part> parts) {
        Index { parts = snapshot(parts); }
    }
    record Part(int ordinal, String column, Integer prefixLength, String expression) {}
    record ForeignKey(String name, String targetSchema, String targetTable, String onDelete, String onUpdate,
                      int partCount, List<Link> parts) {
        ForeignKey { parts = snapshot(parts); }
    }
    record Link(int ordinal, String column, int targetOrdinal, String targetColumn) {}

    private record Relation(String column, String target, String delete) {}
    private record Required(List<Column> extraColumns, List<String> unique, List<Relation> relations) {}
    private static final String COLLATION = "utf8mb4_0900_ai_ci";
    private static final String ID_TYPE = "bigint unsigned";
    private static final Column ID = new Column("id", ID_TYPE, "NO", "auto_increment", null, null);
    private static final Map<String, Required> RULES = Map.of(
            "users", new Required(List.of(
                    new Column("username", "varchar(50)", "NO", "", COLLATION, null),
                    new Column("role", "enum('STUDENT','ADVISOR','ADMIN')", "NO", "", COLLATION, null),
                    new Column("status", "enum('ACTIVE','DISABLED')", "NO", "", COLLATION, "ACTIVE")),
                    List.of("username"), List.of()),
            "students", new Required(List.of(new Column("share_with_advisor", "tinyint(1)", "NO", "", null, "0")),
                    List.of("user_id"), List.of(new Relation("user_id", "users", "RESTRICT"))),
            "jobs", new Required(List.of(), List.of(), List.of()),
            "recommendation_runs", new Required(List.of(), List.of(),
                    List.of(new Relation("student_id", "students", "RESTRICT"))),
            "match_results", new Required(List.of(
                    new Column("rank_no", "int", "YES", "", null, null),
                    new Column("match_level", "enum('HIGH','GOOD','MEDIUM','LOW')", "NO", "", COLLATION, null)),
                    List.of("run_id", "job_id"), List.of(
                    new Relation("run_id", "recommendation_runs", "CASCADE"),
                    new Relation("student_id", "students", "RESTRICT"),
                    new Relation("job_id", "jobs", "RESTRICT"))),
            "audit_logs", new Required(List.of(), List.of(),
                    List.of(new Relation("user_id", "users", "SET NULL"))));

    static Status evaluate(Projection input) {
        if (input == null || !input.verifiedIsolatedMySql || !input.complete
                || input.version == null || !input.version.matches("8[.]4[.](0|[1-9][0-9]{0,3})")
                || !named(input.schema) || input.tables == null) return Status.HOLD_METADATA;
        var tables = new TreeMap<String, Table>();
        for (Table t : input.tables) {
            if (t == null || !input.schema.equals(t.schema) || !named(t.name)
                    || !"BASE TABLE".equals(t.type) || !"InnoDB".equals(t.engine)
                    || tables.put(t.name, t) != null) return Status.HOLD_TABLE;
        }
        if (!tables.keySet().equals(RULES.keySet())) return Status.HOLD_TABLE;
        Set<String> constraints = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : tables.keySet()) {
            Table t = tables.get(name);
            Required rule = RULES.get(name);
            if (!columnsMatch(t.columns, rule)) return Status.HOLD_COLUMN;
            Status indexes = inspectIndexes(t.indexes, rule.unique);
            if (indexes != Status.GENERATION_WRITE_STRUCTURE_MATCH) return indexes;
            if (!relationsMatch(t, rule, constraints)) return Status.HOLD_FOREIGN_KEY;
        }
        return Status.GENERATION_WRITE_STRUCTURE_MATCH;
    }

    private static boolean columnsMatch(List<Column> columns, Required rule) {
        if (columns == null) return false;
        Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Column column : columns) {
            if (column == null || !named(column.name) || !seen.add(column.name)
                    || column.columnType == null || column.columnType.isBlank() || column.extra == null
                    || !("YES".equals(column.isNullable) || "NO".equals(column.isNullable))) return false;
        }
        if (!columns.contains(ID) || !columns.containsAll(rule.extraColumns)) return false;
        for (Relation fk : rule.relations) {
            String nullable = fk.delete.equals("SET NULL") ? "YES" : "NO";
            if (!columns.contains(new Column(fk.column, ID_TYPE, nullable, "", null, null))) return false;
        }
        return true;
    }

    private static Status inspectIndexes(List<Index> indexes, List<String> unique) {
        if (indexes == null) return Status.HOLD_METADATA;
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        boolean primary = false;
        boolean uniqueVisible = unique.isEmpty();
        boolean uniqueHidden = false;
        for (Index key : indexes) {
            if (key == null || !named(key.name) || !names.add(key.name)
                    || key.nonUnique == null || (key.nonUnique != 0 && key.nonUnique != 1)
                    || !("YES".equals(key.visible) || "NO".equals(key.visible))
                    || key.type == null || !Set.of("BTREE", "FULLTEXT", "RTREE", "SPATIAL").contains(key.type)
                    || key.parts == null || key.partCount < 1
                    || key.parts.size() != key.partCount) return Status.HOLD_METADATA;
            boolean pk = "PRIMARY".equals(key.name);
            List<String> expected = pk ? List.of("id") : unique;
            boolean matches = key.nonUnique == 0 && "BTREE".equals(key.type) && expected.size() == key.partCount;
            Set<Integer> seen = new HashSet<>();
            for (Part part : key.parts) {
                if (part == null || part.ordinal < 1 || part.ordinal > key.partCount || !seen.add(part.ordinal)
                        || (part.prefixLength != null && part.prefixLength <= 0)
                        || (part.expression == null ? !named(part.column)
                            : part.column != null || part.expression.isBlank())) return Status.HOLD_METADATA;
                matches = matches && part.expression == null && part.prefixLength == null
                        && expected.get(part.ordinal - 1).equals(part.column);
            }
            if (!matches) continue;
            boolean visible = "YES".equals(key.visible);
            if (pk) {
                if (!visible) return Status.HOLD_INDEX_NOT_VISIBLE;
                primary = true;
            } else if (visible) uniqueVisible = true;
            else uniqueHidden = true;
        }
        if (!primary) return Status.HOLD_INDEX;
        if (uniqueVisible) return Status.GENERATION_WRITE_STRUCTURE_MATCH;
        // INVISIBLE 唯一索引仍约束写入，但不满足这里的标准可见访问路径。
        return uniqueHidden ? Status.HOLD_INDEX_NOT_VISIBLE : Status.HOLD_INDEX;
    }

    private static boolean relationsMatch(Table table, Required rule, Set<String> constraints) {
        if (table.foreignKeys == null) return false;
        var matched = new HashSet<Relation>();
        for (ForeignKey fk : table.foreignKeys) {
            if (fk == null || !named(fk.name) || !constraints.add(fk.name)
                    || !named(fk.targetTable) || !named(fk.targetSchema) || !action(fk.onUpdate)
                    || !action(fk.onDelete) || fk.parts == null || fk.partCount < 1
                    || fk.parts.size() != fk.partCount) return false;
            Set<Integer> seen = new HashSet<>();
            Set<Integer> targets = new HashSet<>();
            for (Link link : fk.parts) {
                if (link == null || link.ordinal < 1 || link.ordinal > fk.partCount || !seen.add(link.ordinal)
                        || link.targetOrdinal < 1 || link.targetOrdinal > fk.partCount
                        || !targets.add(link.targetOrdinal)
                        || !named(link.column) || !named(link.targetColumn)) return false;
                for (Relation r : rule.relations) {
                    if (!r.column.equalsIgnoreCase(link.column)) continue;
                    if (!r.column.equals(link.column) || fk.partCount != 1 || link.targetOrdinal != 1
                            || !"id".equals(link.targetColumn)
                            || !table.schema.equals(fk.targetSchema) || !r.target.equals(fk.targetTable)
                            || !r.delete.equals(normalize(fk.onDelete)) || !"RESTRICT".equals(normalize(fk.onUpdate))
                            || !matched.add(r)) return false;
                }
            }
        }
        return matched.containsAll(rule.relations);
    }

    private static boolean action(String value) {
        return "RESTRICT".equals(value) || "NO ACTION".equals(value) || "SET NULL".equals(value)
                || "CASCADE".equals(value);
    }

    private static String normalize(String action) {
        return "NO ACTION".equals(action) ? "RESTRICT" : action;
    }

    private static boolean named(String name) {
        return name != null && !name.isBlank() && name.length() <= 64 && name.chars().noneMatch(Character::isISOControl);
    }

    // 保留缺失值供 evaluate 返回固定 HOLD 状态，而不是抛出带原始值的异常。
    private static <T> List<T> snapshot(List<T> list) {
        return list == null ? null : Collections.unmodifiableList(new ArrayList<>(list));
    }
}
