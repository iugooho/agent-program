package com.travelagent.travelplanner.chat.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 进度快照的推导规则：阶段顺序、百分比与终态。 */
class PlanningProgressTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 10, 0);

    @Test
    @DisplayName("进行中的首个阶段按半阶段计入进度，其余阶段保持等待")
    void runningFirstStageCountsAsHalfStage() {
        PlanningProgress progress = PlanningProgress.of(
                7L, PlanningStage.REQUEST_PARSING, PlanningStatus.RUNNING, "解析中", NOW);

        assertThat(progress.percent()).isEqualTo(7);
        assertThat(progress.stages()).hasSize(7);
        assertThat(progress.stages().getFirst().status()).isEqualTo(PlanningStatus.RUNNING);
        assertThat(progress.stages().get(1).status()).isEqualTo(PlanningStatus.WAITING);
    }

    @Test
    @DisplayName("解析完成后前一阶段标记完成，当前阶段为等待")
    void parsedStageMarksPreviousCompleted() {
        PlanningProgress progress = PlanningProgress.of(
                7L, PlanningStage.TRANSPORT, PlanningStatus.WAITING, "等待编排", NOW);

        assertThat(progress.percent()).isEqualTo(14);
        assertThat(progress.stages().getFirst().status()).isEqualTo(PlanningStatus.COMPLETED);
        assertThat(progress.stages().get(1).status()).isEqualTo(PlanningStatus.WAITING);
        assertThat(progress.status().terminal()).isFalse();
    }

    @Test
    @DisplayName("最后一个阶段完成时进度为 100% 且进入终态")
    void completedStageReachesHundredPercent() {
        PlanningProgress progress = PlanningProgress.of(
                7L, PlanningStage.COMPLETED, PlanningStatus.COMPLETED, "完成", NOW);

        assertThat(progress.percent()).isEqualTo(100);
        assertThat(progress.stages()).allMatch(
                stage -> stage.status() == PlanningStatus.COMPLETED);
        assertThat(progress.status().terminal()).isTrue();
    }
}
