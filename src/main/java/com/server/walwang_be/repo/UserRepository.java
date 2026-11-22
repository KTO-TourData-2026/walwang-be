package com.server.walwang_be.repo;

import com.server.walwang_be.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * 대소문자를 무시하고 찾는다. 소문자로 맞춰 저장하기 전(KAN-38)에 가입한 회원은 입력한 그대로
     * 들어가 있어서, 같은 주소가 대소문자만 달리 두 행 있을 수 있다 — 그래서 목록으로 받는다.
     */
    List<User> findAllByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByNickname(String nickname);
}
