package com.server.walwang_be.repo;

import com.server.walwang_be.entity.PassportLike;
import com.server.walwang_be.entity.PassportLikeId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PassportLikeRepository extends JpaRepository<PassportLike, PassportLikeId> {

    long countByPassport_PassportId(UUID passportId);

    /** 여러 도장의 좋아요 수. [passportId, count], 0건인 도장은 빠진다. */
    @Query("""
            select l.passport.passportId, count(l) from PassportLike l
            where l.passport.passportId in :passportIds
            group by l.passport.passportId
            """)
    List<Object[]> countByPassportIds(@Param("passportIds") Collection<UUID> passportIds);

    /** 이 중에서 내가 좋아요를 누른 도장. 누가 눌렀는지 목록은 내보내지 않는다 — 나 자신만 본다. */
    @Query("""
            select l.passport.passportId from PassportLike l
            where l.user.userId = :userId and l.passport.passportId in :passportIds
            """)
    List<UUID> findLikedPassportIds(@Param("userId") UUID userId,
                                    @Param("passportIds") Collection<UUID> passportIds);
}
