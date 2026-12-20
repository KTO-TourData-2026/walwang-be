package com.server.walwang_be.controller;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** KAN-97: MODERATOR 는 신고 화면만, 회원·재집계·접속기록은 ADMIN 만. 로그인 첫 화면은 신고 목록. */
class AdminModeratorRoleTest extends AdminWebTestSupport {

    static final String MODERATOR = "moderator1";

    @DynamicPropertySource
    static void moderatorAccount(DynamicPropertyRegistry registry) {
        String hash = new BCryptPasswordEncoder(4).encode(PASSWORD);
        registry.add("admin.accounts[1].username", () -> MODERATOR);
        registry.add("admin.accounts[1].bcrypt", () -> hash);
        registry.add("admin.accounts[1].totp", () -> TOTP_SECRET);
        registry.add("admin.accounts[1].role", () -> "MODERATOR");
    }

    private MockHttpSession loginAsModerator() throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/login")
                        .with(fromAllowedIp())
                        .with(csrf())
                        .param("username", MODERATOR)
                        .param("password", PASSWORD)
                        .param("code", currentCode()))
                .andExpect(redirectedUrl("/admin/reports"))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    @Test
    void 모더레이터는_신고_화면을_보고_메뉴에_회원이_없다() throws Exception {
        given(adminModerationService.listReports(anyInt())).willReturn(Page.empty());
        MockHttpSession session = loginAsModerator();

        mockMvc.perform(get("/admin/reports").session(session).with(fromAllowedIp()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/comment-reports")))
                .andExpect(content().string(not(containsString("href=\"/admin/users\""))));
    }

    @Test
    void 모더레이터는_회원_재집계_접속기록을_열_수_없다() throws Exception {
        MockHttpSession session = loginAsModerator();

        for (String path : new String[]{"/admin/users", "/admin/users/00000000-0000-0000-0000-000000000001",
                "/admin/recompute", "/admin/access-logs"}) {
            mockMvc.perform(get(path).session(session).with(fromAllowedIp()))
                    .andExpect(redirectedUrl("/admin/login?denied"));
        }
        org.mockito.Mockito.verifyNoInteractions(adminUserService);
    }

    @Test
    void 역할을_비운_기존_계정은_ADMIN_이라_회원_메뉴가_보인다() throws Exception {
        given(adminModerationService.listReports(anyInt())).willReturn(Page.empty());
        MockHttpSession session = login();

        mockMvc.perform(get("/admin/reports").session(session).with(fromAllowedIp()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/admin/users\"")));
    }
}
