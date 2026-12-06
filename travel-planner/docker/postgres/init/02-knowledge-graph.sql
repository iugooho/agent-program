-- 知识图谱库 tripstar_kg 的基础表结构。
-- 该脚本同时用于新库初始化和已有库的幂等补齐。

CREATE TABLE IF NOT EXISTS kg_node (
    id BIGSERIAL PRIMARY KEY,
    node_key TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    type TEXT,
    province TEXT,
    city TEXT,
    district TEXT,
    lat DOUBLE PRECISION,
    lng DOUBLE PRECISION,
    degree INTEGER NOT NULL DEFAULT 0,
    description TEXT,
    aliases JSONB NOT NULL DEFAULT '[]'::jsonb,
    source TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS kg_edge (
    id BIGSERIAL PRIMARY KEY,
    edge_key TEXT NOT NULL UNIQUE,
    source_key TEXT NOT NULL REFERENCES kg_node (node_key) ON DELETE CASCADE,
    target_key TEXT NOT NULL REFERENCES kg_node (node_key) ON DELETE CASCADE,
    relation TEXT,
    weight DOUBLE PRECISION NOT NULL DEFAULT 1.0,
    km DOUBLE PRECISION,
    description TEXT,
    source TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (source_key <> target_key)
);

CREATE TABLE IF NOT EXISTS kg_run_hit (
    id BIGSERIAL PRIMARY KEY,
    run_id TEXT NOT NULL,
    node_key TEXT,
    edge_key TEXT,
    agent TEXT,
    hit_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (node_key IS NOT NULL OR edge_key IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS idx_kg_node_name ON kg_node (name);
CREATE INDEX IF NOT EXISTS idx_kg_node_type ON kg_node (type);
CREATE INDEX IF NOT EXISTS idx_kg_node_province ON kg_node (province);
CREATE INDEX IF NOT EXISTS idx_kg_node_city ON kg_node (city);
CREATE INDEX IF NOT EXISTS idx_kg_edge_source ON kg_edge (source_key);
CREATE INDEX IF NOT EXISTS idx_kg_edge_target ON kg_edge (target_key);
CREATE INDEX IF NOT EXISTS idx_kg_run_hit_run_id ON kg_run_hit (run_id);
CREATE INDEX IF NOT EXISTS idx_kg_run_hit_hit_at ON kg_run_hit (hit_at DESC);
