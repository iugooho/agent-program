package com.travelagent.travelplanner.tool.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.tool.application.CorrectionResult;
import com.travelagent.travelplanner.tool.application.PoiDetail;
import com.travelagent.travelplanner.tool.application.SearchFacade;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.travelagent.travelplanner.tool.application.Suggestion;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 全文检索接口：联想、搜索、纠错。数据源为独立库 sc_national_5a。
 *
 * <p>与 {@code ToolCatalogController} 的区别：那一组是「按条件取数据」的工具接口，
 * 这一组是面向搜索框的检索接口，返回高亮片段与相关性分数。</p>
 */
@RestController
@RequestMapping("/api/v1/search")
@Tag(name = "旅行检索-全文搜索与联想")
public class SearchController {

    private final SearchFacade searchFacade;
    private final AuthenticatedUserProvider userProvider;

    public SearchController(SearchFacade searchFacade, AuthenticatedUserProvider userProvider) {
        this.searchFacade = searchFacade;
        this.userProvider = userProvider;
    }

    /**
     * 联想提示。
     *
     * @param q     已输入的片段
     * @param limit 最多返回条数
     * @return 候选词列表
     */
    @GetMapping("/suggest")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "搜索联想提示", description = "支持中文前缀、拼音、拼音首字母")
    public ApiResponse<List<Suggestion>> suggest(
            @RequestParam("q") String q,
            @RequestParam(value = "limit", defaultValue = "10") int limit) {
        userProvider.require();
        return ApiResponse.ok(searchFacade.suggest(q, limit));
    }

    /**
     * 单条 POI 详情。
     *
     * <p>列表只带标题、城市、摘要这几个轻字段；用户点开卡片时才取完整介绍，
     * 避免每次搜索都把长文本搬一遍。</p>
     *
     * @param id 文档主键
     * @return 详情；不存在时返回 404
     */
    @GetMapping("/poi/{id}")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "POI 详情", description = "含完整介绍、地址、标签、经纬度与价格单位")
    public ApiResponse<PoiDetail> poiDetail(@PathVariable("id") long id) {
        userProvider.require();
        PoiDetail detail = searchFacade.poiDetail(id);
        if (detail == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该条目");
        }
        return ApiResponse.ok(detail);
    }

    /**
     * 景点全文检索。
     *
     * <p>错别字已串进主流程：关键词零命中时后端自动纠错并重检一次，
     * 结果里带 {@code corrected=true} 与 {@code correctedFrom/correctedTo}，
     * 前端据此提示「已按 X 搜索」，用户不用再手动点一次。</p>
     *
     * @param request 检索条件，{@code mode=semantic} 时走向量语义检索
     * @return 带高亮片段的命中
     */
    @PostMapping("/attractions")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "景点全文检索",
            description = "零命中自动纠错重检；mode=semantic 走 kNN 语义检索；关键词用 <em> 包裹")
    public ApiResponse<SearchResult> searchAttractions(@RequestBody SearchRequest request) {
        userProvider.require();
        SearchQuery query = request.toQuery();
        SearchResult result = query.isSemantic()
                ? searchFacade.semanticSearch(query)
                : searchFacade.searchAttractions(query);
        return ApiResponse.ok(result);
    }

    /**
     * 三类实体统一检索 / 浏览。
     *
     * <p>与 {@code /attractions} 的区别：多一个 {@code category} 参数，
     * 传 {@code attraction / restaurant / hotel} 只看某一类；
     * 不传则三类混排。{@code keyword} 为空时是「浏览」——按热度降序翻页，
     * 搜索页的三个 Tab 就靠它和关键词检索共用一条链路。</p>
     *
     * @param request 检索条件
     * @return 带高亮片段的命中
     */
    @PostMapping("/poi")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "三类实体检索（景点/餐厅/酒店）",
            description = "keyword 为空时按热度浏览；mode=semantic 走 kNN；category 为空则三类混排")
    public ApiResponse<SearchResult> searchPoi(@RequestBody SearchRequest request) {
        userProvider.require();
        SearchQuery query = request.toQuery();
        SearchResult result = query.isSemantic()
                ? searchFacade.semanticSearch(query)
                : searchFacade.searchPoi(query);
        return ApiResponse.ok(result);
    }

    /**
     * 类别分面：三类实体的条目数，供前端 Tab 显示「景点 4433」这类数字。
     *
     * @param city 可选城市过滤
     * @return 类别 → 数量
     */
    @GetMapping("/facets")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "类别分面", description = "返回景点/餐厅/酒店的条目数")
    public ApiResponse<java.util.Map<String, Long>> facets(
            @RequestParam(value = "city", required = false) String city) {
        userProvider.require();
        return ApiResponse.ok(searchFacade.categoryFacets(city));
    }

    /**
     * 拼写纠正。
     *
     * @param term 用户原始输入
     * @return 纠正结果
     */
    @GetMapping("/correct")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "拼写纠正", description = "原词无命中时给出模糊匹配到的最近景点名")
    public ApiResponse<CorrectionResult> correct(@RequestParam("term") String term) {
        userProvider.require();
        return ApiResponse.ok(searchFacade.correct(term));
    }

    /**
     * 城市候选列表，供搜索页的「城市」下拉使用。
     *
     * @param limit 最多返回城市数量
     * @return 城市 + 景区数量，按数量降序
     */
    @GetMapping("/cities")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "城市候选列表", description = "返回库中城市及其 5A 景区数量，供下拉选择")
    public ApiResponse<List<SearchFacade.CityFacet>> cities(
            @RequestParam(value = "limit", defaultValue = "60") int limit) {
        userProvider.require();
        return ApiResponse.ok(searchFacade.listCities(limit));
    }

    /**
     * 检索后端状态。
     *
     * @return 检索后端状态
     */
    @GetMapping("/status")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "检索后端状态", description = "5A 景区库不可达时 available=false")
    public ApiResponse<SearchStatus> status() {
        userProvider.require();
        return ApiResponse.ok(new SearchStatus(searchFacade.available(), searchFacade.semanticAvailable()));
    }

    /**
     * 检索后端状态响应。
     *
     * @param available         检索后端是否可用
     * @param semanticAvailable 语义（向量）检索是否可用
     */
    public record SearchStatus(boolean available, boolean semanticAvailable) {
    }

    /**
     * 检索请求体。
     *
     * @param keyword  关键词
     * @param city     城市
     * @param tags     标签
     * @param minPrice 最低价
     * @param maxPrice 最高价
     * @param page     页码
     * @param size     每页条数
     * @param mode     检索模式：lexical（关键词）/ semantic（语义向量）
     * @param category 实体类别：attraction / restaurant / hotel，空表示三类混排
     * @param cursor   深分页游标（上一页返回的 nextCursor），为空则按 page 做浅分页
     */
    public record SearchRequest(
            String keyword,
            String city,
            List<String> tags,
            Double minPrice,
            Double maxPrice,
            Integer page,
            Integer size,
            String mode,
            String category,
            String cursor) {

        /**
         * 转成领域查询对象。
         *
         * @return 检索条件
         */
        public SearchQuery toQuery() {
            return new SearchQuery(
                    keyword,
                    city,
                    tags == null ? List.of() : tags,
                    minPrice,
                    maxPrice,
                    page == null ? 1 : page,
                    size == null ? 10 : size,
                    mode,
                    category,
                    cursor);
        }
    }
}
