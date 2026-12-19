package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 向量编码器单测。
 *
 * <p>不依赖任何外部服务：测的是本地确定性编码分支（远程/ES 内置推理都在 try 里失败回落）。
 * 关键性质：同文同向量、字面重叠越多余弦越高、维度与配置一致、空输入不崩。</p>
 */
class EmbeddingEncoderTest {

    private static ElasticsearchSearchProperties props(int dims) {
        return new ElasticsearchSearchProperties(
                true,
                List.of("http://127.0.0.1:1"),
                "",
                "",
                "travel_",
                Duration.ofMillis(300),
                "travel_attractions_n5a",
                true,
                dims,
                "",
                "",
                "text-embedding-3-small",
                0.2d);
    }

    @Test
    void encodeReturnsConfiguredDimensions() {
        EmbeddingEncoder encoder = new EmbeddingEncoder(props(384), new ObjectMapper());
        float[] vector = encoder.encode("西湖风景区");
        assertThat(vector).isNotNull().hasSize(384);
    }

    @Test
    void encodeIsDeterministic() {
        EmbeddingEncoder encoder = new EmbeddingEncoder(props(128), new ObjectMapper());
        float[] a = encoder.encode("杭州西湖风景名胜区");
        float[] b = encoder.encode("杭州西湖风景名胜区");
        assertThat(a).isEqualTo(b);
        assertThat(EmbeddingEncoder.cosine(a, b)).isCloseTo(1.0d, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Test
    void encodingIsL2Normalized() {
        EmbeddingEncoder encoder = new EmbeddingEncoder(props(64), new ObjectMapper());
        float[] vector = encoder.encode("峨眉山景区");
        double sum = 0d;
        for (float v : vector) {
            sum += (double) v * v;
        }
        assertThat(Math.sqrt(sum)).isCloseTo(1.0d, org.assertj.core.data.Offset.offset(1e-5));
    }

    @Test
    void similarTextScoresHigherThanUnrelated() {
        EmbeddingEncoder encoder = new EmbeddingEncoder(props(256), new ObjectMapper());
        float[] query = encoder.encode("西湖");
        float[] related = encoder.encode("西湖风景区");
        float[] unrelated = encoder.encode("塔尔寺景区");
        double relatedScore = EmbeddingEncoder.cosine(query, related);
        double unrelatedScore = EmbeddingEncoder.cosine(query, unrelated);
        assertThat(relatedScore).isGreaterThan(unrelatedScore);
    }

    @Test
    void blankInputReturnsNull() {
        EmbeddingEncoder encoder = new EmbeddingEncoder(props(32), new ObjectMapper());
        assertThat(encoder.encode(null)).isNull();
        assertThat(encoder.encode("   ")).isNull();
    }

    @Test
    void modeFallsBackToLocalHashWhenNoEndpoint() {
        EmbeddingEncoder encoder = new EmbeddingEncoder(props(32), new ObjectMapper());
        assertThat(encoder.mode()).isEqualTo("local-hash");
    }

    @Test
    void propertiesDefaultsAreSafe() {
        ElasticsearchSearchProperties defaults = new ElasticsearchSearchProperties(
                false, null, null, null, "", null, null, false, 0, null, null, null, 0d);
        assertThat(defaults.uris()).containsExactly("http://localhost:9200");
        assertThat(defaults.indexPrefix()).isEqualTo("travel_");
        assertThat(defaults.timeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(defaults.embeddingDims()).isEqualTo(384);
        assertThat(defaults.embeddingModel()).isEqualTo("text-embedding-3-small");
        assertThat(defaults.attractionsIndex()).isEqualTo("travel_attractions");
        assertThat(defaults.remoteEmbedding()).isFalse();
    }

    @Test
    void attractionIndexOverrideWins() {
        assertThat(props(8).attractionsIndex()).isEqualTo("travel_attractions_n5a");
    }
}
