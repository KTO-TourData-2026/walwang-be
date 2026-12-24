package com.server.walwang_be.repo;

import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.PassportComment;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PassportCommentRepository extends JpaRepository<PassportComment, UUID> {

    /**
     * 도장 댓글 목록. 오래된 순(대화 흐름), 작성자를 함께 읽는다.
     * 블라인드 댓글과, 보는 사람과 차단 관계(양방향)인 작성자의 댓글은 빠진다.
     */
    @Query("""
            select c from PassportComment c join fetch c.author
            where c.passport.passportId = :passportId
              and c.blindStatus = com.server.walwang_be.entity.BlindStatus.NORMAL
              and not exists (select 1 from UserBlock b
                               where (b.blocker.userId = :viewerId and b.blocked.userId = c.author.userId)
                                  or (b.blocker.userId = c.author.userId and b.blocked.userId = :viewerId))
            order by c.createdAt asc, c.commentId
            """)
    Slice<PassportComment> findVisible(@Param("passportId") UUID passportId, @Param("viewerId") UUID viewerId,
                                       Pageable pageable);

    /** 여러 도장의 댓글 수 (블라인드 제외). [passportId, count], 0건인 도장은 빠진다. */
    @Query("""
            select c.passport.passportId, count(c) from PassportComment c
            where c.passport.passportId in :passportIds
              and c.blindStatus = com.server.walwang_be.entity.BlindStatus.NORMAL
            group by c.passport.passportId
            """)
    List<Object[]> countByPassportIds(@Param("passportIds") Collection<UUID> passportIds);

    long countByPassport_PassportIdAndBlindStatus(UUID passportId, BlindStatus blindStatus);
}
