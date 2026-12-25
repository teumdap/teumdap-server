package com.formasiserver.domain.notification.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.auth.jwt.JwtProvider;
import com.formasiserver.domain.auth.repository.AuthTokenRedisRepository;
import com.formasiserver.domain.auth.security.RefreshTokenCookieFactory;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "AUTH_ALLOWED_ORIGINS=https://form.example")
@AutoConfigureMockMvc
class WebPushRegistrationTest {

    private static final String REGISTRATIONS = "/api/v1/notifications/push-registrations";
    // Synthetic FIDs that match the Web SDK format.
    private static final String SHARED_BROWSER = "c" + "0".repeat(21);
    private static final String SECOND_BROWSER = "d" + "0".repeat(21);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private AuthTokenRedisRepository tokens;

    private final List<UUID> users = new ArrayList<>();

    @AfterEach
    void deleteTestUsers() {
        users.forEach(user -> jdbc.update("DELETE FROM users WHERE user_id = ?", user));
    }

    @Test
    void reassignsOnlyTheSharedBrowserAndKeepsItRegisteredWhenThePreviousOwnerLogsOut() throws Exception {
        UUID first = member();
        UUID second = member();
        register(first, SHARED_BROWSER);
        register(first, SHARED_BROWSER);
        register(first, SECOND_BROWSER);
        assertThat(registrations(first)).containsExactlyInAnyOrder(SHARED_BROWSER, SECOND_BROWSER);

        register(second, SHARED_BROWSER);
        String refresh = jwtProvider.issueRefreshToken(first).value();
        when(tokens.revokeRefresh(first, refresh)).thenReturn(true);
        mvc.perform(withFid(logout(refresh), SHARED_BROWSER)).andExpect(status().isOk());
        assertThat(registrations(first)).containsExactly(SECOND_BROWSER);
        assertThat(registrations(second)).containsExactly(SHARED_BROWSER);
    }

    @Test
    void validLogoutWithFidRemovesOnlyThatBrowser() throws Exception {
        UUID user = member();
        register(user, SHARED_BROWSER);
        register(user, SECOND_BROWSER);
        String refresh = jwtProvider.issueRefreshToken(user).value();
        when(tokens.revokeRefresh(user, refresh)).thenReturn(true);

        mvc.perform(withFid(logout(refresh), SHARED_BROWSER)).andExpect(status().isOk());
        assertThat(registrations(user)).containsExactly(SECOND_BROWSER);
    }

    @Test
    void staleRefreshCannotUnregisterAndLogoutWithoutFidStillWorks() throws Exception {
        UUID user = member();
        register(user, SHARED_BROWSER);
        String stale = jwtProvider.issueRefreshToken(user).value();
        String current = jwtProvider.issueRefreshToken(user).value();
        when(tokens.revokeRefresh(user, current)).thenReturn(true);

        mvc.perform(withFid(logout(stale), SHARED_BROWSER)).andExpect(status().isUnauthorized());
        mvc.perform(logout(current)).andExpect(status().isOk());
        assertThat(registrations(user)).containsExactly(SHARED_BROWSER);
    }

    @Test
    void requiresAuthenticationAndValidFid() throws Exception {
        mvc.perform(withFid(put(REGISTRATIONS), SHARED_BROWSER)).andExpect(status().isUnauthorized());

        UUID user = member();
        mvc.perform(withFid(put(REGISTRATIONS).header(HttpHeaders.AUTHORIZATION, access(user)), "invalid"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(REGISTRATIONS).header(HttpHeaders.AUTHORIZATION, access(user))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(registrations(user)).isEmpty();
    }

    @Test
    void doesNotExposeAStandaloneUnregisterEndpoint() throws Exception {
        UUID user = member();
        register(user, SHARED_BROWSER);

        mvc.perform(withFid(post(REGISTRATIONS + "/unregister").header(HttpHeaders.AUTHORIZATION, access(user)),
                        SHARED_BROWSER))
                .andExpect(status().isForbidden());
        assertThat(registrations(user)).containsExactly(SHARED_BROWSER);
    }

    private UUID member() {
        UUID user = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (user_id, kakao_id, birth_date, role, status, created_at, updated_at)
                VALUES (?, ?, DATE '2000-01-01', 'USER', 'ACTIVE', now(), now())
                """, user, user.toString());
        users.add(user);
        return user;
    }

    private void register(UUID user, String fid) throws Exception {
        mvc.perform(withFid(put(REGISTRATIONS).header(HttpHeaders.AUTHORIZATION, access(user)), fid))
                .andExpect(status().isOk());
    }

    private String access(UUID user) {
        return "Bearer " + jwtProvider.issueAccessToken(user).value();
    }

    private List<String> registrations(UUID user) {
        return jdbc.queryForList("SELECT fid FROM web_push_registration WHERE user_id = ?", String.class, user);
    }

    private static MockHttpServletRequestBuilder withFid(MockHttpServletRequestBuilder request, String fid) {
        return request.contentType(MediaType.APPLICATION_JSON).content("{\"fid\":\"" + fid + "\"}");
    }

    private static MockHttpServletRequestBuilder logout(String refresh) {
        return post("/api/v1/auth/logout").header(HttpHeaders.ORIGIN, "https://form.example")
                .cookie(new Cookie(RefreshTokenCookieFactory.NAME, refresh));
    }
}
