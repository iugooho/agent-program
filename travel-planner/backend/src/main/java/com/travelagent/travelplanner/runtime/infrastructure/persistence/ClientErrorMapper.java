package com.travelagent.travelplanner.runtime.infrastructure.persistence;

import java.time.LocalDateTime;

import com.travelagent.travelplanner.runtime.domain.ClientErrorReport;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 浏览器错误的读写。
 *
 * <p>只有插入和「这一分钟已经收了多少条」两个动作：错误报表按时间倒序翻页属于后台排障
 * 场景，等真做那个页面时再补查询，现在不预先写没人用的 SQL。</p>
 */
@Mapper
public interface ClientErrorMapper {

    /**
     * 插入一条错误。
     *
     * @param report 已脱敏的错误内容
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO client_errors (user_id, kind, message, source, stack, route, line_no, column_no, client_time)
            VALUES (#{r.userId}, #{r.kind}, #{r.message}, #{r.source}, #{r.stack}, #{r.route},
                    #{r.line}, #{r.column}, #{r.clientTime})
            """)
    int insert(@Param("r") ClientErrorReport report);

    /**
     * 统计某个用户在给定时间之后上报的条数，用于限流。
     *
     * @param userId 用户主键
     * @param since 起始时间
     * @return 条数
     */
    @Select("""
            SELECT COUNT(*) FROM client_errors
            WHERE user_id = #{userId} AND create_time >= #{since}
            """)
    long countSince(@Param("userId") long userId, @Param("since") LocalDateTime since);
}
