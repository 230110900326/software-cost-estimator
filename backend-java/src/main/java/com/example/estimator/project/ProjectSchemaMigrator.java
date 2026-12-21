package com.example.estimator.project;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Adds versioned columns/tables for existing SQLite databases and assigns stable FPA IDs. */
@Component
public class ProjectSchemaMigrator {
    private final JdbcTemplate jdbc;
    private final Object lock = new Object();

    public ProjectSchemaMigrator(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @PostConstruct
    public void migrate() {
        if (!hasColumn("projects", "template_name")) {
            jdbc.execute("ALTER TABLE projects ADD COLUMN template_name TEXT");
        }
        if (!hasColumn("report_records", "template_name")) {
            jdbc.execute("ALTER TABLE report_records ADD COLUMN template_name TEXT");
        }
        if (!hasColumn("project_features", "fpa_id")) {
            jdbc.execute("ALTER TABLE project_features ADD COLUMN fpa_id TEXT");
        }
        if (!hasColumn("project_versions", "fpa_snapshot_json")) {
            jdbc.execute("ALTER TABLE project_versions ADD COLUMN fpa_snapshot_json TEXT");
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS project_id_sequences ("
                + "project_id TEXT NOT NULL, category TEXT NOT NULL, next_number INTEGER NOT NULL, "
                + "PRIMARY KEY(project_id, category), FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS ai_examples ("
                + "id TEXT PRIMARY KEY, description TEXT NOT NULL, counting_item_name TEXT, "
                + "function_category TEXT, basis TEXT, evidence TEXT, created_at TEXT NOT NULL)");
        backfillFpaIds();
    }

    public String allocateFpaId(String projectId, String category) {
        String normalized = normalizeCategory(category);
        synchronized (lock) {
            List<Integer> stored = jdbc.query("select next_number from project_id_sequences where project_id=? and category=?",
                    (rs, row) -> rs.getInt(1), projectId, normalized);
            int next = stored.isEmpty() ? 1 : stored.get(0);
            int existingMax = maxExistingSuffix(projectId, normalized);
            next = Math.max(next, existingMax + 1);
            jdbc.update("insert into project_id_sequences(project_id,category,next_number) values(?,?,?) "
                            + "on conflict(project_id,category) do update set next_number=excluded.next_number",
                    projectId, normalized, next + 1);
            return normalized + "-" + String.format(Locale.ROOT, "%03d", next);
        }
    }

    private void backfillFpaIds() {
        List<Map<String, Object>> rows = jdbc.query(
                "select f.id, f.project_id, f.function_category from project_features f "
                        + "join projects p on p.id=f.project_id "
                        + "where f.fpa_id is null or trim(f.fpa_id)='' order by f.project_id, f.seq, f.feature_code",
                (rs, row) -> Map.of("id", rs.getString("id"), "project_id", rs.getString("project_id"),
                        "function_category", rs.getString("function_category") == null ? "" : rs.getString("function_category")));
        for (Map<String, Object> row : rows) {
            String fpaId = allocateFpaId(String.valueOf(row.get("project_id")), String.valueOf(row.get("function_category")));
            jdbc.update("update project_features set fpa_id=? where id=?", fpaId, row.get("id"));
        }
    }

    private int maxExistingSuffix(String projectId, String prefix) {
        List<String> ids = jdbc.query("select fpa_id from project_features where project_id=? and fpa_id like ?",
                (rs, row) -> rs.getString(1), projectId, prefix + "-%");
        int max = 0;
        for (String id : ids) {
            try { max = Math.max(max, Integer.parseInt(id.substring(id.lastIndexOf('-') + 1))); }
            catch (RuntimeException ignored) {}
        }
        return max;
    }

    private boolean hasColumn(String table, String column) {
        Set<String> columns = new LinkedHashSet<>();
        jdbc.query("PRAGMA table_info(" + table + ")", rs -> { columns.add(rs.getString("name")); });
        return columns.contains(column);
    }

    private String normalizeCategory(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "ILF", "内部逻辑文件" -> "ILF";
            case "EIF", "外部接口文件" -> "EIF";
            case "EI", "外部输入" -> "EI";
            case "EO", "外部输出" -> "EO";
            case "EQ", "外部查询" -> "EQ";
            default -> "FN";
        };
    }
}
