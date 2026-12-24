package com.server.walwang_be.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * KAN-98 관리자 로그인 403.
 *
 * 다른 관리자 테스트는 csrf() 로 토큰을 테스트가 직접 채워 넣어, 브라우저처럼
 * "로그인 화면에서 받은 토큰을 같은 세션으로 다시 보내는" 흐름은 검증하지 않았다.
 * 여기서는 화면에 찍힌 토큰을 꺼내 그대로 보낸다 — 이게 통과하면 서버 코드의 토큰 왕복은 정상이고,
 * 실제 403 은 브라우저가 세션 쿠키를 돌려보내지 않은 경우(https 아닌 주소 등)로 좁혀진다.
 */
class AdminLoginCsrfFlowTest extends AdminWebTestSupport {

    private static final Pattern CSRF_FIELD = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @Test
    void 로그인_화면의_토큰을_같은_세션으로_보내면_로그인된다() throws Exception {
        LoginPage page = openLoginPage();

        mockMvc.perform(post("/admin/login").session(page.session()).with(fromAllowedIp())
                        .param("_csrf", page.token())
                        .param("username", USERNAME).param("password", PASSWORD).param("code", currentCode()))
                .andExpect(redirectedUrl("/admin/reports"));
    }

    @Test
    void 세션_쿠키가_돌아오지_않으면_로그인_화면으로_안내한다() throws Exception {
        LoginPage page = openLoginPage();

        // 브라우저가 Secure 쿠키를 저장하지 않은 경우: 토큰은 있지만 세션 없이 온다.
        mockMvc.perform(post("/admin/login").with(fromAllowedIp())
                        .param("_csrf", page.token())
                        .param("username", USERNAME).param("password", PASSWORD).param("code", currentCode()))
                .andExpect(redirectedUrl("/admin/login?csrf"));

        verifyNoInteractions(accessLogService, loginAttempts);
    }

    @Test
    void 예전_화면의_토큰으로_보내면_로그인_화면으로_안내한다() throws Exception {
        LoginPage page = openLoginPage();

        mockMvc.perform(post("/admin/login").session(page.session()).with(fromAllowedIp())
                        .param("_csrf", "stale-token")
                        .param("username", USERNAME).param("password", PASSWORD).param("code", currentCode()))
                .andExpect(redirectedUrl("/admin/login?csrf"));

        verifyNoInteractions(accessLogService, loginAttempts);
    }

    @Test
    void 안내_화면은_Whitelabel_이_아니라_로그인_화면에_이유를_보여준다() throws Exception {
        mockMvc.perform(get("/admin/login").param("csrf", "").with(fromAllowedIp()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("세션이 끊겨 요청을 처리하지 않았습니다")))
                .andExpect(content().string(containsString("name=\"code\"")));
    }

    private LoginPage openLoginPage() throws Exception {
        MvcResult result = mockMvc.perform(get("/admin/login").with(fromAllowedIp()))
                .andExpect(status().isOk())
                .andReturn();
        Matcher matcher = CSRF_FIELD.matcher(result.getResponse().getContentAsString());
        assertThat(matcher.find()).as("로그인 화면에 CSRF 토큰 필드가 있어야 한다").isTrue();
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session).as("로그인 화면을 열면 토큰을 담을 세션이 생겨야 한다").isNotNull();
        return new LoginPage(session, matcher.group(1));
    }

    private record LoginPage(MockHttpSession session, String token) {
    }
}
