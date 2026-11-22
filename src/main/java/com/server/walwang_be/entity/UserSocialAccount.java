package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;
import java.util.UUID;

/**
 * 소셜 계정 연결. 카카오 로그인(카카오 전용 회원)과 기존 이메일 회원의 카카오 연동이 같은 테이블을 쓴다.
 *
 * 저장하는 것은 카카오 회원번호뿐이다. 카카오 access token·프로필 사진·연령대 등은 받지도 두지도 않는다.
 *
 * unique 두 개:
 *   - (provider, provider_user_id) — 카카오 계정 하나가 두 회원에 붙지 않게
 *   - (user_id, provider)          — 한 회원이 카카오 계정을 두 개 붙이지 않게
 *
 * 탈퇴·연동 해제 시 행을 지우고 카카오 연결 끊기(unlink)를 호출한다. 회원번호가 필요하므로
 * 지우기 전에 읽어 둔다. 회원 행이 지워지면 DB 가 함께 지운다(ON DELETE CASCADE).
 */
@Entity
@Table(name = "user_social_accounts",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_user_social_provider_uid",
                        columnNames = {"provider", "provider_user_id"}),
                @UniqueConstraint(name = "uk_user_social_user_provider",
                        columnNames = {"user_id", "provider"})
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserSocialAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SocialProvider provider;

    /** 카카오 회원번호. 숫자지만 제공자마다 형식이 달라 문자열로 둔다. */
    @Column(name = "provider_user_id", nullable = false, length = 64)
    private String providerUserId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private UserSocialAccount(User user, SocialProvider provider, String providerUserId) {
        this.user = user;
        this.provider = provider;
        this.providerUserId = providerUserId;
        this.createdAt = Instant.now();
    }
}
