package com.sibang.hankki.waitlist.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.auth.SessionUser;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@DirtiesContext
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class WaitlistSettingsWebPersistenceTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private OwnerSessionUserDetailsService userDetailsService;

    private final UUID restaurantId = UUID.randomUUID();
    private final String slug = "waitlist-web-" + restaurantId;

    @BeforeEach
    void setUp() {
        given(userDetailsService.isActive(any(SessionUser.class))).willReturn(true);
        jdbc.update("""
                insert into restaurants (id, slug, name, city_slug, approval_status)
                values (?, ?, 'Waitlist Web', 'ho-chi-minh-city', 'ACTIVE')
                """, restaurantId, slug);
    }

    @Test
    void unknownRestaurantIsNotFound() throws Exception {
        String path = "/api/admin/restaurants/" + UUID.randomUUID() + "/service-settings";
        mockMvc.perform(get(path).with(session("ADMIN"))).andExpect(status().isNotFound());
        mockMvc.perform(put(path).with(session("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preOrderMode\":\"DISABLED\",\"waitlistEnabled\":true}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/admin/restaurants/not-a-uuid/service-settings").with(session("ADMIN")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminEnablesWaitlistThroughTheGateAndPublicDetailShowsIt() throws Exception {
        String path = "/api/admin/restaurants/" + restaurantId + "/service-settings";
        String enable = "{\"preOrderMode\":\"DISABLED\",\"waitlistEnabled\":true}";

        mockMvc.perform(put(path).with(session("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(enable))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WAITLIST_ACTIVATION_GATE"));

        jdbc.update("""
                insert into restaurant_business_hours (id, restaurant_id, day_of_week, opens_at, closes_at)
                values (?, ?, 1, '10:00', '22:00')
                """, UUID.randomUUID(), restaurantId);
        mockMvc.perform(put(path).with(session("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(enable))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.waitlistEnabled").value(true))
                .andExpect(jsonPath("$.waitlistQueuePrefix").value("A"))
                .andExpect(jsonPath("$.waitlistMaxCalls").value(3));
        mockMvc.perform(get("/api/restaurants/" + slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.waitlistEnabled").value(true));
    }

    @Test
    void ownerEditsPrefixAndMaxCallsButCannotEnable() throws Exception {
        String path = "/api/owner/settings/services";
        mockMvc.perform(put(path).with(session("OWNER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"waitlistEnabled\":true,\"waitlistQueuePrefix\":\"VIP\",\"waitlistMaxCalls\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.waitlistEnabled").value(false))
                .andExpect(jsonPath("$.waitlistQueuePrefix").value("VIP"))
                .andExpect(jsonPath("$.waitlistMaxCalls").value(5));
        mockMvc.perform(put(path).with(session("OWNER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"waitlistQueuePrefix\":\"a1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SERVICE_SETTINGS_INVALID"));
        mockMvc.perform(put(path).with(session("OWNER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"waitlistMaxCalls\":11}"))
                .andExpect(status().isBadRequest());
    }

    private RequestPostProcessor session(String role) {
        SessionUser principal = mock(SessionUser.class);
        given(principal.id()).willReturn(null);
        given(principal.restaurantId()).willReturn("ADMIN".equals(role) ? null : restaurantId);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
