package com.travelagent.travelplanner.agent.application;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AdminPromptConfigMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AdminPromptConfigRecord;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prompt 配置的版本管理与读取。
 *
 * <p>发布不是覆盖，而是"停用旧版本 + 插入新版本"，一次事务完成：中间挂了不会出现
 * "两个版本同时生效"或"一个都没生效"。读取方永远只拿 {@code is_active=1} 的最新一版。</p>
 *
 * <p>生效粒度是"下一次调用"：智能体侧按 run 拉一次 Prompt，正在跑的那次不会中途换模板，
 * 否则同一份行程前半段和后半段的风格会打架。</p>
 */
@Service
public class PromptConfigService {

    /** 未指定风格时的默认标签。 */
    public static final String DEFAULT_STYLE = "default";

    /** config_key 列宽。 */
    private static final int MAX_KEY_LEN = 64;

    /** style_tag 列宽。 */
    private static final int MAX_STYLE_LEN = 32;

    /** 模板最大长度，与 TEXT 列相比留足余量。 */
    private static final int MAX_TEMPLATE_LEN = 20_000;

    /** audit_log 列宽。 */
    private static final int MAX_AUDIT_LEN = 512;

    /** update_by 列宽。 */
    private static final int MAX_OPERATOR_LEN = 64;

    private final AdminPromptConfigMapper promptConfigMapper;

    /**
     * 构造服务。
     *
     * @param promptConfigMapper 配置表访问入口
     */
    public PromptConfigService(AdminPromptConfigMapper promptConfigMapper) {
        this.promptConfigMapper = promptConfigMapper;
    }

    /**
     * 取某键当前生效的版本（默认风格）。
     *
     * @param configKey Prompt 键
     * @return 生效版本；没有配置时为空
     */
    public Optional<PromptConfigView> active(String configKey) {
        return active(configKey, DEFAULT_STYLE);
    }

    /**
     * 取某键在指定风格下当前生效的版本。
     *
     * <p>找不到就回空，交给调用方用内置模板兜底——配置中心挂了不该让整条链路停摆。</p>
     *
     * @param configKey Prompt 键
     * @param styleTag 风格标签
     * @return 生效版本；没有配置时为空
     */
    public Optional<PromptConfigView> active(String configKey, String styleTag) {
        String style = normalizeStyle(styleTag);
        List<AdminPromptConfigRecord> rows = promptConfigMapper.selectList(
                new QueryWrapper<AdminPromptConfigRecord>()
                        .eq("config_key", configKey)
                        .eq("style_tag", style)
                        .eq("is_active", 1)
                        .orderByDesc("version"));
        return rows.isEmpty() ? Optional.empty() : Optional.of(toView(rows.get(0)));
    }

    /**
     * 列出当前生效的全部话术配置，按键与风格排序。
     *
     * <p>后台页面要先知道"有哪些键"，才能选着改；没有这条接口时前端只能写死键名，
     * 加一个键就得发一次前端版本。</p>
     *
     * @return 生效版本列表
     */
    public List<PromptConfigView> listActive() {
        List<AdminPromptConfigRecord> rows = promptConfigMapper.selectList(
                new QueryWrapper<AdminPromptConfigRecord>()
                        .eq("is_active", 1)
                        .orderByAsc("config_key")
                        .orderByAsc("style_tag"));
        return rows.stream().map(this::toView).toList();
    }

    /**
     * 发布一个新版本：旧版本停用，新版本置为生效。
     *
     * @param configKey Prompt 键
     * @param command 发布内容
     * @return 新版本视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PromptConfigView publish(String configKey, PromptPublishCommand command) {
        if (configKey == null || configKey.isBlank() || configKey.length() > MAX_KEY_LEN) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "configKey 非法");
        }
        if (command == null || command.content() == null || command.content().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "Prompt 内容不能为空");
        }
        if (command.content().length() > MAX_TEMPLATE_LEN) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "Prompt 超过 20000 字符上限");
        }
        String style = normalizeStyle(command.styleTag());
        LocalDateTime now = LocalDateTime.now();

        List<AdminPromptConfigRecord> history = promptConfigMapper.selectList(
                new QueryWrapper<AdminPromptConfigRecord>()
                        .eq("config_key", configKey)
                        .eq("style_tag", style));
        int nextVersion = history.stream()
                .map(AdminPromptConfigRecord::getVersion)
                .filter(value -> value != null)
                .max(Comparator.naturalOrder())
                .orElse(0) + 1;

        if (!history.isEmpty()) {
            // update_time 不是 ON UPDATE 列，跨库都靠显式赋值，别指望数据库
            promptConfigMapper.update(null, new UpdateWrapper<AdminPromptConfigRecord>()
                    .eq("config_key", configKey)
                    .eq("style_tag", style)
                    .set("is_active", 0)
                    .set("update_time", now));
        }

        AdminPromptConfigRecord created = new AdminPromptConfigRecord();
        created.setConfigKey(configKey);
        created.setStyleTag(style);
        created.setPromptTemplate(command.content());
        created.setVersion(nextVersion);
        created.setIsActive(1);
        created.setAuditLog(cut(command.auditLog(), MAX_AUDIT_LEN));
        created.setUpdateBy(cut(command.operator(), MAX_OPERATOR_LEN));
        created.setCreateTime(now);
        created.setUpdateTime(now);
        promptConfigMapper.insert(created);

        return toView(created);
    }

    /**
     * 风格标签归一：空值落 default，超长直接截断。
     *
     * @param styleTag 原始标签
     * @return 可用标签
     */
    private String normalizeStyle(String styleTag) {
        if (styleTag == null || styleTag.isBlank()) {
            return DEFAULT_STYLE;
        }
        String trimmed = styleTag.trim();
        return trimmed.length() > MAX_STYLE_LEN ? trimmed.substring(0, MAX_STYLE_LEN) : trimmed;
    }

    /**
     * 实体转对外视图，顺手把 null 归一，免得前端处理三种空值。
     *
     * @param record 实体
     * @return 视图
     */
    private PromptConfigView toView(AdminPromptConfigRecord record) {
        return new PromptConfigView(
                record.getConfigKey(),
                record.getStyleTag(),
                record.getVersion() == null ? 0 : record.getVersion(),
                record.getPromptTemplate(),
                record.getAuditLog() == null ? "" : record.getAuditLog(),
                record.getUpdateBy() == null ? "" : record.getUpdateBy(),
                record.getUpdateTime());
    }

    /**
     * 安全截断。
     *
     * @param value 原文
     * @param max 上限
     * @return 截断后的文本
     */
    private String cut(String value, int max) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    /**
     * 发布命令。
     *
     * @param styleTag 风格标签
     * @param content 模板正文
     * @param auditLog 变更说明
     * @param operator 操作人
     */
    public record PromptPublishCommand(
            @JsonProperty("styleTag") String styleTag,
            @JsonProperty("content") String content,
            @JsonProperty("auditLog") String auditLog,
            @JsonProperty("operator") String operator) {
    }

    /**
     * 对外视图：只暴露"是什么版本、内容、谁改的"，不暴露主键等库内细节。
     *
     * @param configKey Prompt 键
     * @param styleTag 风格标签
     * @param version 版本号
     * @param content 模板正文
     * @param auditLog 变更说明
     * @param updateBy 操作人
     * @param updateTime 更新时间
     */
    public record PromptConfigView(
            @JsonProperty("configKey") String configKey,
            @JsonProperty("styleTag") String styleTag,
            @JsonProperty("version") int version,
            @JsonProperty("content") String content,
            @JsonProperty("auditLog") String auditLog,
            @JsonProperty("updateBy") String updateBy,
            @JsonProperty("updateTime") LocalDateTime updateTime) {
    }
}
