package com.travelagent.travelplanner.profile.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.profile.config.ProfileProperties;
import com.travelagent.travelplanner.profile.domain.InterestFeature;
import com.travelagent.travelplanner.profile.domain.ProfileRepository;
import com.travelagent.travelplanner.profile.domain.ProfileTargetType;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 画像读服务：时间衰减、标签排序与短缓存。 */
class UserPortraitServiceTest {

    private ProfileRepository repository;
    private UserPortraitService service;

    @BeforeEach
    void setUp() {
        repository = mock(ProfileRepository.class);
        ProfileProperties properties = new ProfileProperties(
                20, 500, 1.0, 10.0, 14.0, 5, 50, 20, Duration.ofSeconds(10));
        service = new UserPortraitService(repository, properties);
    }

    @Test
    @DisplayName("旧行为按半衰期衰减，排序会随之变化")
    void decaysOlderFeatures() {
        LocalDateTime now = LocalDateTime.now();
        when(repository.features(7L, 50)).thenReturn(List.of(
                feature("西湖", 10.0, now.minusDays(14)),
                feature("亚朵酒店", 8.0, now)));
        when(repository.countEvents(7L)).thenReturn(6);
        when(repository.countEventsSince(anyLong(), any())).thenReturn(4);
        when(repository.countByType(7L)).thenReturn(Map.of("LIKE", 3, "CLICK", 5));
        when(repository.lastEventAt(7L)).thenReturn(now);

        var profile = service.profile(7L);

        assertThat(profile.totalEvents()).isEqualTo(6);
        assertThat(profile.recent7dEvents()).isEqualTo(4);
        assertThat(profile.tags()).hasSize(2);
        assertThat(profile.tags().getFirst().name()).isEqualTo("亚朵酒店");
        assertThat(profile.tags().getFirst().percent()).isEqualTo(100);
        assertThat(profile.tags().get(1).name()).isEqualTo("西湖");
        assertThat(profile.tags().get(1).score()).isEqualTo(5.0);
        assertThat(profile.behaviors().getFirst().type()).isEqualTo("CLICK");
        assertThat(profile.behaviors().getFirst().count()).isEqualTo(5);
    }

    @Test
    @DisplayName("画像在缓存有效期内复用，失效后重新计算")
    void cachesProfileAndInvalidates() {
        when(repository.features(7L, 50)).thenReturn(List.of());
        when(repository.countEvents(7L)).thenReturn(0);
        when(repository.countEventsSince(anyLong(), any())).thenReturn(0);
        when(repository.countByType(7L)).thenReturn(Map.of());

        service.profile(7L);
        service.profile(7L);
        verify(repository, times(1)).countEvents(7L);

        service.invalidate(7L);
        service.profile(7L);
        verify(repository, times(2)).countEvents(7L);
    }

    private InterestFeature feature(String name, double score, LocalDateTime at) {
        return new InterestFeature(
                7L, ProfileTargetType.ATTRACTION, name, name, 1, 1, 0, 0, 60_000L, score, at);
    }
}
