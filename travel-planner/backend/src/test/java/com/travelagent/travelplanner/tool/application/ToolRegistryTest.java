package com.travelagent.travelplanner.tool.application;

import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证工具注册表的装配与重复检测。
 */
class ToolRegistryTest {

    @Test
    @DisplayName("按名称能取回工具")
    void findsRegisteredTool() {
        ToolRegistry registry = new ToolRegistry(List.of(new StubTool("search_attractions")));

        assertThat(registry.find("search_attractions")).isPresent();
        assertThat(registry.contains("search_attractions")).isTrue();
    }

    @Test
    @DisplayName("未注册返回空")
    void unknownToolIsEmpty() {
        ToolRegistry registry = new ToolRegistry(List.of(new StubTool("a")));

        assertThat(registry.find("missing")).isEmpty();
        assertThat(registry.contains("missing")).isFalse();
    }

    @Test
    @DisplayName("重复工具名启动即失败，避免静默覆盖")
    void duplicateNameFailsFast() {
        assertThatThrownBy(() -> new ToolRegistry(List.of(
                new StubTool("dup"), new StubTool("dup"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dup");
    }

    @Test
    @DisplayName("工具名集合不可变")
    void namesAreImmutable() {
        ToolRegistry registry = new ToolRegistry(List.of(new StubTool("a"), new StubTool("b")));
        Set<String> names = registry.names();

        assertThat(names).containsExactlyInAnyOrder("a", "b");
        assertThatThrownBy(() -> names.add("c")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("空注册表可用")
    void emptyRegistryWorks() {
        ToolRegistry registry = new ToolRegistry(List.of());

        assertThat(registry.size()).isZero();
        assertThat(registry.names()).isEmpty();
    }

    /**
     * 最小工具桩。
     */
    private static final class StubTool implements TravelTool<AttractionSearchRequest, String> {

        private final String name;

        private StubTool(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public ToolResult<String> execute(AttractionSearchRequest request) {
            return ToolResult.ok("stub", null);
        }
    }
}
