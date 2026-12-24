package com.server.walwang_be.repo;

import com.server.walwang_be.entity.SocialProvider;
import com.server.walwang_be.entity.UserSocialAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserSocialAccountRepository extends JpaRepository<UserSocialAccount, UUID> {

    boolean existsByUser_UserIdAndProvider(UUID userId, SocialProvider provider);

    Optional<UserSocialAccount> findByUser_UserIdAndProvider(UUID userId, SocialProvider provider);

    Optional<UserSocialAccount> findByProviderAndProviderUserId(SocialProvider provider, String providerUserId);

    boolean existsByProviderAndProviderUserId(SocialProvider provider, String providerUserId);
}
