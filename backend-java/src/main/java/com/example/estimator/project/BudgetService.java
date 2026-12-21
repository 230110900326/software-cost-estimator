package com.example.estimator.project;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class BudgetService {
    public record Budget(String projectId, BigDecimal lowWan, BigDecimal medianWan,
                         BigDecimal highWan, String note, String updatedAt) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public BudgetService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public Budget get(String projectId) {
        requireProject(projectId);
        List<Budget> rows = jdbc.query("select * from project_budget_ranges where project_id=?",
                (rs, row) -> new Budget(rs.getString("project_id"), rs.getBigDecimal("low_wan"),
                        rs.getBigDecimal("median_wan"), rs.getBigDecimal("high_wan"),
                        rs.getString("note"), rs.getString("updated_at")), projectId);
        return rows.isEmpty() ? new Budget(projectId, null, null, null, "", null) : rows.get(0);
    }

    @Transactional
    public Budget save(String projectId, BigDecimal lowWan, BigDecimal medianWan,
                       BigDecimal highWan, String note) {
        requireProject(projectId);
        validate(lowWan, "预算下限");
        validate(medianWan, "预算中值");
        validate(highWan, "预算上限");
        if (lowWan.compareTo(medianWan) > 0 || medianWan.compareTo(highWan) > 0)
            throw new IllegalArgumentException("预算需满足下限 ≤ 中值 ≤ 上限");
        String text = note == null ? "" : note.trim();
        if (text.length() > 500) throw new IllegalArgumentException("预算说明不能超过 500 字");
        Budget before = get(projectId);
        String now = Instant.now().toString();
        jdbc.update("insert into project_budget_ranges(project_id,low_wan,median_wan,high_wan,note,updated_at) "
                        + "values(?,?,?,?,?,?) on conflict(project_id) do update set low_wan=excluded.low_wan, "
                        + "median_wan=excluded.median_wan, high_wan=excluded.high_wan, "
                        + "note=excluded.note, updated_at=excluded.updated_at",
                projectId, lowWan, medianWan, highWan, text, now);
        try {
            String metadata = mapper.writeValueAsString(Map.of(
                    "before", budgetValues(before),
                    "after", budgetValues(new Budget(projectId, lowWan, medianWan, highWan, text, now))));
            jdbc.update("insert into audit_events(id,project_id,actor,action,resource_type,resource_id,metadata_json,occurred_at) "
                            + "values(?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), projectId, "local-user", "BUDGET_UPDATED",
                    "PROJECT_BUDGET", projectId, metadata, now);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法记录预算变更", exception);
        }
        return get(projectId);
    }

    private Map<String, Object> budgetValues(Budget budget) {
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        values.put("lowWan", budget.lowWan());
        values.put("medianWan", budget.medianWan());
        values.put("highWan", budget.highWan());
        values.put("note", budget.note());
        return values;
    }

    private void validate(BigDecimal amount, String label) {
        if (amount == null || amount.signum() < 0 || amount.scale() > 4 || amount.precision() > 14)
            throw new IllegalArgumentException(label + "必须是非负金额，最多 4 位小数");
    }

    private void requireProject(String projectId) {
        Integer count = jdbc.queryForObject("select count(*) from projects where id=?", Integer.class, projectId);
        if (count == null || count == 0) throw new IllegalArgumentException("项目不存在或已删除");
    }
}
