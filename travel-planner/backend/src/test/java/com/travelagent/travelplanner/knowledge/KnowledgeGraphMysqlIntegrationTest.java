package com.travelagent.travelplanner.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.travelagent.travelplanner.knowledge.api.KgEdgeUpsertRequest;
import com.travelagent.travelplanner.knowledge.api.KgHitReport;
import com.travelagent.travelplanner.knowledge.api.KgNodeUpsertRequest;
import com.travelagent.travelplanner.knowledge.application.KnowledgeGraphService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 知识图谱在真实 MySQL 8 上的种子读取、节点边 CRUD、命中记录与 JSON 别名往返。 */
@SpringBootTest
@ActiveProfiles("local")
class KnowledgeGraphMysqlIntegrationTest {

    @Autowired
    private KnowledgeGraphService service;

    @Autowired
    private JdbcTemplate jdbc;

    private void cleanup(String first, String second) {
        jdbc.update("DELETE FROM kg_run_hit WHERE run_id = 'test-mysql-run'");
        jdbc.update("DELETE FROM kg_edge WHERE source_key IN (?, ?) OR target_key IN (?, ?)",
                first, second, first, second);
        jdbc.update("DELETE FROM kg_node WHERE node_key IN (?, ?)", first, second);
    }

    @Test
    void readsSeedAndPersistsGraphMutationsInMysql() {
        assertThat(service.graph("西湖", 10).nodes()).isNotEmpty();
        assertThat(service.graph("", null).totalNodes()).isGreaterThanOrEqualTo(1414);

        String first = "test:mysql:graph:a";
        String second = "test:mysql:graph:b";
        cleanup(first, second);
        try {
            assertThat(service.createNode(new KgNodeUpsertRequest(
                    first, "测试起点", "测试", "四川省", "成都市", "武侯区",
                    30.6, 104.0, "MySQL 图谱节点", List.of("别名A", "别名B"))).aliases())
                    .containsExactly("别名A", "别名B");
            service.createNode(new KgNodeUpsertRequest(
                    second, "测试终点", "测试", "四川省", "成都市", "锦江区",
                    30.7, 104.1, "相邻节点", List.of()));
            assertThat(service.createEdge(new KgEdgeUpsertRequest(
                    first, second, "NEAR", 2.5, 3.2, "测试关系")).km()).isEqualTo(3.2);

            assertThat(service.focus(List.of(first), 10).edges()).isNotEmpty();
            assertThat(service.agentSearch("测试起点", "", "", "", 5).get("total")).isEqualTo(1);
            assertThat(service.updateNode(first, new KgNodeUpsertRequest(
                    first, "测试起点改名", null, null, "成都市", "武侯区",
                    30.6, 104.0, "已更新", List.of("新别名"))).name()).isEqualTo("测试起点改名");

            Map<String, Object> hits = service.recordHits(new KgHitReport(
                    "test-mysql-run", "integration", List.of(first, second), List.of()));
            assertThat(hits.get("nodes")).isEqualTo(2);
            assertThat(hits.get("edges")).isEqualTo(1);
            assertThat(service.runHits("test-mysql-run").get("nodeKeys")).asInstanceOf(
                    org.assertj.core.api.InstanceOfAssertFactories.COLLECTION).containsExactlyInAnyOrder(first, second);
        } finally {
            cleanup(first, second);
        }
    }
}
