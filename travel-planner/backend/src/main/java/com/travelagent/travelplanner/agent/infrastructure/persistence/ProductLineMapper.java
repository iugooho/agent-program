package com.travelagent.travelplanner.agent.infrastructure.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Mapper;

/**
 * {@code product_line} 的访问入口。
 */
@Mapper
public interface ProductLineMapper extends BaseMapper<ProductLineRecord> {
}
