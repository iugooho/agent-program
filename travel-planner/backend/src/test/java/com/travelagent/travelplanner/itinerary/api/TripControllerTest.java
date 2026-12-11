package com.travelagent.travelplanner.itinerary.api;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.itinerary.application.TravelPlanService;
import com.travelagent.travelplanner.support.WebMvcSecurityTestSupport;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 历史旅行计划查询接口的 MockMvc 测试。 */
@WebMvcTest(TripController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(AuthenticatedUserProvider.class)
class TripControllerTest extends WebMvcSecurityTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TravelPlanService travelPlanService;

    @Test
    @DisplayName("GET /api/v1/trips 查询当前用户可见历史计划")
    void listsVisiblePlans() throws Exception {
        when(travelPlanService.findVisible(7L)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/trips").with(authenticationPostProcessor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    private UsernamePasswordAuthenticationToken authentication() {
        AuthenticatedUser user = new AuthenticatedUser(
                7,
                "demo",
                "USER",
                "session",
                List.of("USER"),
                List.of("trip.read", "trip.delete"));
        return new UsernamePasswordAuthenticationToken(user, null, List.of());
    }

    private RequestPostProcessor authenticationPostProcessor() {
        return request -> {
            SecurityContextHolder.getContext().setAuthentication(authentication());
            return request;
        };
    }
}
