package com.server.walwang_be.repo;

import com.server.walwang_be.entity.UserBlock;
import com.server.walwang_be.entity.UserBlockId;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface UserBlockRepository extends JpaRepository<UserBlock, UserBlockId> {

    /**
     * 두 사람 사이에 차단이 있는지. 행은 한 방향이지만 효과는 양방향이라 두 방향을 모두 본다
     * — 내가 막았든 상대가 막았든 서로 404 로 보인다.
     */
    @Query("""
            select case when count(b) > 0 then true else false end from UserBlock b
            where (b.blocker.userId = :a and b.blocked.userId = :b)
               or (b.blocker.userId = :b and b.blocked.userId = :a)
            """)
    boolean existsBetween(@Param("a") UUID a, @Param("b") UUID b);

    /** 내가 차단한 목록 (GET /user/me/blocks). 최근 차단 순, 차단한 회원 정보를 함께 읽는다. */
    @Query("""
            select b from UserBlock b join fetch b.blocked
            where b.blocker.userId = :blockerId
            order by b.createdAt desc, b.blocked.userId
            """)
    Slice<UserBlock> findBlocks(@Param("blockerId") UUID blockerId, Pageable pageable);
}
