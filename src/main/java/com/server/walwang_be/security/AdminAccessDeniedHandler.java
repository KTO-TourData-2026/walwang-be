package com.server.walwang_be.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;

import java.io.IOException;
import java.util.Arrays;

/**
 * 관리자 체인에서 막힌 요청(KAN-98).
 *
 * 기본 처리는 sendError(403)이라 /admin 밖의 /error 로 넘어가 Whitelabel 화면이 뜬다 —
 * 관리자는 왜 막혔는지 알 수 없고, 서버 로그에도 원인이 남지 않았다.
 * 여기서는 로그인 화면으로 돌려보내며 이유를 보여주고, 원인을 가릴 단서를 로그에 남긴다.
 *
 * 막힌 요청은 실행되지 않는다 — 핸들러(해지·블라인드·재집계)까지 가지 않고 여기서 끝난다.
 *
 * 로그에는 토큰·쿠키 값·IP 를 남기지 않는다. 원인을 가르는 데 필요한 것은 "있었는지"와 접속 방식뿐이다.
 *   - 세션 쿠키가 아예 없음: 브라우저가 쿠키를 저장하지 않았거나 보내지 않음.
 *     세션 쿠키는 Secure 라 https 가 아닌 주소(예: http://서버IP)로 열면 저장되지 않는다.
 *   - 쿠키는 있는데 세션이 무효: 로그인 화면을 30분 넘게 열어 뒀거나, 서버가 재시작됨.
 *   - 세션도 유효한데 토큰이 다름: 다른 탭에서 로그인·로그아웃해 토큰이 바뀐 뒤 예전 화면에서 제출.
 */
@Slf4j
public class AdminAccessDeniedHandler implements AccessDeniedHandler {

    private static final String SESSION_COOKIE = "JSESSIONID";

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException exception) throws IOException {
        if (exception instanceof CsrfException) {
            log.warn("관리자 요청 CSRF 거절: {} {} 사유={} 세션쿠키={} 세션유효={} scheme={} X-Forwarded-Proto={}",
                    request.getMethod(), request.getRequestURI(),
                    exception instanceof MissingCsrfTokenException ? "서버에 저장된 토큰 없음" : "토큰 불일치",
                    hasSessionCookie(request), request.isRequestedSessionIdValid(),
                    request.getScheme(), headerOrDash(request, "X-Forwarded-Proto"));
            response.sendRedirect(request.getContextPath() + "/admin/login?csrf");
            return;
        }
        log.warn("관리자 요청 권한 거절: {} {} ({})", request.getMethod(), request.getRequestURI(),
                exception.getClass().getSimpleName());
        response.sendRedirect(request.getContextPath() + "/admin/login?denied");
    }

    private static boolean hasSessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies != null && Arrays.stream(cookies).anyMatch(cookie -> SESSION_COOKIE.equals(cookie.getName()));
    }

    private static String headerOrDash(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? "-" : value.strip();
    }
}
