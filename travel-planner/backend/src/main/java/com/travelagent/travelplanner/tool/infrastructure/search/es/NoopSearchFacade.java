package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.travelagent.travelplanner.tool.application.CorrectionResult;
import com.travelagent.travelplanner.tool.application.SearchFacade;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.travelagent.travelplanner.tool.application.Suggestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * ES 检索的降级实现：ES 不可用或未启用时使用。
 *
 * <p>返回空结果而不是抛异常，保证：
 * ① 没装 ES 的环境能正常启动；
 * ② 前端搜索框在 ES 挂掉时展示「暂无结果」而不是 500。</p>
 */
public class NoopSearchFacade implements SearchFacade {

    private static final Logger log = LoggerFactory.getLogger(NoopSearchFacade.class);

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public List<Suggestion> suggest(String fragment, int limit) {
        log.debug("ES 未启用，联想降级为空: fragment={}", fragment);
        return List.of();
    }

    @Override
    public SearchResult searchAttractions(SearchQuery query) {
        return SearchResult.empty(query.page(), query.size());
    }

    @Override
    public CorrectionResult correct(String term) {
        return CorrectionResult.unchanged(term);
    }
}
