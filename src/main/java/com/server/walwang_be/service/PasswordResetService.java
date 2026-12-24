package com.server.walwang_be.service;

import com.server.walwang_be.client.EmailSender;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.LoginAttemptRepository;
import com.server.walwang_be.repo.PasswordResetRepository;
import com.server.walwang_be.repo.RefreshTokenRepository;
import com.server.walwang_be.repo.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 비밀번호 재설정 (KAN-37). 이메일 회원(2026-12-21까지 가입)만 대상이다.
 *
 * 이메일 신규 가입이 끝나면 비밀번호를 잊은 이메일 회원은 계정에 들어갈 길이 없어진다 —
 * 열람·삭제 같은 권리 행사도 막힌다. 그래서 12-24판 처리방침과 함께 연다.
 *
 * 흐름: 코드 요청(send) → 메일로 받은 코드 + 새 비밀번호(confirm). 두 단계뿐이다.
 *
 * 가입 여부를 드러내지 않는다.
 *   - 없는 주소, 카카오 전용 회원의 주소도 똑같이 200 이다.
 *   - 횟수 제한은 주소가 있는지 보기 전에 센다. 한도에 걸리는 모양으로 가입 여부를 알 수 없게.
 *   - 메일은 응답 뒤에 따로 보낸다(mailExecutor). 가입된 주소일 때만 Resend 를 부르니
 *     요청 스레드에서 보내면 응답이 느린 것으로 가입 여부가 드러난다.
 *     그 대신 발송 실패를 응답으로 알릴 수 없다 — 이용자는 1분 뒤 다시 요청하면 된다.
 *
 * 처리방침 12-24판과 맞물린 것:
 *   - 코드 유효시간 10분, 재설정이 끝나면 즉시 파기 (PasswordResetRepository.CODE_TTL)
 *   - Resend 로 나가는 것은 주소와 코드가 든 본문뿐 (EmailSender)
 *   - 코드·주소는 로그에 남기지 않는다
 */
@Slf4j
@Service
public class PasswordResetService {

    static final int MAX_REQUESTS_PER_EMAIL = 5;
    static final int MAX_REQUESTS_PER_IP = 20;
    static final int MAX_ATTEMPTS = 5;

    static final String CODE_EXPIRED = "재설정 코드가 만료되었거나 없습니다. 코드를 다시 요청해 주세요.";
    static final String TOO_MANY_ATTEMPTS = "재설정 코드 입력 횟수를 초과했습니다. 코드를 다시 요청해 주세요.";

    private final EmailSignupPolicy signupPolicy;
    private final UserRepository userRepository;
    private final EmailHasher emailHasher;
    private final PasswordResetRepository resetRepository;
    private final EmailSender emailSender;
    private final Executor mailExecutor;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenRepository refreshTokenRepository;
    private final LoginAttemptRepository loginAttemptRepository;

    public PasswordResetService(EmailSignupPolicy signupPolicy,
                                UserRepository userRepository,
                                EmailHasher emailHasher,
                                PasswordResetRepository resetRepository,
                                EmailSender emailSender,
                                @Qualifier("mailExecutor") Executor mailExecutor,
                                PasswordEncoder passwordEncoder,
                                RefreshTokenRepository refreshTokenRepository,
                                LoginAttemptRepository loginAttemptRepository) {
        this.signupPolicy = signupPolicy;
        this.userRepository = userRepository;
        this.emailHasher = emailHasher;
        this.resetRepository = resetRepository;
        this.emailSender = emailSender;
        this.mailExecutor = mailExecutor;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokenRepository = refreshTokenRepository;
        this.loginAttemptRepository = loginAttemptRepository;
    }

    /**
     * 재설정 코드를 보낸다. 대상이 아니어도 예외 없이 끝난다(컨트롤러는 200).
     *
     * 순서: IP 한도 → 주소 쿨다운 → 주소 시간당 한도 → 대상 확인 → 코드 저장 → 발송(비동기).
     * 트랜잭션을 걸지 않는다.
     */
    public void sendCode(String email, String ip) {
        signupPolicy.requirePasswordResetOpen();

        if (resetRepository.countIpRequest(ip) > MAX_REQUESTS_PER_IP) {
            throw new EmailVerificationService.TooManyRequestsException("요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.");
        }
        String emailHash = emailHasher.hash(email);
        if (!resetRepository.tryStartCooldown(emailHash)) {
            throw new EmailVerificationService.TooManyRequestsException("재설정 코드는 1분에 한 번만 요청할 수 있습니다.");
        }
        if (resetRepository.countRequest(emailHash) > MAX_REQUESTS_PER_EMAIL) {
            throw new EmailVerificationService.TooManyRequestsException(
                    "재설정 코드 요청 횟수를 초과했습니다. 1시간 뒤에 다시 시도해 주세요.");
        }

        Optional<User> target = findPasswordUser(email);
        if (target.isEmpty()) {
            return;
        }

        String code = EmailVerificationService.newCode();
        resetRepository.saveCode(emailHash, code);
        String to = target.get().getEmail();
        try {
            mailExecutor.execute(() -> {
                try {
                    emailSender.sendPasswordResetCode(to, code);
                } catch (RuntimeException e) {
                    withdrawCode(emailHash, "비밀번호 재설정 메일 발송 실패 cause=" + e.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException e) {
            // 메일 대기열이 가득 찼다. 응답은 똑같이 200 이다 — 여기서 다르게 답하면 가입 여부가 드러난다.
            withdrawCode(emailHash, "비밀번호 재설정 메일 대기열이 가득 차 발송하지 못했습니다");
        }
    }

    /** 보내지 못한 코드와 쿨다운을 거둬 바로 다시 요청할 수 있게 한다. 주소·코드는 로그에 남기지 않는다. */
    private void withdrawCode(String emailHash, String reason) {
        resetRepository.deleteCode(emailHash);
        resetRepository.clearCooldown(emailHash);
        log.warn(reason);
    }

    /**
     * 코드를 확인하고 비밀번호를 바꾼다.
     *
     * 시도 횟수를 먼저 올리고 비교한다(EmailVerificationService.confirm 과 같은 이유).
     * 바꾸고 나면 모든 기기의 refresh 를 지운다 — 비밀번호를 잊은 사이 누가 들어와 있었을 수 있다.
     * 로그인 실패 잠금도 풀어 준다. 잠겨서 재설정하러 온 경우가 많다.
     */
    @Transactional
    public void confirm(String email, String code, String newPassword) {
        signupPolicy.requirePasswordResetOpen();

        String emailHash = emailHasher.hash(email);
        String saved = resetRepository.findCode(emailHash)
                .orElseThrow(() -> new IllegalArgumentException(CODE_EXPIRED));

        long attempt = resetRepository.countAttempt(emailHash);
        if (attempt > MAX_ATTEMPTS) {
            resetRepository.deleteCode(emailHash);
            throw new IllegalArgumentException(TOO_MANY_ATTEMPTS);
        }
        if (!matches(saved, code)) {
            if (attempt >= MAX_ATTEMPTS) {
                resetRepository.deleteCode(emailHash);
                throw new IllegalArgumentException(TOO_MANY_ATTEMPTS);
            }
            throw new IllegalArgumentException(
                    "재설정 코드가 일치하지 않습니다. (남은 시도 %d회)".formatted(MAX_ATTEMPTS - attempt));
        }

        // 코드를 받은 뒤 탈퇴했으면 바꿀 계정이 없다. 만료와 같은 문장으로 답한다.
        User user = findPasswordUser(email).orElseThrow(() -> {
            resetRepository.deleteCode(emailHash);
            return new IllegalArgumentException(CODE_EXPIRED);
        });
        user.changePassword(passwordEncoder.encode(newPassword));

        UUID userId = user.getUserId();
        afterCommit(() -> {
            resetRepository.deleteCode(emailHash);
            refreshTokenRepository.deleteAllByUserId(userId);
            loginAttemptRepository.clearEmailFailures(emailHash);
        });
    }

    /**
     * 비밀번호가 있는 회원(이메일 회원)만. 대소문자만 다른 계정이 둘이면 입력한 표기와 같은 쪽만
     * (UserService.findLoginUser 와 같은 규칙).
     */
    private Optional<User> findPasswordUser(String rawEmail) {
        String email = rawEmail.trim();
        List<User> candidates = userRepository.findAllByEmailIgnoreCase(email).stream()
                .filter(User::hasPassword)
                .toList();
        if (candidates.size() <= 1) {
            return candidates.stream().findFirst();
        }
        return candidates.stream().filter(user -> email.equals(user.getEmail())).findFirst();
    }

    private static boolean matches(String saved, String input) {
        if (input == null) {
            return false;
        }
        return MessageDigest.isEqual(
                saved.getBytes(StandardCharsets.UTF_8), input.getBytes(StandardCharsets.UTF_8));
    }

    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
