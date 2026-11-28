package com.travelagent.travelplanner.itinerary.application;

import com.travelagent.travelplanner.itinerary.domain.ToolEvidence;
import com.travelagent.travelplanner.itinerary.domain.TripRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 旅行事实数据端口，第一版由高德和和风天气实现。 */
public interface TravelDataGateway {

    /** 收集景点、天气和数据来源。 */
    TravelContext collect(TripRequest request);

    /**
     * 收集景点、天气和数据来源，并把工具调用记录归属到发起人。
     *
     * <p>默认实现忽略 {@code userId}，只有真正调用工具层的实现才会用到它。</p>
     *
     * @param userId 发起人主键，可为空
     * @param request 旅行需求
     * @return 规范化事实
     */
    default TravelContext collect(Long userId, TripRequest request) {
        return collect(request);
    }

    /**
     * 规划所需的规范化事实。
     *
     * <p>{@code toolCallIds} 是本次取数产生的全部工具调用主键（一次规划会查景点和天气，
     * 是两个独立调用）。行程保存后要逐条关联到行程上，否则
     * {@code /api/v1/trips/{tripId}/sources} 只会有一半证据——
     * 《需求文档》要求"tool_calls 与 source_evidences 与业务操作同事务提交，保证可审计"。</p>
     *
     * @param attractions 景点事实
     * @param weather 天气事实
     * @param evidences 数据来源说明
     * @param warnings 降级与提示
     * @param toolCallIds 本次取数的全部工具调用主键，未经过工具层时为空
     */
    record TravelContext(
            List<AttractionFact> attractions,
            List<WeatherFact> weather,
            List<ToolEvidence> evidences,
            List<String> warnings,
            List<Long> toolCallIds) {

        /** 规范化构造，保证列表非空。 */
        public TravelContext {
            toolCallIds = toolCallIds == null ? List.of() : List.copyOf(toolCallIds);
        }

        /** 兼容只给四段事实的旧调用方，此时没有可关联的工具调用。 */
        public TravelContext(
                List<AttractionFact> attractions,
                List<WeatherFact> weather,
                List<ToolEvidence> evidences,
                List<String> warnings) {
            this(attractions, weather, evidences, warnings, List.of());
        }
    }

    /** 景点事实。 */
    record AttractionFact(
            String city,
            String name,
            String category,
            String address,
            BigDecimal estimatedCost) {
    }

    /** 天气事实。 */
    record WeatherFact(
            LocalDate date,
            String summary,
            String temperature,
            boolean outdoorFriendly) {
    }
}
