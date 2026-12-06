package com.travelagent.travelplanner.itinerary.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.TravelAgentService.PlanningResult;
import com.travelagent.travelplanner.itinerary.domain.SavedTravelPlan;
import com.travelagent.travelplanner.rbac.application.AuditTrail;
import com.travelagent.travelplanner.rbac.application.RbacDataScopeService;
import com.travelagent.travelplanner.rbac.domain.RbacDataScope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 持久化旅行计划并执行资源数据权限。 */
@Service
@SuppressWarnings("deprecation")
public class TravelPlanService {

    private final TravelPlanRepository repository;
    private final RbacDataScopeService dataScopeService;
    private final ObjectMapper objectMapper;
    private final AuditTrail auditTrail;

    /**
     * 创建旅行计划服务。
     *
     * @param repository 计划仓储
     * @param dataScopeService 数据范围服务
     * @param objectMapper JSON 工具
     * @param auditTrail 业务操作审计
     */
    public TravelPlanService(
            TravelPlanRepository repository,
            RbacDataScopeService dataScopeService,
            ObjectMapper objectMapper,
            AuditTrail auditTrail) {
        this.repository = repository;
        this.dataScopeService = dataScopeService;
        this.objectMapper = objectMapper;
        this.auditTrail = auditTrail;
    }

    /**
     * 保存旧版同步规划结果。
     *
     * @param userId 当前用户主键
     * @param result 规划结果
     * @return 保存后的计划
     * @deprecated 旧版同步入口仅保留兼容周期，新的规划结果由异步智能体链路写入。
     */
    @Deprecated(forRemoval = true)
    @Transactional
    public SavedTravelPlan save(long userId, PlanningResult result) {
        try {
            return repository.save(
                    userId,
                    dataScopeService.primaryDepartmentId(userId),
                    objectMapper.writeValueAsString(result.request()),
                    objectMapper.writeValueAsString(result.itinerary()),
                    result.mode());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("旅行计划 JSON 序列化失败", exception);
        }
    }

    /**
     * 查询当前用户可见计划。
     *
     * @param userId 用户主键
     * @return 可见计划
     */
    @Transactional(readOnly = true)
    public List<SavedTravelPlan> findVisible(long userId) {
        RbacDataScope scope = dataScopeService.resolve(userId);
        return repository.findVisible(
                userId,
                scope.allData(),
                scope.selfAllowed(),
                scope.departmentIds());
    }

    /**
     * 查询用户本人创建的计划，不受部门数据范围影响。
     *
     * @param userId 用户主键
     * @return 本人计划
     */
    @Transactional(readOnly = true)
    public List<SavedTravelPlan> findOwned(long userId) {
        return repository.findByOwner(userId);
    }

    /**
     * 查询可访问的单个计划。
     *
     * @param userId 当前用户主键
     * @param planId 计划主键
     * @return 计划
     */
    @Transactional(readOnly = true)
    public SavedTravelPlan requireVisible(long userId, long planId) {
        SavedTravelPlan plan = repository.findById(planId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "旅行计划不存在"));
        if (!dataScopeService.canAccess(userId, plan.ownerId(), plan.departmentId())) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "旅行计划不存在");
        }
        return plan;
    }

    /**
     * 删除可访问的计划。
     *
     * @param userId 当前用户主键
     * @param planId 计划主键
     */
    @Transactional
    public void delete(long userId, long planId) {
        SavedTravelPlan plan = requireVisible(userId, planId);
        repository.delete(planId);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("title", plan.itinerary() == null ? null : plan.itinerary().title());
        before.put("ownerId", plan.ownerId());
        before.put("departmentId", plan.departmentId());
        auditTrail.record("TRAVEL_PLAN", planId, "TRAVEL_PLAN_DELETE", before, null);
    }
}
