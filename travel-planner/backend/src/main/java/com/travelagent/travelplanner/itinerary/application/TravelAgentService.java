package com.travelagent.travelplanner.itinerary.application;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.TravelDataGateway.TravelContext;
import com.travelagent.travelplanner.itinerary.domain.Itinerary;
import com.travelagent.travelplanner.itinerary.domain.TripRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** 旅行规划智能体：模型负责理解，工具负责事实，Java 负责计算和校验。 */
@Service
public class TravelAgentService {

    private final RequirementModel requirementModel;
    private final RuleBasedRequirementParser ruleBasedParser;
    private final TravelDataGateway travelDataGateway;
    private final ItineraryComposer itineraryComposer;
    private final ItineraryValidator itineraryValidator;

    /** 创建旅行规划智能体。 */
    public TravelAgentService(RequirementModel requirementModel, RuleBasedRequirementParser ruleBasedParser,
                              TravelDataGateway travelDataGateway, ItineraryComposer itineraryComposer,
                              ItineraryValidator itineraryValidator) {
        this.requirementModel = requirementModel;
        this.ruleBasedParser = ruleBasedParser;
        this.travelDataGateway = travelDataGateway;
        this.itineraryComposer = itineraryComposer;
        this.itineraryValidator = itineraryValidator;
    }

    /** 执行一次完整的同步规划。 */
    public PlanningResult plan(String message) {
        return plan(message, null);
    }

    /**
     * 执行一次完整的同步规划，并把工具调用记录绑定到发起人。
     *
     * @param message 自然语言旅行需求
     * @param userId 发起人主键；为空时工具层仍会执行，但调用记录无法归属到具体用户
     * @return 规划结果，带本次取数的工具调用主键
     */
    public PlanningResult plan(String message, Long userId) {
        if (message == null || message.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "请描述目的地、天数和旅行偏好");
        }
        Optional<TripRequest> modelRequest = requirementModel.extract(message);
        TripRequest request = modelRequest.orElseGet(() -> ruleBasedParser.parse(message));
        itineraryValidator.validateRequest(request);
        TravelContext context = travelDataGateway.collect(userId, request);
        Itinerary itinerary = itineraryComposer.compose(request, context);
        itineraryValidator.validateItinerary(request, itinerary);
        return new PlanningResult(request, itinerary,
                modelRequest.isPresent() ? "deepseek+java" : "rule+java", context.toolCallIds());
    }

    /**
     * 智能体执行结果。
     *
     * @param request 解析后的旅行需求
     * @param itinerary 行程方案
     * @param mode 生成模式
     * @param toolCallIds 本次取数产生的全部工具调用主键，未经过工具层时为空列表
     */
    public record PlanningResult(
            TripRequest request,
            Itinerary itinerary,
            String mode,
            List<Long> toolCallIds) {

        /** 规范化构造，保证列表非空。 */
        public PlanningResult {
            toolCallIds = toolCallIds == null ? List.of() : List.copyOf(toolCallIds);
        }

        /** 兼容不带工具调用的旧构造方式。 */
        public PlanningResult(TripRequest request, Itinerary itinerary, String mode) {
            this(request, itinerary, mode, List.of());
        }
    }
}
