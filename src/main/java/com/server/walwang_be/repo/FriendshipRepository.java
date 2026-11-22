package com.server.walwang_be.repo;

import com.server.walwang_be.entity.Friendship;
import com.server.walwang_be.entity.FriendshipId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface FriendshipRepository extends JpaRepository<Friendship, FriendshipId> {

    /** 양방향 2행이라 내 쪽(user_id) 행만 세면 친구 수다. */
    long countByUser_UserId(UUID userId);
}
