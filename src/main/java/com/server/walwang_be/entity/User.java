package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * "user"는 PostgreSQL 예약어라 테이블명은 "users"로 둔다.
 */
@Entity
@Table(name = "users",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_users_friend_code", columnNames = "friend_code"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "user_id")
    private UUID userId;

    /**
     * 이메일 회원만 갖는다. 카카오 전용 회원은 비어 있다 — 카카오 이메일은 받지 않는 쪽으로
     * 검토 중이라(신규기능 정리 1장) null 을 허용한다. unique 는 null 끼리 겹쳐도 통과한다.
     */
    @Column(unique = true, length = 320)
    private String email;

    /**
     * BCrypt 해시가 들어간다. 평문은 절대 저장하지 않는다.
     * 카카오 전용 회원은 비밀번호가 없어 비어 있다 — 비교하기 전에 null 을 먼저 확인해야 한다.
     */
    @Column
    private String password;

    @Column(nullable = false, unique = true, length = 30)
    private String nickname;

    /**
     * 이메일 인증을 마친 시각. 값이 있으면 인증한 것이다(개인정보 처리방침: 인증 완료 사실과 일시).
     * 인증이 생기기 전에 가입한 회원은 비어 있다. 탈퇴하면 행과 함께 지워진다.
     */
    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    /**
     * 여권(도장·원본 사진·일기)과 도장 수를 누구에게 보일지. 기본 PRIVATE.
     * 닉네임·프로필 사진·리뷰 목록은 이 값과 상관없이 보인다(ProfileVisibility 참고).
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "profile_visibility", nullable = false, length = 20)
    private ProfileVisibility profileVisibility;

    /**
     * 가입 시각. 이 컬럼이 생기기 전에 가입한 회원은 최초 약관 동의 시각으로 채웠다
     * (db/schema-1222-features.sql) — 가입과 동의가 한 트랜잭션이라 사실상 같은 값이다.
     */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * 프로필 사진. 서버가 재인코딩해 EXIF(GPS 등)를 지운 사본이다. 없으면 앱이 기본 이미지를 보인다.
     * 공개 범위와 상관없이 다른 이용자에게 보인다.
     */
    @Column(name = "profile_image_url", length = 500)
    private String profileImageUrl;

    /** 친구 찾기용 코드. 가입할 때 발급하고 바꾸지 않는다(FriendCode 참고). */
    @Column(name = "friend_code", nullable = false, length = FriendCode.LENGTH)
    private String friendCode;

    /**
     * 받은 친구 요청함을 마지막으로 본 시각 (KAN-165). 비어 있으면 한 번도 안 봤다.
     * 이 시각 뒤에 들어온 대기 요청이 있으면 GET /user/me 의 hasUnreadFriendRequest 가 true 다.
     * 요청마다 읽음 상태를 두지 않는다 — 수락·거절·차단과 상태가 꼬이지 않게.
     * 값은 UserRepository.markFriendRequestsSeen 이 바로 고친다.
     */
    @Column(name = "friend_requests_seen_at")
    private Instant friendRequestsSeenAt;

    @Builder
    private User(String email, String password, String nickname, Instant emailVerifiedAt) {
        this.email = email;
        this.password = password;
        this.nickname = nickname;
        this.emailVerifiedAt = emailVerifiedAt;
        this.profileVisibility = ProfileVisibility.PRIVATE;
        this.createdAt = Instant.now();
        this.friendCode = FriendCode.generate();
    }

    public void changeNickname(String nickname) {
        this.nickname = nickname;
    }

    /** 인자는 반드시 인코딩된 해시여야 한다. */
    public void changePassword(String encodedPassword) {
        this.password = encodedPassword;
    }

    /** 비밀번호로 로그인할 수 있는 회원인지. 카카오 전용 회원은 false 다. */
    public boolean hasPassword() {
        return password != null;
    }

    /**
     * 카카오 전용 회원의 이메일을 카카오가 준 최신 값으로 맞춘다. null 이면 지운다(이메일 제공 동의 철회).
     *
     * 이메일 회원에게는 쓰지 않는다 — 그 회원의 이메일은 로그인 아이디라 카카오 값으로 덮으면 로그인을 못 한다.
     */
    public void syncKakaoEmail(String email) {
        if (hasPassword()) {
            throw new IllegalStateException("이메일 회원의 이메일은 카카오 값으로 바꾸지 않습니다.");
        }
        this.email = email;
    }

    /** 가입 방식. 비밀번호가 있으면 이메일 회원이다 — 카카오 전용 회원은 비밀번호 없이 만들어진다. */
    public LoginType loginType() {
        return hasPassword() ? LoginType.EMAIL : LoginType.KAKAO;
    }

    public void changeProfileVisibility(ProfileVisibility profileVisibility) {
        this.profileVisibility = profileVisibility;
    }

    /** 새 사진 URL 로 바꾼다. 이전 파일은 부르는 쪽이 커밋 뒤에 지운다. */
    public void changeProfileImage(String profileImageUrl) {
        this.profileImageUrl = profileImageUrl;
    }

    /** 기본 이미지로 되돌린다. 이전 파일은 부르는 쪽이 커밋 뒤에 지운다. */
    public void removeProfileImage() {
        this.profileImageUrl = null;
    }

    /** unique 위반으로 저장에 실패했을 때 다시 뽑는다. 저장 전에만 부른다. */
    public void regenerateFriendCode() {
        this.friendCode = FriendCode.generate();
    }
}
