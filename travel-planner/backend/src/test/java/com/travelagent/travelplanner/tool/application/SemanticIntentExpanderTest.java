package com.travelagent.travelplanner.tool.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 语义意图词典扩展的单元测试。
 */
class SemanticIntentExpanderTest {

    @Test
    @DisplayName("口语意图词被扩成景区名特征字")
    void expandsColloquialIntent() {
        List<String> terms = SemanticIntentExpander.expand("爬山");

        assertThat(terms).contains("山", "峰", "岭");
        assertThat(terms).hasSizeLessThanOrEqualTo(SemanticIntentExpander.MAX_TERMS);
    }

    @Test
    @DisplayName("多个意图词的特征词去重合并，顺序稳定")
    void mergesMultipleIntents() {
        List<String> terms = SemanticIntentExpander.expand("带娃爬山");

        assertThat(terms).contains("山", "乐园", "动物园");
        assertThat(terms).doesNotHaveDuplicates();
        assertThat(terms).hasSizeLessThanOrEqualTo(SemanticIntentExpander.MAX_TERMS);
        assertThat(SemanticIntentExpander.expand("带娃爬山")).isEqualTo(terms);
    }

    @Test
    @DisplayName("空白或非意图词返回空列表")
    void returnsEmptyForBlankOrPlainKeyword() {
        assertThat(SemanticIntentExpander.expand(null)).isEmpty();
        assertThat(SemanticIntentExpander.expand("   ")).isEmpty();
        assertThat(SemanticIntentExpander.expand("嗯没事")).isEmpty();
    }
}
