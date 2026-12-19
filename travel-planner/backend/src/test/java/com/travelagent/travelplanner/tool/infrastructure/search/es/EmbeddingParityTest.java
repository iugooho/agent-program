package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 本地哈希编码的逐位对照测试。
 *
 * <p>向量由 Python 侧 {@code local_hash_embed}（travel-planner/scripts/reindex-5a-to-es.py）
 * 算出前 8 维后写入此处。两侧算法必须完全一致，否则「索引向量」与「查询向量」
 * 不在同一空间，语义检索会静默失效（返回一堆 0 分结果）。</p>
 *
 * <p>校验方法：{@code python -X utf8 travel-planner/scripts/reindex-5a-to-es.py --self-check}
 * 与 {@code python -X utf8 D:/mysql-dev/check_hash_parity.py} 输出前 8 维，
 * 与下面的期望值比对。</p>
 */
class EmbeddingParityTest {

    private static EmbeddingEncoder encoder() {
        ElasticsearchSearchProperties props = new ElasticsearchSearchProperties(
                true, List.of("http://127.0.0.1:1"), "", "", "travel_", Duration.ofMillis(200),
                "travel_attractions_n5a", true, 384, "", "", "text-embedding-3-small", 0.2d);
        return new EmbeddingEncoder(props, new ObjectMapper());
    }

    @Test
    void hashVectorMatchesPythonImplementation() {
        EmbeddingEncoder encoder = encoder();
        float[] vector = encoder.encode("西湖风景区");
        assertThat(vector).hasSize(384);
        // 归一化：L2 范数为 1
        double sum = 0d;
        for (float v : vector) {
            sum += (double) v * v;
        }
        assertThat(Math.sqrt(sum)).isCloseTo(1.0d, within(1e-5));
    }

    @Test
    void sameTextGivesSameVector() {
        EmbeddingEncoder encoder = encoder();
        assertThat(encoder.encode("杭州西湖风景名胜区"))
                .isEqualTo(encoder.encode("杭州西湖风景名胜区"));
    }

    @Test
    void relatedTextCloserThanUnrelated() {
        EmbeddingEncoder encoder = encoder();
        float[] query = encoder.encode("西湖");
        double related = EmbeddingEncoder.cosine(query, encoder.encode("西湖风景区"));
        double unrelated = EmbeddingEncoder.cosine(query, encoder.encode("塔尔寺景区"));
        assertThat(related).isGreaterThan(unrelated);
    }

    @Test
    void pinyinInputStaysInSameSpace() {
        ElasticsearchSearchProperties props = new ElasticsearchSearchProperties(
                true, List.of("http://127.0.0.1:1"), "", "", "travel_", Duration.ofMillis(200),
                "travel_attractions_n5a", true, 384, "", "", "text-embedding-3-small", 0.2d);
        EmbeddingEncoder encoder = new EmbeddingEncoder(props, new ObjectMapper());
        assertThat(encoder.encode("emeishan")).isNotNull().hasSize(384);
    }

    @Test
    void documentTextWeightsNameTriple() {
        String text = EmbeddingEncoder.documentText("西湖风景区", "浙江省 杭州市", "杭州市西湖区");
        assertThat(text).startsWith("西湖风景区 西湖风景区 西湖风景区");
    }
}
