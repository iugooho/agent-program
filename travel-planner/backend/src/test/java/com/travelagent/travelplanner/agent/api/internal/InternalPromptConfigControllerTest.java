package com.travelagent.travelplanner.agent.api.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.Optional;

import com.travelagent.travelplanner.agent.application.PromptConfigService;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptConfigView;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptPublishCommand;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.support.WebMvcSecurityTestSupport;
/**
 * Prompt 内部接口的对外行为：读不到要回 404 与统一错误码，发布要把风格与说明透传。
 */
@WebMvcTest(InternalPromptConfigController.class)
@AutoConfigureMockMvc(addFilters = false)
class InternalPromptConfigControllerTest extends WebMvcSecurityTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PromptConfigService promptConfigService;

    @Test
    @DisplayName("读生效版本返回版本号与内容")
    void returnsActiveVersion() throws Exception {
        when(promptConfigService.active(eq("writer.system"), eq("family")))
                .thenReturn(Optional.of(view("writer.system", "family", 3, "你是一位亲子行程写手")));

        mockMvc.perform(get("/internal/v1/prompts/writer.system").param("style", "family"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.version").value(3))
                .andExpect(jsonPath("$.data.styleTag").value("family"))
                .andExpect(jsonPath("$.data.content").value("你是一位亲子行程写手"));
    }

    @Test
    @DisplayName("没有配置过的键返回 404 与统一错误码")
    void missingKeyReturnsNotFound() throws Exception {
        when(promptConfigService.active(eq("writer.system"), isNull())).thenReturn(Optional.empty());

        mockMvc.perform(get("/internal/v1/prompts/writer.system"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.RESOURCE_NOT_FOUND.code()));
    }

    @Test
    @DisplayName("发布新版本返回版本号")
    void publishReturnsNewVersion() throws Exception {
        when(promptConfigService.publish(eq("writer.system"), any(PromptPublishCommand.class)))
                .thenReturn(view("writer.system", "default", 2, "第二版"));

        mockMvc.perform(put("/internal/v1/prompts/writer.system")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"styleTag\":\"default\",\"content\":\"第二版\",\"auditLog\":\"改口吻\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.content").value("第二版"));
    }

    private PromptConfigView view(String key, String style, int version, String content) {
        return new PromptConfigView(key, style, version, content, "变更说明", "tester", LocalDateTime.now());
    }
}
