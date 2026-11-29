package com.travelagent.travelplanner.agent.application.tool;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * 工具注册表：把所有 {@link ToolProvider} 按名字收进来。
 *
 * <p>现在仓库里还没有任何实现（景点、交通、住宿、餐饮、天气、距离矩阵、行程校验都归 D / E），
 * 因此注册表是空的，内部工具接口会对每次调用回 1002「工具未实现」——
 * 这是刻意的诚实：宁可让智能体把这个环节标成 degraded，也不要返回假数据。
 * D / E 把自己的实现声明成 {@code @Component} 并实现 {@link ToolProvider} 就会被自动收进来。</p>
 */
@Component
public class ToolProviderRegistry {

    private final List<ToolProvider> providers;

    /**
     * 构造注册表。
     *
     * @param providers Spring 收集到的全部工具实现，可以为空
     */
    public ToolProviderRegistry(List<ToolProvider> providers) {
        this.providers = providers == null ? List.of() : List.copyOf(providers);
    }

    /**
     * 按名字查工具。
     *
     * @param toolName 工具名
     * @return 工具实现，未注册时为空
     */
    public Optional<ToolProvider> find(String toolName) {
        return providers.stream().filter(provider -> provider.toolName().equals(toolName)).findFirst();
    }

    /**
     * 已注册的工具名，用于启动自检与调试接口。
     *
     * @return 工具名列表
     */
    public List<String> names() {
        return providers.stream().map(ToolProvider::toolName).sorted().toList();
    }
}
