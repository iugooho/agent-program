package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;

import com.travelagent.travelplanner.TravelPlannerApplication;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptConfigView;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptPublishCommand;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prompt 版本管理落在真库（H2 / MySQL 兼容模式）上跑一遍。
 *
 * <p>为什么不只 mock：这条链路的正确性全靠 SQL——"停用旧版"和"取最新生效版"两个条件写错，
 * mock 永远发现不了。用 {@code @Transactional} 让每个用例回滚，不给别的测试留脏数据。</p>
 */
@SpringBootTest(classes = TravelPlannerApplication.class)
@Transactional
class PromptConfigServiceTest {

    @Autowired
    private PromptConfigService promptConfigService;

    @Test
    @DisplayName("首次发布是 version 1，读回来就是它")
    void publishFirstVersion() {
        PromptConfigView view = promptConfigService.publish("test.first",
                command("你是行程写手", "首次建立"));

        assertThat(view.version()).isEqualTo(1);
        assertThat(view.content()).isEqualTo("你是行程写手");
        Optional<PromptConfigView> active = promptConfigService.active("test.first");
        assertThat(active).isPresent();
        assertThat(active.get().content()).isEqualTo("你是行程写手");
    }

    @Test
    @DisplayName("再次发布递增版本，旧版本被停用")
    void publishSecondVersionDeactivatesOld() {
        promptConfigService.publish("test.second", command("第一版", "试验"));
        PromptConfigView latest = promptConfigService.publish("test.second", command("第二版", "改口吻"));

        assertThat(latest.version()).isEqualTo(2);
        assertThat(promptConfigService.active("test.second")).get()
                .extracting(PromptConfigView::content).isEqualTo("第二版");
        assertThat(promptConfigService.active("test.second")).get()
                .extracting(PromptConfigView::version).isEqualTo(2);
    }

    @Test
    @DisplayName("风格标签各自独立版本，互不影响")
    void stylesHaveOwnVersions() {
        promptConfigService.publish("test.style", command("默认版", "baseline"));
        promptConfigService.publish("test.style",
                new PromptPublishCommand("family", "亲子版", "加亲子口吻", "tester"));

        assertThat(promptConfigService.active("test.style")).get()
                .extracting(PromptConfigView::content).isEqualTo("默认版");
        assertThat(promptConfigService.active("test.style", "family")).get()
                .extracting(PromptConfigView::content).isEqualTo("亲子版");
    }

    @Test
    @DisplayName("没配置过的键返回空，交给内置模板兜底")
    void unknownKeyIsEmpty() {
        assertThat(promptConfigService.active("test.never.exists")).isEmpty();
    }

    @Test
    @DisplayName("空内容被参数校验挡在入库之前")
    void blankContentRejected() {
        assertThatThrownBy(() -> promptConfigService.publish("test.blank", command("  ", "空")))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo(ErrorCode.PARAM_INVALID));
    }

    private PromptPublishCommand command(String content, String auditLog) {
        return new PromptPublishCommand(null, content, auditLog, "tester");
    }
}
