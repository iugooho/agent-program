package com.travelagent.travelplanner.agent.application;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.travelagent.travelplanner.agent.infrastructure.persistence.ProductLineMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.ProductLineRecord;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 线路库：运营侧产品的建档、改价、上下架。
 *
 * <p>状态机只有三档，规则写死在这里，别让前端自己拼：</p>
 * <ul>
 *   <li>draft 草稿 → 可以改、可以删，不能对外；</li>
 *   <li>online 已上架 → 必须标题、城市、天数、价格齐全；</li>
 *   <li>offline 已下架 → 保留数据，可再次上架。</li>
 * </ul>
 *
 * <p>"上架"只改状态，不复制一份数据：同一编码永远只有一条线路，
 * 否则用户看到的报价和后台在改的报价会对不上。</p>
 */
@Service
public class ProductLineService {

    /** 允许的状态。 */
    public static final String DRAFT = "draft";

    /** 已上架。 */
    public static final String ONLINE = "online";

    /** 已下架。 */
    public static final String OFFLINE = "offline";

    private static final int MAX_CODE = 64;

    private static final int MAX_TITLE = 128;

    private static final int MAX_CITIES = 128;

    private static final int MAX_HIGHLIGHTS = 512;

    private final ProductLineMapper productLineMapper;

    /**
     * 构造服务。
     *
     * @param productLineMapper 线路表访问入口
     */
    public ProductLineService(ProductLineMapper productLineMapper) {
        this.productLineMapper = productLineMapper;
    }

    /**
     * 列表：默认按更新时间倒序，可按状态过滤。
     *
     * @param status 状态过滤，空则全部
     * @return 线路列表
     */
    public List<ProductLineView> list(String status) {
        QueryWrapper<ProductLineRecord> query = new QueryWrapper<>();
        String wanted = normalizeStatus(status, true);
        if (!wanted.isEmpty()) {
            query.eq("status", wanted);
        }
        query.orderByDesc("update_time").orderByDesc("id");
        List<ProductLineView> views = new ArrayList<>();
        for (ProductLineRecord record : productLineMapper.selectList(query)) {
            views.add(toView(record));
        }
        return views;
    }

    /**
     * 新建一条线路，初始为草稿。
     *
     * @param command 线路内容
     * @return 新建后的线路
     */
    @Transactional(rollbackFor = Exception.class)
    public ProductLineView create(ProductLineCommand command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "线路内容不能为空");
        }
        String code = cut(command.code(), MAX_CODE);
        if (code.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "线路编码不能为空");
        }
        Long exists = productLineMapper.selectCount(
                new QueryWrapper<ProductLineRecord>().eq("code", code));
        if (exists != null && exists > 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "线路编码已存在: " + code);
        }
        LocalDateTime now = LocalDateTime.now();
        ProductLineRecord record = new ProductLineRecord();
        record.setCode(code);
        record.setTitle(cut(command.title(), MAX_TITLE));
        record.setOrigin(cut(command.origin(), 32));
        record.setCities(cut(command.cities(), MAX_CITIES));
        record.setDays(command.days() == null ? 1 : command.days());
        record.setPrice(command.price() == null ? BigDecimal.ZERO : command.price());
        record.setHighlights(cut(command.highlights(), MAX_HIGHLIGHTS));
        // 新建一律草稿：上架要显式点一次，避免手滑把半成品放到线上
        record.setStatus(DRAFT);
        record.setAuditLog(cut(command.auditLog(), 512));
        record.setUpdateBy(cut(command.operator(), 64));
        record.setCreateTime(now);
        record.setUpdateTime(now);
        productLineMapper.insert(record);
        return toView(record);
    }

    /**
     * 修改一条线路的展示内容（不含状态）。
     *
     * @param id 线路主键
     * @param command 新内容
     * @return 修改后的线路
     */
    @Transactional(rollbackFor = Exception.class)
    public ProductLineView update(Long id, ProductLineCommand command) {
        ProductLineRecord record = mustFind(id);
        if (command == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "线路内容不能为空");
        }
        record.setTitle(cut(command.title(), MAX_TITLE));
        record.setOrigin(cut(command.origin(), 32));
        record.setCities(cut(command.cities(), MAX_CITIES));
        if (command.days() != null) {
            record.setDays(command.days());
        }
        if (command.price() != null) {
            record.setPrice(command.price());
        }
        record.setHighlights(cut(command.highlights(), MAX_HIGHLIGHTS));
        record.setAuditLog(cut(command.auditLog(), 512));
        record.setUpdateBy(cut(command.operator(), 64));
        record.setUpdateTime(LocalDateTime.now());
        if (ONLINE.equals(record.getStatus())) {
            validateForOnline(record);
        }
        productLineMapper.updateById(record);
        return toView(record);
    }

    /**
     * 上架 / 下架。
     *
     * @param id 线路主键
     * @param status 目标状态：online 或 offline
     * @param operator 操作人
     * @param auditLog 变更说明
     * @return 变更后的线路
     */
    @Transactional(rollbackFor = Exception.class)
    public ProductLineView changeStatus(Long id, String status, String operator, String auditLog) {
        ProductLineRecord record = mustFind(id);
        String target = normalizeStatus(status, false);
        if (ONLINE.equals(target)) {
            validateForOnline(record);
        }
        record.setStatus(target);
        record.setUpdateBy(cut(operator, 64));
        record.setAuditLog(cut(auditLog, 512));
        record.setUpdateTime(LocalDateTime.now());
        productLineMapper.updateById(record);
        return toView(record);
    }

    /**
     * 上架前的完整性校验：缺一项都不许上。
     *
     * @param record 待上架线路
     */
    private void validateForOnline(ProductLineRecord record) {
        if (record.getTitle() == null || record.getTitle().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "上架前要填线路名称");
        }
        if (record.getCities() == null || record.getCities().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "上架前要填途径城市");
        }
        if (record.getDays() == null || record.getDays() <= 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "上架前要填天数");
        }
        if (record.getPrice() == null || record.getPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "上架前要填起步价");
        }
    }

    /**
     * 按主键取一条，取不到直接报 404。
     *
     * @param id 主键
     * @return 实体
     */
    private ProductLineRecord mustFind(Long id) {
        if (id == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "线路 id 不能为空");
        }
        Optional<ProductLineRecord> found = Optional.ofNullable(productLineMapper.selectById(id));
        return found.orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                "线路不存在: " + id));
    }

    /**
     * 状态归一：非法值直接拒绝，不静默落成草稿。
     *
     * @param status 原始状态
     * @param allowEmpty 是否允许空（列表查询用）
     * @return 归一后的状态
     */
    private String normalizeStatus(String status, boolean allowEmpty) {
        if (status == null || status.isBlank()) {
            if (allowEmpty) {
                return "";
            }
            throw new BusinessException(ErrorCode.PARAM_INVALID, "状态不能为空");
        }
        String value = status.trim().toLowerCase(Locale.ROOT);
        if (!DRAFT.equals(value) && !ONLINE.equals(value) && !OFFLINE.equals(value)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "未知状态: " + status);
        }
        return value;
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
     * 实体转视图。
     *
     * @param record 实体
     * @return 视图
     */
    private ProductLineView toView(ProductLineRecord record) {
        return new ProductLineView(
                record.getId(),
                record.getCode(),
                record.getTitle() == null ? "" : record.getTitle(),
                record.getOrigin() == null ? "" : record.getOrigin(),
                record.getCities() == null ? "" : record.getCities(),
                record.getDays() == null ? 0 : record.getDays(),
                record.getPrice() == null ? BigDecimal.ZERO : record.getPrice(),
                record.getHighlights() == null ? "" : record.getHighlights(),
                record.getStatus() == null ? DRAFT : record.getStatus(),
                record.getAuditLog() == null ? "" : record.getAuditLog(),
                record.getUpdateBy() == null ? "" : record.getUpdateBy(),
                record.getUpdateTime());
    }

    /**
     * 新建/修改线路的入参。
     *
     * @param code 编码（仅新建时用）
     * @param title 名称
     * @param origin 出发地
     * @param cities 城市串
     * @param days 天数
     * @param price 起步价
     * @param highlights 卖点
     * @param auditLog 变更说明
     * @param operator 操作人
     */
    public record ProductLineCommand(
            @JsonProperty("code") String code,
            @JsonProperty("title") String title,
            @JsonProperty("origin") String origin,
            @JsonProperty("cities") String cities,
            @JsonProperty("days") Integer days,
            @JsonProperty("price") BigDecimal price,
            @JsonProperty("highlights") String highlights,
            @JsonProperty("auditLog") String auditLog,
            @JsonProperty("operator") String operator) {
    }

    /**
     * 对外视图。
     *
     * @param id 主键
     * @param code 编码
     * @param title 名称
     * @param origin 出发地
     * @param cities 城市串
     * @param days 天数
     * @param price 起步价
     * @param highlights 卖点
     * @param status 状态
     * @param auditLog 变更说明
     * @param updateBy 操作人
     * @param updateTime 更新时间
     */
    public record ProductLineView(
            @JsonProperty("id") Long id,
            @JsonProperty("code") String code,
            @JsonProperty("title") String title,
            @JsonProperty("origin") String origin,
            @JsonProperty("cities") String cities,
            @JsonProperty("days") int days,
            @JsonProperty("price") BigDecimal price,
            @JsonProperty("highlights") String highlights,
            @JsonProperty("status") String status,
            @JsonProperty("auditLog") String auditLog,
            @JsonProperty("updateBy") String updateBy,
            @JsonProperty("updateTime") LocalDateTime updateTime) {
    }

    /**
     * 上架/下架入参。
     *
     * @param status 目标状态
     * @param operator 操作人
     * @param auditLog 变更说明
     */
    public record ProductLineStatusCommand(
            @JsonProperty("status") String status,
            @JsonProperty("operator") String operator,
            @JsonProperty("auditLog") String auditLog) {
    }
}
