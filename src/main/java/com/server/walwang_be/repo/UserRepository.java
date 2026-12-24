package com.server.walwang_be.repo;

import com.server.walwang_be.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * 대소문자를 무시하고 찾는다. 소문자로 맞춰 저장하기 전(KAN-38)에 가입한 회원은 입력한 그대로
     * 들어가 있어서, 같은 주소가 대소문자만 달리 두 행 있을 수 있다 — 그래서 목록으로 받는다.
     */
    List<User> findAllByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByNickname(String nickname);

    Optional<User> findByFriendCode(String friendCode);

    /**
     * 받은 친구 요청함을 본 시각 (KAN-165). 회원 행을 읽지 않고 바로 고친다 —
     * 목록을 열 때마다 불리는데, 회원 엔티티를 더티 체킹으로 고치면 다른 필드까지 덮을 수 있다.
     */
    @Modifying
    @Query("update User u set u.friendRequestsSeenAt = :seenAt where u.userId = :userId")
    int markFriendRequestsSeen(@Param("userId") UUID userId, @Param("seenAt") Instant seenAt);
}
