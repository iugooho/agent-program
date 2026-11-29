package com.travelagent.travelplanner.agent.infrastructure.persistence;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * {@code admin_prompt_config} 的一行：某个 Prompt 键在某个风格下的一个版本。
 *
 * <p>版本化而不是直接覆盖：出问题时能一眼看到"是哪一版 Prompt 让输出变差的"，
 * 回滚也只是把 {@code is_active} 挪回上一版。同一 {@code (config_key, style_tag, version)}
 * 唯一，避免并发发布撞出两条同版本。</p>
 */
@TableName("admin_prompt_config")
public class AdminPromptConfigRecord {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** Prompt 键，例如 writer.system。 */
    private String configKey;

    /** 风格标签，例如 default / family / food。 */
    private String styleTag;

    /** 模板正文。 */
    private String promptTemplate;

    /** 版本号，从 1 递增。 */
    private Integer version;

    /** 是否生效：1 生效，0 历史版本。 */
    private Integer isActive;

    /** 变更说明，给下一个人看"为什么改"。 */
    private String auditLog;

    /** 操作人。 */
    private String updateBy;

    /** 创建时间，由数据库默认值填充。 */
    private LocalDateTime createTime;

    /** 更新时间。 */
    private LocalDateTime updateTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getConfigKey() {
        return configKey;
    }

    public void setConfigKey(String configKey) {
        this.configKey = configKey;
    }

    public String getStyleTag() {
        return styleTag;
    }

    public void setStyleTag(String styleTag) {
        this.styleTag = styleTag;
    }

    public String getPromptTemplate() {
        return promptTemplate;
    }

    public void setPromptTemplate(String promptTemplate) {
        this.promptTemplate = promptTemplate;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public Integer getIsActive() {
        return isActive;
    }

    public void setIsActive(Integer isActive) {
        this.isActive = isActive;
    }

    public String getAuditLog() {
        return auditLog;
    }

    public void setAuditLog(String auditLog) {
        this.auditLog = auditLog;
    }

    public String getUpdateBy() {
        return updateBy;
    }

    public void setUpdateBy(String updateBy) {
        this.updateBy = updateBy;
    }

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }

    public LocalDateTime getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(LocalDateTime updateTime) {
        this.updateTime = updateTime;
    }
}
