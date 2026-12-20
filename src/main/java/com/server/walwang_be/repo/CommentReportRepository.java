package com.server.walwang_be.repo;

import com.server.walwang_be.entity.CommentReport;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CommentReportRepository extends JpaRepository<CommentReport, UUID> {

    boolean existsByComment_CommentIdAndReporter_UserId(UUID commentId, UUID reporterId);
}
