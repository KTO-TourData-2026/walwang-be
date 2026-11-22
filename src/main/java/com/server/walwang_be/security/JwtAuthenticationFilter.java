package com.server.walwang_be.security;

import com.server.walwang_be.repo.TokenBlacklistRepository;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * Authorization: Bearer {accessToken} 헤더를 읽어 SecurityContext를 채운다.
 * 토큰이 없거나, 유효하지 않거나, 로그아웃되어 블랙리스트에 있거나, 탈퇴·해지된 회원의 것이면
 * 인증하지 않고 넘긴다 —
 * 실제 401 응답은 JwtAuthenticationEntryPoint가 낸다.
 */
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtProvider jwtProvider;
    private final TokenBlacklistRepository tokenBlacklistRepository;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String token = BearerTokenResolver.resolve(request.getHeader(HttpHeaders.AUTHORIZATION));
        if (token != null && !tokenBlacklistRepository.isBlacklisted(token)) {
            try {
                UUID userId = jwtProvider.parseUserId(token);
                // 탈퇴·해지된 회원의 토큰은 서명이 멀쩡해도 받지 않는다. 받으면 지워진 회원 ID로
                // 서비스까지 내려가 쓰기 요청이 FK 오류(500)로 터진다. 인증하지 않고 넘기면 401이 나간다.
                if (!tokenBlacklistRepository.isUserWithdrawn(userId)) {
                    var authentication = new UsernamePasswordAuthenticationToken(
                            userId, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            } catch (JwtException | IllegalArgumentException e) {
                SecurityContextHolder.clearContext();
            }
        }
        filterChain.doFilter(request, response);
    }
}
