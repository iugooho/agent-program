package com.travelagent.travelplanner.admin.application;

import com.travelagent.travelplanner.admin.domain.AdminModels.AdminTrip;
import com.travelagent.travelplanner.admin.domain.AdminModels.AdminTripDetail;
import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 后台行程浏览：全站行程分页与单个行程报文查看。 */
@Service
public class AdminTripService {

    /** 单页最大条数。 */
    private static final int MAX_PAGE_SIZE = 100;

    private final AdminMapper adminMapper;

    /**
     * 创建行程浏览服务。
     *
     * @param adminMapper 后台 Mapper
     */
    public AdminTripService(AdminMapper adminMapper) {
        this.adminMapper = adminMapper;
    }

    /**
     * 分页查询全站行程。
     *
     * @param keyword 所属用户账号关键字，可为空
     * @param mode 生成模式过滤，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    @Transactional(readOnly = true)
    public PageResult<AdminTrip> page(String keyword, String mode, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        String safeKeyword = trimToNull(keyword);
        String safeMode = trimToNull(mode);
        List<AdminTrip> items = adminMapper.findTrips(
                safeKeyword, safeMode, safeSize, (safePage - 1) * safeSize);
        long total = adminMapper.countTrips(safeKeyword, safeMode);
        return new PageResult<>(items, total, safePage, safeSize);
    }

    /**
     * 读取单个行程的完整报文。
     *
     * @param tripId 行程主键
     * @return 行程详情
     */
    @Transactional(readOnly = true)
    public AdminTripDetail detail(long tripId) {
        AdminTripDetail detail = adminMapper.findTrip(tripId);
        if (detail == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return detail;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
