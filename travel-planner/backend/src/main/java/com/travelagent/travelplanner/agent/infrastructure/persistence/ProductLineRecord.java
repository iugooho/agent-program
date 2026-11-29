package com.travelagent.travelplanner.agent.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * {@code product_line} 的一行：一条可上架的线路产品。
 *
 * <p>只存"卖什么"：从哪出发、串哪几座城、几天、起步价、卖点。
 * 具体每天的安排由智能体按这条线路的骨架现算，不在表里存死，
 * 否则改一个有票没票就得改数据。</p>
 */
@TableName("product_line")
public class ProductLineRecord {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 对外编码，唯一，例如 cd-cq-gy-4d。 */
    private String code;

    /** 产品名。 */
    private String title;

    /** 出发地。 */
    private String origin;

    /** 城市串，逗号分隔，例如 重庆,贵阳。 */
    private String cities;

    /** 天数。 */
    private Integer days;

    /** 起步价（每人），示例报价。 */
    private BigDecimal price;

    /** 卖点，一句话。 */
    private String highlights;

    /** 状态：draft 草稿 / online 已上架 / offline 已下架。 */
    private String status;

    /** 变更说明。 */
    private String auditLog;

    /** 操作人。 */
    private String updateBy;

    /** 创建时间。 */
    private LocalDateTime createTime;

    /** 更新时间。 */
    private LocalDateTime updateTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    public String getCities() {
        return cities;
    }

    public void setCities(String cities) {
        this.cities = cities;
    }

    public Integer getDays() {
        return days;
    }

    public void setDays(Integer days) {
        this.days = days;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    public String getHighlights() {
        return highlights;
    }

    public void setHighlights(String highlights) {
        this.highlights = highlights;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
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
