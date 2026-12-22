package com.server.walwang_be.entity;

/**
 * 접속기록의 수행업무.
 *
 * 값을 늘리거나 바꾸면 db/schema-access-log.sql 의 CHECK 제약도 함께 고친다 —
 * 안 고치면 새 값으로 기록하는 순간 INSERT가 실패하고, 기록이 실패하면 화면도 열리지 않는다.
 */
public enum AccessAction {
    LOGIN_SUCCESS("로그인"),
    /** 없는 아이디이거나 비밀번호가 틀렸다. 둘을 나누지 않는다 — 나누면 아이디 존재 여부가 드러난다. */
    LOGIN_FAILURE("로그인 실패(아이디·비밀번호)"),
    /** 비밀번호는 맞았고 OTP가 틀렸거나 이미 쓴 코드였다. 비밀번호 유출을 의심할 신호다. */
    TOTP_FAILURE("로그인 실패(OTP)"),
    /** 실패가 쌓여 잠긴 상태에서 다시 시도했다. */
    LOGIN_LOCKED("로그인 차단(잠금)"),
    LOGOUT("로그아웃"),
    LIST_USERS("회원 목록 조회"),
    SEARCH_USERS("회원 검색"),
    VIEW_USER("회원 상세 조회"),
    VIEW_ACCESS_LOG("접속기록 열람"),
    /**
     * 이용계약 해지(강제 탈퇴). 관리자 페이지의 유일한 쓰기 작업이다.
     *
     * 조회와 달리 기록이 삭제와 같은 트랜잭션에서 커밋된다 —
     * 판단 근거는 docs/admin-access-log.md "이용계약 해지" 참고.
     */
    TERMINATE_USER("이용계약 해지"),
    VIEW_REPORTS("신고 목록 조회"),
    /**
     * 신고된 리뷰 상세. 리뷰 본문과 사진이 화면에 나온다 —
     * 회원 상세(요약만)보다 많이 보여주는 자리라 대상 회원과 함께 남긴다.
     */
    VIEW_REPORTED_REVIEW("신고 리뷰 상세 조회"),
    /** 임시조치(약관 11조). 노출을 끊고 집계에서 뺀다. 되돌릴 수 있다. */
    BLIND_REVIEW("리뷰 블라인드"),
    UNBLIND_REVIEW("리뷰 블라인드 해제"),
    /** 신고된 도장 댓글 상세(KAN-47). 댓글 본문이 화면에 나와 작성자와 함께 남긴다. */
    VIEW_REPORTED_COMMENT("신고 댓글 상세 조회"),
    /** 댓글 임시조치(약관 제9조의2). 앱 목록에서 사라진다. 되돌릴 수 있다. */
    BLIND_COMMENT("댓글 블라인드"),
    UNBLIND_COMMENT("댓글 블라인드 해제"),
    /** 의심 리뷰 목록 (KAN-80). 목록에는 본문이 없고 가게·작성자·보류 사유만 나온다. */
    VIEW_HELD_REVIEWS("의심 리뷰 목록 조회"),
    /** 의심 리뷰 상세 (KAN-80). 본문·사진이 나와 작성자와 함께 남긴다. */
    VIEW_HELD_REVIEW("의심 리뷰 상세 조회"),
    /** 보류 승인 (KAN-80). 다른 사람에게 보이고 집계에 들어간다. 보류 리뷰의 블라인드는 BLIND_REVIEW 로 남긴다. */
    APPROVE_HELD_REVIEW("의심 리뷰 승인"),
    /**
     * 가게 하나의 동반 가능 점수·태그 재집계. 개인정보는 바뀌지 않지만 앱에 보이는 등급이 바뀐다.
     * 재집계와 같은 트랜잭션에서 커밋한다.
     */
    RECOMPUTE_STORE("가게 점수 재집계"),
    /**
     * 전체 재집계(리뷰가 있거나 옛 값이 남은 가게)의 "실행 요청". 백그라운드에서 가게마다 따로 커밋되므로
     * 이 행은 시작할 때 먼저 커밋된다 — 결과는 관리자 화면과 서버 로그에 남는다.
     */
    RECOMPUTE_ALL("전체 점수 재집계 실행");

    private final String label;

    AccessAction(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
