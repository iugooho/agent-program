package com.travelagent.travelplanner.itinerary.api.trip;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryApplicationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 分享页接口：按分享令牌读取只读行程快照。
 *
 * <p>当前实现要求访问者已登录；若产品上需要匿名可读，还需要在安全配置的公开白名单里追加
 * {@code GET /api/v1/share/**}。</p>
 */
@RestController
@RequestMapping("/api/v1/share")
@Tag(name = "行程分享")
public class ShareController {

    private final ItineraryApplicationService itineraryService;

    /**
     * 创建分享控制器。
     *
     * @param itineraryService 行程应用服务
     */
    public ShareController(ItineraryApplicationService itineraryService) {
        this.itineraryService = itineraryService;
    }

    /**
     * 读取分享行程快照。
     *
     * @param token 分享令牌
     * @return 行程详情
     */
    @GetMapping("/{token}")
    @Operation(summary = "读取分享行程")
    public ApiResponse<ItineraryDetailResponse> shared(@PathVariable String token) {
        return ApiResponse.ok(ItineraryApiMapper.toDetail(itineraryService.shared(token)));
    }
}
