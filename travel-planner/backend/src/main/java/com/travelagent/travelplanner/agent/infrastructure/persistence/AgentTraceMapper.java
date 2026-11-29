package com.travelagent.travelplanner.agent.infrastructure.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Mapper;

/**
 * {@code agent_traces} 的读写入口。
 *
 * <p>只继承 {@link BaseMapper}，不写自定义 SQL：轨迹表的查询条件都很简单，
 * 到真需要按 trip 聚合再补 XML，别提前抽象。</p>
 */
@Mapper
public interface AgentTraceMapper extends BaseMapper<AgentTraceRecord> {
}
