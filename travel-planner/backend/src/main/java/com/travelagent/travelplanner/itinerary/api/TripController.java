package com.travelagent.travelplanner.itinerary.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.itinerary.application.TravelPlanService;
import com.travelagent.travelplanner.itinerary.domain.SavedTravelPlan;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 历史旅行计划查询与删除接口。 */
@RestController
@RequestMapping("/api/v1/trips")
public class TripController {

    private final TravelPlanService travelPlanService;
    private final AuthenticatedUserProvider currentUserProvider;

    public TripController(
            TravelPlanService travelPlanService,
            AuthenticatedUserProvider currentUserProvider) {
        this.travelPlanService = travelPlanService;
        this.currentUserProvider = currentUserProvider;
    }

    /** 查询当前用户可见的旅行计划。 */
    @GetMapping
    @PreAuthorize("hasAuthority('trip.read')")
    public ApiResponse<List<TravelPlanSummaryResponse>> list() {
        AuthenticatedUser user = currentUserProvider.require();
        List<TravelPlanSummaryResponse> plans = travelPlanService.findVisible(user.id())
                .stream()
                .map(TravelPlanSummaryResponse::from)
                .toList();
        return ApiResponse.ok(plans);
    }

    /** 查询单条旅行计划详情。 */
    @GetMapping("/{planId}")
    @PreAuthorize("hasAuthority('trip.read')")
    public ApiResponse<SavedTravelPlanResponse> detail(@PathVariable long planId) {
        AuthenticatedUser user = currentUserProvider.require();
        SavedTravelPlan plan = travelPlanService.requireVisible(user.id(), planId);
        return ApiResponse.ok(SavedTravelPlanResponse.from(plan));
    }

    /** 删除旅行计划。 */
    @DeleteMapping("/{planId}")
    @PreAuthorize("hasAuthority('trip.delete')")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable long planId) {
        AuthenticatedUser user = currentUserProvider.require();
        travelPlanService.delete(user.id(), planId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT)
                .body(ApiResponse.ok(null));
    }
}
