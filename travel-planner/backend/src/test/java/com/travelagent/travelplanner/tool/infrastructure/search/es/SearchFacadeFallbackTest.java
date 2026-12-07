package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.travelagent.travelplanner.tool.application.SearchQuery;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SearchQuery} 的分页边界与 {@link NoopSearchFacade} 的降级行为。
 *
 * <p>不依赖 ES：这两个类的契约是「无论如何都要返回可用对象」，
 * 所以用纯单测就能覆盖。</p>
 */
class SearchFacadeFallbackTest {

    @Test
    @DisplayName("SearchQuery 页码小于 1 时归一化为 1")
    void pageNormalized() {
        SearchQuery query = new SearchQuery("西湖", null, null, null, null, -5, 10);
        assertThat(query.page()).isEqualTo(1);
        assertThat(query.offset()).isZero();
    }

    @Test
    @DisplayName("SearchQuery 每页条数上限 50，下限 1")
    void sizeClamped() {
        assertThat(new SearchQuery(null, null, null, null, null, 1, 999).size()).isEqualTo(50);
        assertThat(new SearchQuery(null, null, null, null, null, 1, 0).size()).isEqualTo(1);
    }

    @Test
    @DisplayName("offset 按 (page-1)*size 计算")
    void offsetComputed() {
        SearchQuery query = new SearchQuery(null, null, null, null, null, 3, 20);
        assertThat(query.offset()).isEqualTo(40);
    }

    @Test
    @DisplayName("tags 传 null 时归一化为空列表而不是 null")
    void tagsNeverNull() {
        SearchQuery query = new SearchQuery(null, null, null, null, null, 1, 10);
        assertThat(query.tags()).isNotNull().isEmpty();
    }

    @Test
    @DisplayName("NoopSearchFacade 始终报告不可用")
    void noopNotAvailable() {
        NoopSearchFacade facade = new NoopSearchFacade();
        assertThat(facade.available()).isFalse();
    }

    @Test
    @DisplayName("NoopSearchFacade 检索返回空结果而不是 null")
    void noopReturnsEmptyResult() {
        NoopSearchFacade facade = new NoopSearchFacade();
        var result = facade.searchAttractions(SearchQuery.of("西湖"));
        assertThat(result).isNotNull();
        assertThat(result.total()).isZero();
        assertThat(result.hits()).isEmpty();
        assertThat(result.page()).isEqualTo(1);
    }

    @Test
    @DisplayName("NoopSearchFacade 联想返回空列表")
    void noopSuggestEmpty() {
        assertThat(new NoopSearchFacade().suggest("西", 10)).isEmpty();
    }

    @Test
    @DisplayName("NoopSearchFacade 纠错原样返回且标记未纠正")
    void noopCorrectUnchanged() {
        var result = new NoopSearchFacade().correct("西胡");
        assertThat(result.corrected()).isFalse();
        assertThat(result.suggestion()).isEqualTo("西胡");
        assertThat(result.reason()).isEqualTo("exact");
    }
}
