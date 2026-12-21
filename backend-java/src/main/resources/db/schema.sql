PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS projects (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    description TEXT,
    status TEXT NOT NULL,
    template_id TEXT NOT NULL DEFAULT 'standard',
    template_name TEXT,
    parameters_json TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS project_budgets (
    project_id TEXT PRIMARY KEY,
    target_wan NUMERIC NOT NULL,
    actual_wan NUMERIC NOT NULL DEFAULT 0,
    note TEXT NOT NULL DEFAULT '',
    updated_at TEXT NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS project_budget_ranges (
    project_id TEXT PRIMARY KEY,
    low_wan NUMERIC NOT NULL,
    median_wan NUMERIC NOT NULL,
    high_wan NUMERIC NOT NULL,
    note TEXT NOT NULL DEFAULT '',
    updated_at TEXT NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS project_files (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL,
    upload_id TEXT,
    original_name TEXT NOT NULL,
    source_type TEXT NOT NULL,
    size_bytes INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'PARSED',
    created_at TEXT NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS project_features (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL,
    feature_code TEXT NOT NULL,
    fpa_id TEXT,
    seq INTEGER NOT NULL,
    source_row INTEGER,
    source_file TEXT,
    source_location TEXT,
    system_name TEXT,
    subsystem_name TEXT,
    module_level_1 TEXT,
    module_level_2 TEXT,
    module_level_3 TEXT,
    module_level_4 TEXT,
    original_description TEXT,
    counting_item_name TEXT,
    function_category TEXT,
    complexity_level TEXT,
    reuse_level TEXT,
    modification_type TEXT,
    remark TEXT,
    included INTEGER NOT NULL DEFAULT 1,
    quantity REAL NOT NULL DEFAULT 1,
    ufp_override REAL,
    us_override REAL,
    identification_status TEXT NOT NULL,
    ai_confidence REAL,
    business_meaning TEXT,
    basis TEXT,
    evidence TEXT,
    uncertainty TEXT,
    analysis_json TEXT,
    confirmed_by TEXT,
    confirmed_at TEXT,
    updated_at TEXT NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_features_project ON project_features(project_id, seq);

CREATE TABLE IF NOT EXISTS feature_changes (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL,
    feature_id TEXT NOT NULL,
    action TEXT NOT NULL,
    before_json TEXT,
    after_json TEXT,
    reason TEXT,
    actor TEXT NOT NULL,
    occurred_at TEXT NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_changes_project ON feature_changes(project_id, occurred_at);

CREATE TABLE IF NOT EXISTS project_versions (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL,
    version_number INTEGER NOT NULL,
    label TEXT,
    scheme TEXT NOT NULL DEFAULT 'standard',
    template_id TEXT NOT NULL,
    parameters_json TEXT NOT NULL,
    features_json TEXT NOT NULL,
    result_json TEXT NOT NULL,
    note TEXT,
    fpa_snapshot_json TEXT,
    created_by TEXT NOT NULL,
    created_at TEXT NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_versions_project ON project_versions(project_id, version_number);

CREATE TABLE IF NOT EXISTS report_records (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL,
    version_id TEXT,
    file_name TEXT NOT NULL,
    format TEXT NOT NULL,
    template_id TEXT NOT NULL,
    template_name TEXT,
    is_draft INTEGER NOT NULL DEFAULT 0,
    storage_name TEXT NOT NULL,
    size_bytes INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_reports_project ON report_records(project_id, created_at);

CREATE TABLE IF NOT EXISTS audit_events (
    id TEXT PRIMARY KEY,
    project_id TEXT,
    actor TEXT NOT NULL,
    action TEXT NOT NULL,
    resource_type TEXT,
    resource_id TEXT,
    metadata_json TEXT,
    occurred_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_audit_project ON audit_events(project_id, occurred_at);

CREATE TABLE IF NOT EXISTS project_id_sequences (
    project_id TEXT NOT NULL,
    category TEXT NOT NULL,
    next_number INTEGER NOT NULL,
    PRIMARY KEY(project_id, category),
    FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS ai_examples (
    id TEXT PRIMARY KEY,
    description TEXT NOT NULL,
    counting_item_name TEXT,
    function_category TEXT,
    basis TEXT,
    evidence TEXT,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS app_settings (
    setting_key TEXT PRIMARY KEY,
    value_json TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
