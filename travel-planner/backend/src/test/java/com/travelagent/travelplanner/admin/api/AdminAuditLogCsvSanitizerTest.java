package com.travelagent.travelplanner.admin.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** CSV 单元格转义的纯单元测试：重点验证公式注入字符被降级为文本。 */
class AdminAuditLogCsvSanitizerTest {

    @Test
    @DisplayName("以 =、+、-、@ 开头的单元格加单引号前缀，防止电子表格当公式执行")
    void neutralizesFormulaTriggers() {
        assertEquals("'=cmd|' /C calc'!A0", AdminAuditLogController.csv("=cmd|' /C calc'!A0"));
        assertEquals("'+1+2", AdminAuditLogController.csv("+1+2"));
        assertEquals("'-2+3", AdminAuditLogController.csv("-2+3"));
        assertEquals("'@SUM(1)", AdminAuditLogController.csv("@SUM(1)"));
        assertEquals("'\t=1", AdminAuditLogController.csv("\t=1"));
    }

    @Test
    @DisplayName("普通文本与空值原样输出，含逗号/引号/换行的字段仍正确加引号")
    void leavesPlainAndQuotes() {
        assertEquals("", AdminAuditLogController.csv(null));
        assertEquals("admin", AdminAuditLogController.csv("admin"));
        assertEquals("\"a,b\"", AdminAuditLogController.csv("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", AdminAuditLogController.csv("say \"hi\""));
    }
}
