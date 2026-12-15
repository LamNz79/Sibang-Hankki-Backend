package com.sibang.hankki.community.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.community.application.exception.CommunityException;
import com.sibang.hankki.community.application.exception.CommunityException.Code;
import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.application.model.CommunityPost.Coupon;
import com.sibang.hankki.community.application.model.CommunityPost.Restaurant;
import com.sibang.hankki.community.application.port.in.CommunityUseCase;
import com.sibang.hankki.community.domain.model.PostAction;
import com.sibang.hankki.community.domain.model.PostStatus;
import com.sibang.hankki.community.domain.model.PostType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest({AdminCommunityController.class, PublicCommunityController.class})
@Import(SecurityConfig.class)
class CommunityControllerTest {

    private static final String ADMIN_PATH = "/api/admin/community/posts";
    private static final UUID USER_ID = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final CommunityPost POST = new CommunityPost(UUID.randomUUID(),
            new Restaurant(RESTAURANT_ID, "anan", "Anan"), PostType.OFFER, PostStatus.PUBLISHED, "Title", "Body", null,
            PostAction.COUPON, new Coupon(UUID.randomUUID(), "10% off", Instant.parse("2027-01-01T00:00:00Z")),
            Instant.parse("2026-12-15T05:00:00Z"), Instant.parse("2026-12-15T05:00:00Z"));
    private static final String BODY = """
            {"restaurantId":"00000000-0000-0000-0000-000000000002","type":"NEWS","status":"PUBLISHED","title":"Title",
             "body":"Body","imageUrl":null,"action":"NONE","couponRuleId":null,"publishAt":"2026-12-16T09:30:00+07:00"}
            """;

    @Autowired private MockMvc mockMvc;
    @MockitoBean private CommunityUseCase useCase;
    @MockitoBean private OwnerSessionUserDetailsService userDetailsService;

    @BeforeEach
    void keepMockSessionsActive() {
        given(userDetailsService.isActive(any(SessionUser.class))).willReturn(true);
    }

    @Test
    void onlyAdminsWithACsrfTokenReachTheAdminApi() throws Exception {
        String path = ADMIN_PATH + "/" + POST.id();
        for (String role : List.of("CUSTOMER", "OWNER", "STAFF")) {
            mockMvc.perform(get(ADMIN_PATH).with(session(role))).andExpect(status().isForbidden());
            mockMvc.perform(json(post(ADMIN_PATH)).with(session(role)).with(csrf())).andExpect(status().isForbidden());
            mockMvc.perform(json(put(path)).with(session(role)).with(csrf())).andExpect(status().isForbidden());
        }
        mockMvc.perform(get(ADMIN_PATH)).andExpect(status().isUnauthorized());
        mockMvc.perform(json(post(ADMIN_PATH)).with(session("ADMIN"))).andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }

    @Test
    void adminsCreateAndReadPosts() throws Exception {
        given(useCase.create(eq(USER_ID), any())).willReturn(POST);
        given(useCase.posts(RESTAURANT_ID)).willReturn(List.of(POST));

        mockMvc.perform(json(post(ADMIN_PATH)).with(session("ADMIN")).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.restaurant.slug").value("anan"));
        mockMvc.perform(get(ADMIN_PATH).param("restaurantId", RESTAURANT_ID.toString()).with(session("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("PUBLISHED"))
                .andExpect(jsonPath("$[0].coupon.validUntil").value("2027-01-01T00:00:00Z"))
                .andExpect(jsonPath("$[0].updatedAt").value("2026-12-15T05:00:00Z"));
    }

    @Test
    void errorsUseTheCodeBody() throws Exception {
        given(useCase.update(eq(POST.id()), any()))
                .willThrow(new CommunityException(Code.COMMUNITY_POST_STATE, "Only a published post can be hidden"));
        mockMvc.perform(json(put(ADMIN_PATH + "/" + POST.id())).with(session("ADMIN")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COMMUNITY_POST_STATE"));
    }

    @Test
    void guestsReadPostsWithoutInternalFields() throws Exception {
        given(useCase.restaurantPosts("anan")).willReturn(List.of(POST));
        mockMvc.perform(get("/api/restaurants/anan/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].coupon.title").value("10% off"))
                .andExpect(jsonPath("$[0].publishAt").value("2026-12-15T05:00:00Z"))
                .andExpect(jsonPath("$[0].status").doesNotExist())
                .andExpect(jsonPath("$[0].updatedAt").doesNotExist());
    }

    private static MockHttpServletRequestBuilder json(
            MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON).content(BODY);
    }

    private RequestPostProcessor session(String role) {
        SessionUser principal = mock(SessionUser.class);
        given(principal.id()).willReturn(USER_ID);
        given(principal.role()).willReturn(role);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
