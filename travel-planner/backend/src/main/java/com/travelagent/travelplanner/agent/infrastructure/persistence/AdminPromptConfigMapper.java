package com.travelagent.travelplanner.agent.infrastructure.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Mapper;

/**
 * {@code admin_prompt_config} 的读写入口。
 *
 * <p>版本递增、停用旧版这些逻辑放在应用服务里用 {@code QueryWrapper} 拼，
 * 不写 XML：条件只有"同键同风格"和"取最新一版"两个，写进 SQL 反而更难读。</p>
 */
@Mapper
public interface AdminPromptConfigMapper extends BaseMapper<AdminPromptConfigRecord> {
}
