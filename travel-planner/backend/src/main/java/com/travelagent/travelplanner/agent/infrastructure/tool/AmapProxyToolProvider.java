package com.travelagent.travelplanner.agent.infrastructure.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.application.tool.ToolInvocation;
import com.travelagent.travelplanner.agent.application.tool.ToolProvider;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.infrastructure.tool.AmapClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 智能体访问高德接口的 Java 工具桥实现。 */
@Component
public class AmapProxyToolProvider implements ToolProvider {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final AmapClient amapClient;
    private final ObjectMapper objectMapper;

    /**
     * 创建高德代理工具。
     *
     * @param amapClient 高德客户端
     * @param objectMapper JSON 工具
     */
    public AmapProxyToolProvider(AmapClient amapClient, ObjectMapper objectMapper) {
        this.amapClient = amapClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public String toolName() {
        return "amap-proxy";
    }

    @Override
    public Map<String, Object> invoke(ToolInvocation invocation) {
        JsonNode args = invocation.args();
        if (args == null || !args.isObject()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "amap-proxy 缺少 args");
        }
        String path = args.path("path").asText("");
        Map<String, String> params = new LinkedHashMap<>();
        JsonNode rawParams = args.path("params");
        if (rawParams != null && rawParams.isObject()) {
            rawParams.properties().forEach(entry -> {
                if (!entry.getValue().isNull()) {
                    params.put(entry.getKey(), entry.getValue().asText());
                }
            });
        }
        try {
            JsonNode response = amapClient.proxy(path, params);
            if (response == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "高德返回空响应");
            }
            return objectMapper.convertValue(response, MAP_TYPE);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, exception.getMessage());
        } catch (IllegalStateException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, exception.getMessage());
        }
    }
}
