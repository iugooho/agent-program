package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.travelagent.travelplanner.tool.application.CorrectionResult;
import com.travelagent.travelplanner.tool.application.PoiDetail;
import com.travelagent.travelplanner.tool.application.SearchFacade;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.travelagent.travelplanner.tool.application.Suggestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * ES 检索的可用性兜底。
 *
 * <p>ES 开关打开（{@code app.search.es.enabled=true}）但实例未启动、网络不通或集群不健康时，
 * 自动把请求转给 MySQL 直连实现（{@code JdbcTravelSearchFacade}）：关键词检索、联想、
 * 纠错、城市下拉照常工作，只有向量语义检索降级为词典意图扩展。这样 ES 只是「可选增强」，
 * 缺少 ES / 向量服务时检索页不会变成空结果。</p>
 *
 * <p>健康探测结果缓存 {@value #DEFAULT_PROBE_TTL_MS} 毫秒，避免每个请求都打一次
 * {@code /_cluster/health}。</p>
 */
public class ResilientSearchFacade implements SearchFacade {
    private static final Logger log = LoggerFactory.getLogger(ResilientSearchFacade.class);

    /** 健康探测缓存时长（毫秒）。 */
    static final long DEFAULT_PROBE_TTL_MS = 10_000L;

    /** 首选实现（通常是 ES）。 */
    private final SearchFacade primary;
    /** 兜底实现（MySQL 直连）。 */
    private final SearchFacade fallback;
    /** 健康探测缓存时长。 */
    private final long probeTtlMs;
    /** 上次探测结果：首选实现是否健康。 */
    private volatile boolean primaryHealthy = true;
    /** 上次探测时间戳；{@link Long#MIN_VALUE} 表示尚未探测。 */
    private volatile long lastProbeAt = Long.MIN_VALUE;

    /**
     * 构造。
     *
     * @param primary  首选实现（ES）
     * @param fallback 兜底实现（MySQL 直连）
     */
    public ResilientSearchFacade(SearchFacade primary, SearchFacade fallback) {
        this(primary, fallback, DEFAULT_PROBE_TTL_MS);
    }

    /**
     * 构造（可指定探测缓存时长，便于测试）。
     *
     * @param primary   首选实现
     * @param fallback  兜底实现
     * @param probeTtlMs 健康探测缓存时长，毫秒
     */
    ResilientSearchFacade(SearchFacade primary, SearchFacade fallback, long probeTtlMs) {
        if (primary == null) {
            throw new IllegalArgumentException("primary 不能为空");
        }
        if (fallback == null) {
            throw new IllegalArgumentException("fallback 不能为空");
        }
        this.primary = primary;
        this.fallback = fallback;
        this.probeTtlMs = Math.max(probeTtlMs, 0L);
    }

    /**
     * 选出当前实际使用的实现：首选健康时用首选，否则用兜底。
     *
     * @return 本次请求要调用的实现
     */
    private SearchFacade active() {
        long now = System.currentTimeMillis();
        if (lastProbeAt == Long.MIN_VALUE || now - lastProbeAt >= probeTtlMs) {
            boolean healthy;
            try {
                healthy = primary.available();
            } catch (RuntimeException ex) {
                log.warn("ES 健康探测异常，按不可用处理: {}", ex.getMessage());
                healthy = false;
            }
            if (healthy != primaryHealthy) {
                log.warn("检索后端健康状态变化: esHealthy={}，{}", healthy,
                        healthy ? "切回 ES" : "切换为 MySQL 直连兜底");
            }
            primaryHealthy = healthy;
            lastProbeAt = now;
        }
        return primaryHealthy ? primary : fallback;
    }

    @Override
    public boolean available() {
        return active().available();
    }

    @Override
    public List<Suggestion> suggest(String fragment, int limit) {
        return active().suggest(fragment, limit);
    }

    @Override
    public SearchResult searchAttractions(SearchQuery query) {
        return active().searchAttractions(query);
    }

    @Override
    public SearchResult searchPoi(SearchQuery query) {
        return active().searchPoi(query);
    }

    @Override
    public Map<String, Long> categoryFacets(String city) {
        return active().categoryFacets(city);
    }

    @Override
    public PoiDetail poiDetail(long id) {
        return active().poiDetail(id);
    }

    @Override
    public SearchResult semanticSearch(SearchQuery query) {
        return active().semanticSearch(query);
    }

    @Override
    public boolean semanticAvailable() {
        return active().semanticAvailable();
    }

    @Override
    public CorrectionResult correct(String term) {
        return active().correct(term);
    }

    @Override
    public List<CityFacet> listCities(int limit) {
        return active().listCities(limit);
    }
}
