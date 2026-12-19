package com.travelagent.travelplanner.knowledge.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.knowledge.api.KgEdgeUpsertRequest;
import com.travelagent.travelplanner.knowledge.api.KgEdgeView;
import com.travelagent.travelplanner.knowledge.api.KgGraphPayload;
import com.travelagent.travelplanner.knowledge.api.KgHitReport;
import com.travelagent.travelplanner.knowledge.api.KgNodeUpsertRequest;
import com.travelagent.travelplanner.knowledge.api.KgNodeView;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 知识图谱读写：图数据与业务库同属一个 MySQL 8 实例，表位于 {@code travel} schema。
 *
 * <p>节点与边的业务键（{@code node_key} / {@code edge_key}）是唯一对外标识：
 * GraphRAG 导入的批次、管理员手工补的点、智能体回传的命中，都靠它对齐，
 * 所以增删改一律按业务键，不暴露自增 id。</p>
 */
@Service
public class KnowledgeGraphService {

    private static final int DEFAULT_FOCUS_LIMIT = 150;
    private static final int MAX_GRAPH_LIMIT = 20000;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /**
     * 构造服务。
     *
     * @param jdbc 图谱库 JdbcTemplate
     * @param objectMapper JSON 工具
     */
    public KnowledgeGraphService(
            JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    /**
     * 取一张可画的图：节点按 q 过滤（空则全量），边只保留两端都在结果里的。
     *
     * @param q 名称模糊搜索
     * @param limit 节点上限；不传（null 或 ≤0）表示"全部"，不截断
     * @return 图数据
     */
    public KgGraphPayload graph(String q, Integer limit) {
        boolean unlimited = limit == null || limit <= 0;
        int cap = unlimited ? MAX_GRAPH_LIMIT : Math.min(limit, MAX_GRAPH_LIMIT);
        String keyword = q == null ? "" : q.trim();
        String like = "%" + keyword + "%";

        List<KgNodeView> nodes = jdbc.query(
                """
                SELECT node_key, name, type, province, city, district, lat, lng, degree, description,
                       CAST(aliases AS CHAR) AS aliases, source
                FROM kg_node
                WHERE ? = '' OR name LIKE ? OR node_key LIKE ?
                ORDER BY degree DESC, name
                LIMIT ?
                """,
                (rs, i) -> new KgNodeView(
                        rs.getString("node_key"),
                        rs.getString("name"),
                        rs.getString("type"),
                        rs.getString("province"),
                        rs.getString("city"),
                        rs.getString("district"),
                        (Double) rs.getObject("lat", Double.class),
                        (Double) rs.getObject("lng", Double.class),
                        rs.getInt("degree"),
                        rs.getString("description"),
                        parseAliases(rs.getString("aliases")),
                        rs.getString("source")),
                keyword,
                like,
                like,
                cap);

        List<String> keys = nodes.stream().map(KgNodeView::nodeKey).toList();
        List<KgEdgeView> edges;
        if (keys.isEmpty()) {
            edges = List.of();
        } else if (unlimited && keyword.isEmpty()) {
            // "全部"取图时不再拼几千个 IN 占位符：两端本来就在结果里，整表扫边更快
            edges = jdbc.query(
                    """
                    SELECT edge_key, source_key, target_key, relation, weight, km, description, source
                    FROM kg_edge
                    ORDER BY weight DESC
                    """,
                    (rs, i) -> new KgEdgeView(
                            rs.getString("edge_key"),
                            rs.getString("source_key"),
                            rs.getString("target_key"),
                            rs.getString("relation"),
                            (Double) rs.getObject("weight", Double.class),
                            (Double) rs.getObject("km", Double.class),
                            rs.getString("description"),
                            rs.getString("source")));
        } else {
            // 不用 = ANY(?):JDBC 传 String[] 到 PG 要 createArrayOf，占位符写法更直白
            String in = String.join(",", java.util.Collections.nCopies(keys.size(), "?"));
            List<Object> args = new ArrayList<>(keys);
            args.addAll(keys);
            edges = jdbc.query(
                    """
                    SELECT edge_key, source_key, target_key, relation, weight, km, description, source
                    FROM kg_edge
                    WHERE source_key IN (%s) AND target_key IN (%s)
                    ORDER BY weight DESC
                    """.formatted(in, in),
                    (rs, i) -> new KgEdgeView(
                            rs.getString("edge_key"),
                            rs.getString("source_key"),
                            rs.getString("target_key"),
                            rs.getString("relation"),
                            (Double) rs.getObject("weight", Double.class),
                            (Double) rs.getObject("km", Double.class),
                            rs.getString("description"),
                            rs.getString("source")),
                    args.toArray());
        }

        long totalNodes = count("SELECT count(*) FROM kg_node");
        long totalEdges = count("SELECT count(*) FROM kg_edge");
        Map<String, Long> types = new LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(type, '未归类') AS t, count(*) AS c FROM kg_node GROUP BY 1 ORDER BY 2 DESC",
                rs -> {
                    types.put(rs.getString("t"), rs.getLong("c"));
                });
        return new KgGraphPayload(nodes, edges, totalNodes, totalEdges, types);
    }

    /**
     * 智能体用的节点检索：比管理端更瘦，只回名字/类型/归属/度数/摘要。
     *
     * <p>为什么要单独一套：智能体拿到的结果会进模型上下文，description 动辄几百字，
     * 一次 8 条就顶掉大半预算；这里统一截到 160 字，需要全文再点开节点看。</p>
     *
     * @param q 名称或节点键片段，空串不限
     * @param type 节点类型，空串不限
     * @param province 省份，空串不限
     * @param city 城市，空串不限
     * @param limit 条数上限
     * @return {action, items, total}
     */
    public Map<String, Object> agentSearch(String q, String type, String province, String city, int limit) {
        String keyword = blankToEmpty(q);
        String like = "%" + keyword + "%";
        int cap = Math.min(Math.max(limit, 1), 50);
        List<Map<String, Object>> items = jdbc.query(
                """
                SELECT node_key, name, type, province, city, district, lat, lng, degree, description
                FROM kg_node
                WHERE (? = '' OR name LIKE ? OR node_key LIKE ?)
                  AND (? = '' OR type = ?)
                  AND (? = '' OR province LIKE ?)
                  AND (? = '' OR city LIKE ?)
                ORDER BY degree DESC, name
                LIMIT ?
                """,
                (rs, i) -> compactNode(
                        rs.getString("node_key"),
                        rs.getString("name"),
                        rs.getString("type"),
                        rs.getString("province"),
                        rs.getString("city"),
                        rs.getString("district"),
                        rs.getDouble("lat"),
                        rs.getDouble("lng"),
                        rs.getInt("degree"),
                        rs.getString("description")),
                keyword, like, like,
                blankToEmpty(type), blankToEmpty(type),
                blankToEmpty(province), "%" + blankToEmpty(province) + "%",
                blankToEmpty(city), "%" + blankToEmpty(city) + "%",
                cap);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "search");
        payload.put("items", items);
        payload.put("total", items.size());
        return payload;
    }

    /**
     * 智能体用的邻居展开：给小模型看"这附近还有什么"，边只留关系名与一句话。
     *
     * @param keys 种子节点键，可为空
     * @param q 不知道键时的名称，服务端先解析成键
     * @param limit 总节点上限
     * @return {action, seed, nodes, edges}
     */
    public Map<String, Object> agentNeighbors(List<String> keys, String q, int limit) {
        int cap = Math.min(Math.max(limit, 1), 80);
        List<String> seeds = keys == null ? List.of()
                : keys.stream().filter(this::hasText).map(String::trim).distinct().toList();
        if (seeds.isEmpty() && hasText(q)) {
            seeds = jdbc.queryForList(
                    "SELECT node_key FROM kg_node WHERE name LIKE ? ORDER BY degree DESC LIMIT 3",
                    String.class,
                    "%" + q.trim() + "%");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "neighbors");
        payload.put("seed", seeds);
        if (seeds.isEmpty()) {
            payload.put("nodes", List.of());
            payload.put("edges", List.of());
            return payload;
        }
        KgGraphPayload sub = focus(seeds, cap);
        List<Map<String, Object>> nodes = sub.nodes().stream()
                .map(node -> compactNode(node.nodeKey(), node.name(), node.type(), node.province(),
                        node.city(), node.district(), node.lat(), node.lng(), node.degree(), node.description()))
                .toList();
        List<Map<String, Object>> edges = sub.edges().stream().map(edge -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("from", edge.sourceKey());
            row.put("to", edge.targetKey());
            row.put("relation", edge.relation());
            row.put("km", edge.km());
            row.put("description", clip(edge.description(), 120));
            return row;
        }).toList();
        payload.put("nodes", nodes);
        payload.put("edges", edges);
        return payload;
    }

    /**
     * 库规模，让智能体先判断"这库值不值得查"。
     *
     * @return {action, nodes, edges, types}
     */
    public Map<String, Object> agentStats() {
        Map<String, Long> types = new LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(type, '未归类') AS t, count(*) AS c FROM kg_node GROUP BY 1 ORDER BY 2 DESC",
                rs -> {
                    types.put(rs.getString("t"), rs.getLong("c"));
                });
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "stats");
        payload.put("nodes", count("SELECT count(*) FROM kg_node"));
        payload.put("edges", count("SELECT count(*) FROM kg_edge"));
        payload.put("types", types);
        return payload;
    }

    /** 智能体视角的一条节点：去掉别名，description 截断，坐标保留。
     *
     * <p>字段名沿用 Python 侧既有的读取口径（{@code nodeKey} / {@code description}），
     * 免得智能体在 Java 与本地直连两条路上拿到两种键名。</p>
     *
     * <p>坐标为什么留：高德被限流时采集会整城为空，agent 要拿知识库节点当候选地点补进
     * 行程，没有经纬度就排不出点间距、也画不到地图上。</p>
     */
    private Map<String, Object> compactNode(
            String key, String name, String type, String province, String city,
            String district, Double lat, Double lng, int degree, String description) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("nodeKey", key);
        row.put("name", name);
        row.put("type", type);
        row.put("province", province);
        row.put("city", city);
        row.put("district", district);
        row.put("lat", lat);
        row.put("lng", lng);
        row.put("degree", degree);
        row.put("description", clip(description, 160));
        return row;
    }

    private static String blankToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String clip(String text, int limit) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= limit ? flat : flat.substring(0, limit) + "…";
    }

    /**
     * 以给定节点为核心取一张子图：核心节点 + 它们的一跳邻居 + 内部连边。
     *
     * <p>回放某次 run 时必须用它：被点亮的 POI 度数往往不高，按度降序截断的
     * {@link #graph} 根本画不到它们，只有按 key 精确取图才能保证"发光的点一定在画面里"。</p>
     *
     * @param keys 核心节点键
     * @param limit 总节点上限（邻居按度降序补）；不传表示不限
     * @return 图数据
     */
    public KgGraphPayload focus(List<String> keys, Integer limit) {
        List<String> seeds = keys == null ? List.of()
                : keys.stream().filter(this::hasText).map(String::trim).distinct().toList();
        int cap = limit == null ? MAX_GRAPH_LIMIT : Math.min(Math.max(limit, 1), MAX_GRAPH_LIMIT);
        if (seeds.isEmpty()) {
            return graph(null, DEFAULT_FOCUS_LIMIT);
        }
        String in = String.join(",", java.util.Collections.nCopies(seeds.size(), "?"));
        List<KgNodeView> nodes = jdbc.query(
                """
                WITH seed AS (
                    SELECT node_key FROM kg_node WHERE node_key IN (%s)
                ), neighbour AS (
                    SELECT e.target_key AS node_key FROM kg_edge e WHERE e.source_key IN (SELECT node_key FROM seed)
                    UNION
                    SELECT e.source_key AS node_key FROM kg_edge e WHERE e.target_key IN (SELECT node_key FROM seed)
                )
                SELECT n.node_key, n.name, n.type, n.province, n.city, n.district, n.lat, n.lng, n.degree,
                       n.description, CAST(n.aliases AS CHAR) AS aliases, n.source
                FROM kg_node n
                WHERE n.node_key IN (SELECT node_key FROM seed) OR n.node_key IN (SELECT node_key FROM neighbour)
                ORDER BY (n.node_key IN (SELECT node_key FROM seed)) DESC, n.degree DESC, n.name
                LIMIT ?
                """.formatted(in),
                (rs, i) -> new KgNodeView(
                        rs.getString("node_key"),
                        rs.getString("name"),
                        rs.getString("type"),
                        rs.getString("province"),
                        rs.getString("city"),
                        rs.getString("district"),
                        (Double) rs.getObject("lat", Double.class),
                        (Double) rs.getObject("lng", Double.class),
                        rs.getInt("degree"),
                        rs.getString("description"),
                        parseAliases(rs.getString("aliases")),
                        rs.getString("source")),
                appendArg(seeds, cap).toArray());

        List<String> keys2 = nodes.stream().map(KgNodeView::nodeKey).toList();
        List<KgEdgeView> edges = keys2.size() < 2 ? List.of() : edgesWithin(keys2);

        long totalNodes = count("SELECT count(*) FROM kg_node");
        long totalEdges = count("SELECT count(*) FROM kg_edge");
        Map<String, Long> types = new LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(type, '未归类') AS t, count(*) AS c FROM kg_node GROUP BY 1 ORDER BY 2 DESC",
                rs -> {
                    types.put(rs.getString("t"), rs.getLong("c"));
                });
        return new KgGraphPayload(nodes, edges, totalNodes, totalEdges, types);
    }

    /** 两端都在给定集合内的边，按权重降序。 */
    private List<KgEdgeView> edgesWithin(List<String> keys) {
        String in = String.join(",", java.util.Collections.nCopies(keys.size(), "?"));
        List<Object> args = new ArrayList<>(keys);
        args.addAll(keys);
        return jdbc.query(
                """
                SELECT edge_key, source_key, target_key, relation, weight, km, description, source
                FROM kg_edge
                WHERE source_key IN (%s) AND target_key IN (%s)
                ORDER BY weight DESC
                """.formatted(in, in),
                (rs, i) -> new KgEdgeView(
                        rs.getString("edge_key"),
                        rs.getString("source_key"),
                        rs.getString("target_key"),
                        rs.getString("relation"),
                        (Double) rs.getObject("weight", Double.class),
                        (Double) rs.getObject("km", Double.class),
                        rs.getString("description"),
                        rs.getString("source")),
                args.toArray());
    }

    /** 把变长参数拼成 JdbcTemplate 的 Object... 入参。 */
    private static List<Object> appendArg(List<String> head, Object tail) {
        List<Object> args = new ArrayList<>(head);
        args.add(tail);
        return args;
    }

    /**
     * 节点分页，给管理表格用。
     *
     * @param q 名称模糊
     * @param type 类型过滤
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页数据
     */
    public Map<String, Object> pageNodes(String q, String type, int page, int size) {
        String keyword = q == null ? "" : q.trim();
        String like = "%" + keyword + "%";
        String kind = type == null ? "" : type.trim();
        int offset = Math.max(page - 1, 0) * Math.max(size, 1);

        List<KgNodeView> rows = jdbc.query(
                """
                SELECT node_key, name, type, province, city, district, lat, lng, degree, description,
                       CAST(aliases AS CHAR) AS aliases, source
                FROM kg_node
                WHERE (? = '' OR name LIKE ?) AND (? = '' OR type = ?)
                ORDER BY degree DESC, name
                LIMIT ? OFFSET ?
                """,
                (rs, i) -> new KgNodeView(
                        rs.getString("node_key"),
                        rs.getString("name"),
                        rs.getString("type"),
                        rs.getString("province"),
                        rs.getString("city"),
                        rs.getString("district"),
                        (Double) rs.getObject("lat", Double.class),
                        (Double) rs.getObject("lng", Double.class),
                        rs.getInt("degree"),
                        rs.getString("description"),
                        parseAliases(rs.getString("aliases")),
                        rs.getString("source")),
                keyword,
                like,
                kind,
                kind,
                size,
                offset);

        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM kg_node WHERE (? = '' OR name LIKE ?) AND (? = '' OR type = ?)",
                Long.class,
                keyword,
                like,
                kind,
                kind);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("items", rows);
        payload.put("total", total == null ? 0 : total);
        payload.put("page", page);
        payload.put("size", size);
        return payload;
    }

    /**
     * 新建节点。
     *
     * @param req 节点内容
     * @return 新节点
     */
    @Transactional(rollbackFor = Exception.class)
    public KgNodeView createNode(KgNodeUpsertRequest req) {
        String key = hasText(req.nodeKey()) ? req.nodeKey().trim() : "ent:" + req.name().trim();
        Integer exists = jdbc.queryForObject("SELECT count(*) FROM kg_node WHERE node_key = ?", Integer.class, key);
        if (exists != null && exists > 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "节点键已存在：" + key);
        }
        jdbc.update(
                """
                INSERT INTO kg_node (node_key, name, type, province, city, district, lat, lng, description, aliases, source)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'manual')
                """,
                key,
                req.name().trim(),
                hasText(req.type()) ? req.type().trim() : "未归类",
                hasText(req.province()) ? req.province().trim() : null,
                hasText(req.city()) ? req.city().trim() : null,
                hasText(req.district()) ? req.district().trim() : null,
                req.lat(),
                req.lng(),
                req.description(),
                aliasesJson(req.aliases()));
        return requireNode(key);
    }

    /**
     * 修改节点。
     *
     * @param nodeKey 节点键
     * @param req 新内容
     * @return 修改后的节点
     */
    @Transactional(rollbackFor = Exception.class)
    public KgNodeView updateNode(String nodeKey, KgNodeUpsertRequest req) {
        int updated = jdbc.update(
                """
                UPDATE kg_node
                SET name = ?, type = COALESCE(?, type), province = COALESCE(?, province),
                    city = ?, district = ?, lat = ?, lng = ?,
                    description = ?, aliases = ?, source = 'manual', updated_at = NOW()
                WHERE node_key = ?
                """,
                req.name().trim(),
                hasText(req.type()) ? req.type().trim() : null,
                hasText(req.province()) ? req.province().trim() : null,
                hasText(req.city()) ? req.city().trim() : null,
                hasText(req.district()) ? req.district().trim() : null,
                req.lat(),
                req.lng(),
                req.description(),
                aliasesJson(req.aliases()),
                nodeKey);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "节点不存在：" + nodeKey);
        }
        return requireNode(nodeKey);
    }

    /**
     * 删除节点，顺带删掉挂在它身上的边（否则图上会留下悬空线）。
     *
     * @param nodeKey 节点键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteNode(String nodeKey) {
        jdbc.update("DELETE FROM kg_edge WHERE source_key = ? OR target_key = ?", nodeKey, nodeKey);
        int deleted = jdbc.update("DELETE FROM kg_node WHERE node_key = ?", nodeKey);
        if (deleted == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "节点不存在：" + nodeKey);
        }
    }

    /**
     * 边列表，可按端点过滤。
     *
     * @param nodeKey 只看这个节点的边
     * @param page 页码
     * @param size 每页
     * @return 分页数据
     */
    public Map<String, Object> pageEdges(String nodeKey, int page, int size) {
        String key = nodeKey == null ? "" : nodeKey.trim();
        int offset = Math.max(page - 1, 0) * Math.max(size, 1);
        List<KgEdgeView> rows = jdbc.query(
                """
                SELECT edge_key, source_key, target_key, relation, weight, km, description, source
                FROM kg_edge
                WHERE ? = '' OR source_key = ? OR target_key = ?
                ORDER BY weight DESC
                LIMIT ? OFFSET ?
                """,
                (rs, i) -> new KgEdgeView(
                        rs.getString("edge_key"),
                        rs.getString("source_key"),
                        rs.getString("target_key"),
                        rs.getString("relation"),
                        (Double) rs.getObject("weight", Double.class),
                        (Double) rs.getObject("km", Double.class),
                        rs.getString("description"),
                        rs.getString("source")),
                key,
                key,
                key,
                size,
                offset);
        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM kg_edge WHERE ? = '' OR source_key = ? OR target_key = ?",
                Long.class,
                key,
                key,
                key);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("items", rows);
        payload.put("total", total == null ? 0 : total);
        return payload;
    }

    /**
     * 新建边：两端节点必须已存在，否则图上画不出来。
     *
     * @param req 边内容
     * @return 新边
     */
    @Transactional(rollbackFor = Exception.class)
    public KgEdgeView createEdge(KgEdgeUpsertRequest req) {
        requireNode(req.sourceKey());
        requireNode(req.targetKey());
        if (req.sourceKey().equals(req.targetKey())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "边的两端不能是同一个节点");
        }
        String edgeKey = req.sourceKey() + "|" + req.targetKey();
        Integer exists = jdbc.queryForObject("SELECT count(*) FROM kg_edge WHERE edge_key = ?", Integer.class, edgeKey);
        if (exists != null && exists > 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "这条边已存在，可直接修改");
        }
        jdbc.update(
                """
                INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km, description, source)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'manual')
                """,
                edgeKey,
                req.sourceKey(),
                req.targetKey(),
                hasText(req.relation()) ? req.relation().trim() : "RELATED",
                req.weight() == null ? 1.0 : req.weight(),
                req.km(),
                req.description());
        refreshDegree(req.sourceKey());
        refreshDegree(req.targetKey());
        return requireEdge(edgeKey);
    }

    /**
     * 修改边。
     *
     * @param edgeKey 边键
     * @param req 新内容
     * @return 修改后的边
     */
    @Transactional(rollbackFor = Exception.class)
    public KgEdgeView updateEdge(String edgeKey, KgEdgeUpsertRequest req) {
        int updated = jdbc.update(
                """
                UPDATE kg_edge
                SET relation = COALESCE(?, relation), weight = COALESCE(?, weight), km = ?,
                    description = ?, source = 'manual', updated_at = NOW()
                WHERE edge_key = ?
                """,
                hasText(req.relation()) ? req.relation().trim() : null,
                req.weight(),
                req.km(),
                req.description(),
                edgeKey);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "边不存在：" + edgeKey);
        }
        return requireEdge(edgeKey);
    }

    /**
     * 删除边。
     *
     * @param edgeKey 边键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteEdge(String edgeKey) {
        KgEdgeView edge = requireEdge(edgeKey);
        jdbc.update("DELETE FROM kg_edge WHERE edge_key = ?", edgeKey);
        refreshDegree(edge.sourceKey());
        refreshDegree(edge.targetKey());
    }

    /**
     * 记录一次 run 命中的节点与边。同一 run 重复上报会先清再写，避免增量重复。
     *
     * @param report 命中内容
     * @return 实际写入条数
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> recordHits(KgHitReport report) {
        if (report == null || !hasText(report.runId())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "缺少 runId");
        }
        String runId = report.runId().trim();
        String agent = hasText(report.agent()) ? report.agent().trim() : "agent";
        jdbc.update("DELETE FROM kg_run_hit WHERE run_id = ?", runId);

        List<String> reported = new ArrayList<>();
        for (String key : nullSafe(report.nodeKeys())) {
            if (hasText(key)) {
                reported.add(key.trim());
            }
        }
        // 只记库里真有的点：agent 用的是高德全量 POI，图谱只覆盖 GraphRAG 子集，
        // 直接写进来会在图上出现一堆没有名字、也画不出来的空节点。
        List<String> known = existingNodes(reported);
        List<String> missing = new ArrayList<>(reported);
        missing.removeAll(known);

        List<Object[]> rows = new ArrayList<>();
        for (String key : known) {
            rows.add(new Object[] {runId, key, null, agent});
        }
        boolean anyEdgeKey = nullSafe(report.edgeKeys()).stream().anyMatch(this::hasText);
        for (String key : nullSafe(report.edgeKeys())) {
            if (hasText(key)) {
                rows.add(new Object[] {runId, null, key.trim(), agent});
            }
        }
        // agent 只知道自己用了哪些 POI，不知道边键：这里把"两端都命中"的边自动算进来。
        // 一条边连着两个都被本次规划用到的地点，就是这次实际被这张图串起来的一段。
        int edgeCount = 0;
        if (!anyEdgeKey && known.size() > 1) {
            List<String> linked = linkedEdgeKeys(known);
            edgeCount = linked.size();
            for (String edgeKey : linked) {
                rows.add(new Object[] {runId, null, edgeKey, agent});
            }
        } else {
            edgeCount = (int) nullSafe(report.edgeKeys()).stream().filter(this::hasText).count();
        }
        if (!rows.isEmpty()) {
            jdbc.batchUpdate("INSERT INTO kg_run_hit (run_id, node_key, edge_key, agent) VALUES (?, ?, ?, ?)", rows);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runId", runId);
        result.put("nodes", known.size());
        result.put("edges", edgeCount);
        result.put("missing", missing);
        return result;
    }

    /** 给定键里哪些在 kg_node 里真实存在。 */
    private List<String> existingNodes(List<String> keys) {
        if (keys.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(keys.size(), "?"));
        return jdbc.queryForList(
                "SELECT node_key FROM kg_node WHERE node_key IN (%s)".formatted(in),
                String.class,
                keys.toArray());
    }

    /** 这些节点之间在库里真实存在的边。 */
    private List<String> linkedEdgeKeys(List<String> nodeKeys) {
        String in = String.join(",", java.util.Collections.nCopies(nodeKeys.size(), "?"));
        List<Object> args = new ArrayList<>(nodeKeys);
        args.addAll(nodeKeys);
        return jdbc.queryForList(
                "SELECT edge_key FROM kg_edge WHERE source_key IN (%s) AND target_key IN (%s)".formatted(in, in),
                String.class,
                args.toArray());
    }

    /**
     * 某个 run 点亮的节点与边。
     *
     * @param runId run id
     * @return {nodeKeys, edgeKeys, agents}
     */
    public Map<String, Object> runHits(String runId) {
        List<String> nodeKeys = jdbc.queryForList(
                "SELECT DISTINCT node_key FROM kg_run_hit WHERE run_id = ? AND node_key IS NOT NULL", String.class, runId);
        List<String> edgeKeys = jdbc.queryForList(
                "SELECT DISTINCT edge_key FROM kg_run_hit WHERE run_id = ? AND edge_key IS NOT NULL", String.class, runId);
        List<String> agents = jdbc.queryForList(
                "SELECT DISTINCT agent FROM kg_run_hit WHERE run_id = ? AND agent IS NOT NULL", String.class, runId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", runId);
        payload.put("nodeKeys", nodeKeys);
        payload.put("edgeKeys", edgeKeys);
        payload.put("agents", agents);
        return payload;
    }

    /**
     * 最近有命中记录的 run，供"回放"下拉。
     *
     * @param limit 条数
     * @return run 列表
     */
    public List<Map<String, Object>> recentRuns(int limit) {
        return jdbc.query(
                """
                SELECT run_id,
                       count(DISTINCT node_key) AS nodes,
                       count(DISTINCT edge_key) AS edges,
                       max(hit_at) AS at
                FROM kg_run_hit
                GROUP BY run_id
                ORDER BY max(hit_at) DESC
                LIMIT ?
                """,
                (rs, i) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("runId", rs.getString("run_id"));
                    row.put("nodes", rs.getInt("nodes"));
                    row.put("edges", rs.getInt("edges"));
                    row.put("at", String.valueOf(rs.getTimestamp("at")));
                    return row;
                },
                limit);
    }

    /**
     * 单个节点的详情：节点本身 + 一跳邻居（带关系）。
     *
     * <p>规划台右栏点开一个命中节点时用。邻居按度数降序，餐饮/住宿优先露出，
     * 免得只看到一堆区县节点。</p>
     *
     * @param nodeKey 节点业务键
     * @param limit 邻居上限
     * @return node + neighbours
     */
    public Map<String, Object> nodeDetail(String nodeKey, int limit) {
        KgNodeView node = requireNode(nodeKey);
        int cap = Math.max(1, Math.min(limit, 60));
        List<Map<String, Object>> neighbours = jdbc.query(
                """
                WITH nb AS (
                    SELECT n.node_key, n.name, n.type, n.city, n.degree, n.description,
                           e.edge_key, e.relation, e.weight, e.km, e.description AS edge_desc,
                           ROW_NUMBER() OVER (
                               PARTITION BY n.node_key
                               ORDER BY CASE WHEN e.km IS NULL THEN 1 ELSE 0 END, e.km, e.relation
                           ) AS rn
                    FROM kg_edge e
                    JOIN kg_node n ON n.node_key = CASE WHEN e.source_key = ? THEN e.target_key ELSE e.source_key END
                    WHERE e.source_key = ? OR e.target_key = ?
                )
                SELECT * FROM nb WHERE rn = 1
                ORDER BY degree DESC, name
                LIMIT ?
                """,
                (rs, i) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("nodeKey", rs.getString("node_key"));
                    row.put("name", rs.getString("name"));
                    row.put("type", rs.getString("type"));
                    row.put("city", rs.getString("city"));
                    row.put("degree", rs.getInt("degree"));
                    row.put("description", clip(rs.getString("description"), 120));
                    row.put("edgeKey", rs.getString("edge_key"));
                    row.put("relation", rs.getString("relation"));
                    row.put("weight", rs.getObject("weight", Double.class));
                    row.put("km", rs.getObject("km", Double.class));
                    row.put("edgeDescription", blankToEmpty(rs.getString("edge_desc")));
                    return row;
                },
                nodeKey, nodeKey, nodeKey, cap);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("node", node);
        out.put("neighbours", neighbours);
        return out;
    }

    private KgNodeView requireNode(String nodeKey) {
        List<KgNodeView> rows = jdbc.query(
                """
                SELECT node_key, name, type, province, city, district, lat, lng, degree, description,
                       CAST(aliases AS CHAR) AS aliases, source
                FROM kg_node WHERE node_key = ?
                """,
                (rs, i) -> new KgNodeView(
                        rs.getString("node_key"),
                        rs.getString("name"),
                        rs.getString("type"),
                        rs.getString("province"),
                        rs.getString("city"),
                        rs.getString("district"),
                        (Double) rs.getObject("lat", Double.class),
                        (Double) rs.getObject("lng", Double.class),
                        rs.getInt("degree"),
                        rs.getString("description"),
                        parseAliases(rs.getString("aliases")),
                        rs.getString("source")),
                nodeKey);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "节点不存在：" + nodeKey);
        }
        return rows.get(0);
    }

    private KgEdgeView requireEdge(String edgeKey) {
        List<KgEdgeView> rows = jdbc.query(
                """
                SELECT edge_key, source_key, target_key, relation, weight, km, description, source
                FROM kg_edge WHERE edge_key = ?
                """,
                (rs, i) -> new KgEdgeView(
                        rs.getString("edge_key"),
                        rs.getString("source_key"),
                        rs.getString("target_key"),
                        rs.getString("relation"),
                        (Double) rs.getObject("weight", Double.class),
                        (Double) rs.getObject("km", Double.class),
                        rs.getString("description"),
                        rs.getString("source")),
                edgeKey);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "边不存在：" + edgeKey);
        }
        return rows.get(0);
    }

    /** 边的增删会改变两端节点的度，图上按度决定点的大小，必须同步。 */
    private void refreshDegree(String nodeKey) {
        jdbc.update(
                """
                UPDATE kg_node n
                SET degree = (SELECT count(*) FROM kg_edge e WHERE e.source_key = ? OR e.target_key = ?)
                WHERE n.node_key = ?
                """,
                nodeKey,
                nodeKey,
                nodeKey);
    }

    private long count(String sql) {
        Long value = jdbc.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }

    private List<String> parseAliases(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() { });
        } catch (Exception ex) {
            return List.of();
        }
    }

    /** 别名列表 → JSON 文本入参；空列表也写 {@code []} 而不是 NULL，读侧解析更省事。 */
    private String aliasesJson(List<String> aliases) {
        List<String> cleaned = aliases == null ? List.of()
                : aliases.stream().filter(this::hasText).map(String::trim).distinct().toList();
        try {
            return objectMapper.writeValueAsString(cleaned);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private String[] toArray(Collection<String> keys) {        return keys.toArray(new String[0]);
    }

    private List<String> nullSafe(List<String> values) {
        return values == null ? List.of() : values;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
