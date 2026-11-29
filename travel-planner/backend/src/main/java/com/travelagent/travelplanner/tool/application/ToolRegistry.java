package com.travelagent.travelplanner.tool.application;

import com.travelagent.travelplanner.domain.tool.TravelTool;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 工具注册表。
 *
 * <p>启动时把容器里所有 {@link TravelTool} 实现按 {@link TravelTool#name()} 收进一张表。
 * Agent 编排只依赖名称查找，不注入具体实现类，新增工具不需要改编排代码。
 * 重复名称视为配置错误，启动即失败，避免运行期才发现取到了错误的工具。</p>
 */
@Component
public class ToolRegistry {

    private final Map<String, TravelTool<?, ?>> tools;

    /**
     * 构造注册表。
     *
     * @param toolList 容器中全部工具实现
     */
    public ToolRegistry(List<TravelTool<?, ?>> toolList) {
        Map<String, TravelTool<?, ?>> map = new HashMap<>();
        for (TravelTool<?, ?> tool : toolList) {
            TravelTool<?, ?> previous = map.put(tool.name(), tool);
            if (previous != null) {
                throw new IllegalStateException("工具名称重复注册: " + tool.name());
            }
        }
        this.tools = Map.copyOf(map);
    }

    /**
     * 按名称取工具。
     *
     * @param name 工具名
     * @return 工具实现
     */
    public Optional<TravelTool<?, ?>> find(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    /**
     * 判断工具是否已注册。
     *
     * @param name 工具名
     * @return 已注册返回 true
     */
    public boolean contains(String name) {
        return tools.containsKey(name);
    }

    /**
     * 已注册的工具名集合。
     *
     * @return 不可变集合
     */
    public Set<String> names() {
        return tools.keySet();
    }

    /**
     * 工具数量。
     *
     * @return 已注册数量
     */
    public int size() {
        return tools.size();
    }
}
