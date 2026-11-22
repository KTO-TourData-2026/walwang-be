package com.server.walwang_be.repo;

import com.server.walwang_be.entity.FriendRequest;
import com.server.walwang_be.entity.FriendRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface FriendRequestRepository extends JpaRepository<FriendRequest, UUID> {

    /** 받은 요청 중 아직 응답하지 않은 것. 마이 화면 배지에 쓴다. */
    long countByAddressee_UserIdAndStatus(UUID addresseeId, FriendRequestStatus status);
}
