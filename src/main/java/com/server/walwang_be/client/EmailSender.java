package com.server.walwang_be.client;

/**
 * 인증·비밀번호 재설정 메일 발송.
 *
 * 밖으로 나가는 것은 받는 주소와 코드가 든 본문뿐이다(개인정보 처리방침 8-3).
 * 닉네임·태그·메타데이터 같은 것을 덧붙이지 않는다.
 */
public interface EmailSender {

    /**
     * 본문의 유효시간(5분)은 템플릿에 적혀 있다. 실제 만료는 Redis TTL이 정한다
     * (EmailVerificationRepository.CODE_TTL) — 둘이 어긋나지 않는지는 테스트가 본다.
     *
     * @throws MailUnavailableException 발송 서버 장애·거절·타임아웃 (503)
     */
    void sendVerificationCode(String to, String code);

    /**
     * 비밀번호 재설정 코드(KAN-37). 본문의 유효시간(10분)은 템플릿에 적혀 있고 실제 만료는
     * PasswordResetRepository.CODE_TTL 이 정한다 — 둘이 어긋나지 않는지는 테스트가 본다.
     *
     * @throws MailUnavailableException 발송 서버 장애·거절·타임아웃
     */
    void sendPasswordResetCode(String to, String code);

    /** 발송 실패. 사용자 잘못이 아니므로 500이 아니라 503으로 내려준다. */
    class MailUnavailableException extends RuntimeException {
        public MailUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
