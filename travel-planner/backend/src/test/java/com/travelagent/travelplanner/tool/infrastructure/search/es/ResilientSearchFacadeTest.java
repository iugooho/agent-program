package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.travelagent.travelplanner.tool.application.CorrectionResult;
import com.travelagent.travelplanner.tool.application.PoiDetail;
import com.travelagent.travelplanner.tool.application.SearchFacade;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.travelagent.travelplanner.tool.application.Suggestion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ResilientSearchFacade}：ES 不可用时自动退回 MySQL 直连实现。
 */
class ResilientSearchFacadeTest {

    @Test
    @DisplayName("ES 不可用时所有调用都转给兜底实现")
    void fallsBackWhenPrimaryUnavailable() {
        StubFacade es = new StubFacade("es", false);
        StubFacade jdbc = new StubFacade("jdbc", true);
        ResilientSearchFacade facade = new ResilientSearchFacade(es, jdbc, 0L);

        SearchResult result = facade.searchAttractions(SearchQuery.of("西湖"));
        assertThat(result.hits()).extracting("title").containsExactly("jdbc:西湖");
        assertThat(facade.available()).isTrue();
        assertThat(facade.suggest("西", 5)).extracting(Suggestion::text).containsExactly("jdbc:西");
        assertThat(facade.correct("西胡").suggestion()).isEqualTo("jdbc:西胡");
        assertThat(facade.listCities(10)).extracting(SearchFacade.CityFacet::city).containsExactly("jdbc");
        assertThat(facade.semanticAvailable()).isFalse();
    }

    @Test
    @DisplayName("ES 健康时走 ES 实现，不触发兜底")
    void usesPrimaryWhenHealthy() {
        StubFacade es = new StubFacade("es", true);
        StubFacade jdbc = new StubFacade("jdbc", true);
        ResilientSearchFacade facade = new ResilientSearchFacade(es, jdbc, 0L);

        SearchResult result = facade.searchAttractions(SearchQuery.of("西湖"));
        assertThat(result.hits()).extracting("title").containsExactly("es:西湖");
        assertThat(facade.suggest("西", 5)).extracting(Suggestion::text).containsExactly("es:西");
        assertThat(facade.poiDetail(1)).isEqualTo(es.poiDetail(1));
    }

    @Test
    @DisplayName("健康探测结果在缓存期内复用，ES 掉线后最多延迟一个 TTL 才切换")
    void cachesHealthProbeWithinTtl() {
        StubFacade es = new StubFacade("es", true);
        StubFacade jdbc = new StubFacade("jdbc", true);
        ResilientSearchFacade facade = new ResilientSearchFacade(es, jdbc, 60_000L);

        facade.searchAttractions(SearchQuery.of("西湖"));
        es.setAvailable(false);
        facade.searchAttractions(SearchQuery.of("西湖"));
        assertThat(es.availableCalls).isEqualTo(1);

        ResilientSearchFacade uncached = new ResilientSearchFacade(es, jdbc, 0L);
        SearchResult result = uncached.searchAttractions(SearchQuery.of("西湖"));
        assertThat(result.hits()).extracting("title").containsExactly("jdbc:西湖");
    }

    @Test
    @DisplayName("首选实现探测抛异常时按不可用处理，不影响返回兜底结果")
    void treatsProbeExceptionAsUnavailable() {
        SearchFacade broken = new StubFacade("broken", true) {
            @Override
            public boolean available() {
                throw new IllegalStateException("connection refused");
            }
        };
        StubFacade jdbc = new StubFacade("jdbc", true);
        ResilientSearchFacade facade = new ResilientSearchFacade(broken, jdbc, 0L);

        assertThat(facade.searchAttractions(SearchQuery.of("西湖")).hits())
                .extracting("title").containsExactly("jdbc:西湖");
    }

    /**
     * 测试用检索实现：返回值都带名称前缀，便于断言走的是哪一个。
     */
    private static class StubFacade implements SearchFacade {
        private final String tag;
        private volatile boolean available;
        private int availableCalls;

        StubFacade(String tag, boolean available) {
            this.tag = tag;
            this.available = available;
        }

        void setAvailable(boolean available) {
            this.available = available;
        }

        @Override
        public boolean available() {
            availableCalls++;
            return available;
        }

        @Override
        public List<Suggestion> suggest(String fragment, int limit) {
            return List.of(new Suggestion(tag + ":" + fragment, "poi", 1, null));
        }

        @Override
        public SearchResult searchAttractions(SearchQuery query) {
            return new SearchResult(1, 1, 10,
                    List.of(new com.travelagent.travelplanner.tool.application.SearchHit(
                            1L, tag + ":" + query.keyword(), null, null, 1.0, Map.of(), null, false)));
        }

        @Override
        public PoiDetail poiDetail(long id) {
            return new PoiDetail(id, tag + ":" + id, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null);
        }

        @Override
        public boolean semanticAvailable() {
            return false;
        }

        @Override
        public CorrectionResult correct(String term) {
            return new CorrectionResult(term, true, tag + ":" + term, "exact");
        }

        @Override
        public List<CityFacet> listCities(int limit) {
            return List.of(new CityFacet(tag, 1));
        }
    }
}
