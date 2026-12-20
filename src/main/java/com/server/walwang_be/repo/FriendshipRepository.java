package com.server.walwang_be.repo;

import com.server.walwang_be.entity.Friendship;
import com.server.walwang_be.entity.FriendshipId;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface FriendshipRepository extends JpaRepository<Friendship, FriendshipId> {

    /** 양방향 2행이라 내 쪽(user_id) 행만 세면 친구 수다. */
    long countByUser_UserId(UUID userId);

    /** 내 친구 목록. 최근에 친구가 된 순, 친구 정보를 함께 읽는다. */
    @Query("""
            select f from Friendship f join fetch f.friend
            where f.user.userId = :userId
            order by f.createdAt desc, f.friend.userId
            """)
    Slice<Friendship> findFriends(@Param("userId") UUID userId, Pageable pageable);

    /** 친구 끊기·차단. 두 행을 함께 지운다. 없으면 0. */
    @Modifying
    @Query("""
            delete from Friendship f
            where (f.user.userId = :a and f.friend.userId = :b)
               or (f.user.userId = :b and f.friend.userId = :a)
            """)
    int deletePair(@Param("a") UUID a, @Param("b") UUID b);
}
