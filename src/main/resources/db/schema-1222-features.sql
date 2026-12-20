-- 12/22 신규 기능용 테이블·컬럼 (KAN-31).
-- 기준: API 명세서 v2 Entity 표, 신규기능 정리 v1.
--
-- 운영·개발 DB 양쪽에 돌린다. 여러 번 돌려도 안전하다.
-- 한 트랜잭션으로 묶었다 — 중간에 실패하면 전부 되돌아가고, 고친 뒤 처음부터 다시 돌리면 된다.
--
-- 순서: 반드시 이 파일을 먼저 돌리고 새 코드를 배포한다.
--   ddl-auto: update 가 먼저 돌면 신규 테이블을 Hibernate 가 만든다. 그러면 아래 CREATE TABLE IF NOT EXISTS 는
--   건너뛰어지고, 부분 unique 인덱스·CHECK·자기 자신 금지 같은 제약이 빠진 채로 남는다.
--   또 users 의 NOT NULL 컬럼(profile_visibility, created_at, friend_code)은 Hibernate 가 기존 행을
--   채우지 못해 추가 자체가 실패한다.
--
-- 삭제 규칙(ON DELETE): 기존 테이블은 서비스가 순서대로 지우지만(UserWithdrawalService),
-- 신규 테이블은 DB 가 함께 지운다. 파기 정책(신규기능 정리)이 "탈퇴·리뷰 삭제 시 함께 삭제"라
-- 빠뜨리면 FK 에 걸려 탈퇴·리뷰 삭제가 통째로 실패하기 때문이다. 엔티티에도 @OnDelete 로 같은 규칙을 적었다.
--   - 회원이 지워지면: 소셜 계정, 친구 요청·관계, 차단, 내가 쓴 댓글·좋아요·댓글 신고
--   - 도장이 지워지면: 그 도장의 댓글·좋아요 (→ 댓글 신고까지)
--   - 리뷰가 지워지면: 영수증 지문은 남기고 review_id 만 비운다 (재사용 차단 유지)

BEGIN;

-- =====================================================================
-- 1) users
-- =====================================================================

-- 카카오 전용 회원은 비밀번호가 없고, 카카오 이메일은 받지 않는 쪽으로 검토 중이다.
ALTER TABLE users ALTER COLUMN password DROP NOT NULL;
ALTER TABLE users ALTER COLUMN email    DROP NOT NULL;

-- 공개 범위. 기존 회원도 PRIVATE — 가입할 때 "본인 전용"이라고 안내한 도장을 고르지도 않았는데 열 수 없다.
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS profile_visibility VARCHAR(20) NOT NULL DEFAULT 'PRIVATE';
ALTER TABLE users DROP CONSTRAINT IF EXISTS ck_users_profile_visibility;
ALTER TABLE users
    ADD CONSTRAINT ck_users_profile_visibility
        CHECK (profile_visibility IN ('PUBLIC', 'FRIENDS', 'PRIVATE'));

ALTER TABLE users ADD COLUMN IF NOT EXISTS profile_image_url VARCHAR(500);

-- 가입 시각. 기존 회원은 최초 약관 동의 시각으로 채운다 —
-- 가입과 동의 저장이 한 트랜잭션(UserService.signUp)이라 사실상 같은 값이다.
-- 동의 행이 없는 회원은 이메일 인증 시각(가입 직전)으로, 그것도 없으면 지금으로 채운다.
-- 마지막 경우는 확인 쿼리로 몇 명인지 본다 (정상이라면 0명).
ALTER TABLE users ADD COLUMN IF NOT EXISTS created_at TIMESTAMP;

UPDATE users u
   SET created_at = a.first_agreed_at
  FROM (SELECT user_id, min(agreed_at) AS first_agreed_at
          FROM user_agreements
         GROUP BY user_id) a
 WHERE u.user_id = a.user_id
   AND u.created_at IS NULL;

UPDATE users
   SET created_at = email_verified_at
 WHERE created_at IS NULL
   AND email_verified_at IS NOT NULL;

-- 다른 시각 컬럼과 같은 기준(UTC)으로 맞춘다.
UPDATE users
   SET created_at = (now() AT TIME ZONE 'UTC')
 WHERE created_at IS NULL;

ALTER TABLE users ALTER COLUMN created_at SET NOT NULL;

-- 친구 코드. 8자리, 헷갈리는 글자(0·O, 1·I·L)를 뺀 31종 — FriendCode.java 와 같아야 한다.
-- 무작위 값은 gen_random_uuid() 의 바이트에서 뽑는다 (random() 은 예측 가능한 난수라 쓰지 않는다).
-- UUID v4 는 6·8번 바이트에 고정 비트가 있어 그 둘은 건너뛴다.
ALTER TABLE users ADD COLUMN IF NOT EXISTS friend_code VARCHAR(8);

DO $$
DECLARE
    alphabet   CONSTANT TEXT  := 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
    byte_index CONSTANT INT[] := ARRAY[0, 1, 2, 3, 4, 5, 10, 11];
    r     RECORD;
    raw   BYTEA;
    code  TEXT;
BEGIN
    FOR r IN SELECT user_id FROM users WHERE friend_code IS NULL LOOP
        LOOP
            raw  := uuid_send(gen_random_uuid());
            code := '';
            FOR i IN 1..8 LOOP
                code := code || substr(alphabet, 1 + get_byte(raw, byte_index[i]) % 31, 1);
            END LOOP;
            EXIT WHEN NOT EXISTS (SELECT 1 FROM users WHERE friend_code = code);
        END LOOP;
        UPDATE users SET friend_code = code WHERE user_id = r.user_id;
    END LOOP;
END $$;

ALTER TABLE users ALTER COLUMN friend_code SET NOT NULL;
ALTER TABLE users DROP CONSTRAINT IF EXISTS uk_users_friend_code;
ALTER TABLE users ADD CONSTRAINT uk_users_friend_code UNIQUE (friend_code);

-- 받은 친구 요청함을 마지막으로 본 시각 (KAN-165, 12/3 추가). 비어 있으면 한 번도 안 봤다.
-- 개발 DB 는 이 파일을 이미 적용했으므로 이 한 줄만 따로 실행한다.
ALTER TABLE users ADD COLUMN IF NOT EXISTS friend_requests_seen_at TIMESTAMP;

-- =====================================================================
-- 2) user_social_accounts — 카카오 로그인·연동 공용
-- =====================================================================
CREATE TABLE IF NOT EXISTS user_social_accounts (
    id               UUID         PRIMARY KEY,
    user_id          UUID         NOT NULL,
    provider         VARCHAR(20)  NOT NULL,
    provider_user_id VARCHAR(64)  NOT NULL,   -- 카카오 회원번호
    created_at       TIMESTAMP    NOT NULL,

    CONSTRAINT fk_user_social_user
        FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_user_social_provider
        CHECK (provider IN ('KAKAO')),
    -- 카카오 계정 하나가 두 회원에 붙지 않게
    CONSTRAINT uk_user_social_provider_uid UNIQUE (provider, provider_user_id),
    -- 한 회원이 카카오 계정을 두 개 붙이지 않게
    CONSTRAINT uk_user_social_user_provider UNIQUE (user_id, provider)
);

-- =====================================================================
-- 3) 친구·차단
-- =====================================================================
CREATE TABLE IF NOT EXISTS friend_requests (
    request_id   UUID         PRIMARY KEY,
    requester_id UUID         NOT NULL,
    addressee_id UUID         NOT NULL,
    status       VARCHAR(20)  NOT NULL,
    created_at   TIMESTAMP    NOT NULL,
    responded_at TIMESTAMP    NULL,

    CONSTRAINT fk_friend_requests_requester
        FOREIGN KEY (requester_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT fk_friend_requests_addressee
        FOREIGN KEY (addressee_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_friend_requests_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELED')),
    CONSTRAINT ck_friend_requests_not_self
        CHECK (requester_id <> addressee_id)
);

-- 같은 방향으로 대기 중인 요청은 하나만. JPA 로는 표현할 수 없어 여기서만 건다.
-- (반대 방향 요청이 있으면 서비스가 새로 만들지 않고 그 요청을 수락한다)
CREATE UNIQUE INDEX IF NOT EXISTS uk_friend_requests_pending
    ON friend_requests (requester_id, addressee_id)
    WHERE status = 'PENDING';

-- 받은 요청함(box=received) 최신순
CREATE INDEX IF NOT EXISTS idx_friend_requests_addressee
    ON friend_requests (addressee_id, status, created_at DESC);

-- 거절·취소 30일 청소
CREATE INDEX IF NOT EXISTS idx_friend_requests_responded
    ON friend_requests (responded_at)
    WHERE responded_at IS NOT NULL;

-- 양방향 2행: (A, B), (B, A). 내 친구 목록은 PK 앞부분(user_id)만으로 끝난다.
CREATE TABLE IF NOT EXISTS friendships (
    user_id    UUID       NOT NULL,
    friend_id  UUID       NOT NULL,
    created_at TIMESTAMP  NOT NULL,

    CONSTRAINT pk_friendships PRIMARY KEY (user_id, friend_id),
    CONSTRAINT fk_friendships_user
        FOREIGN KEY (user_id)   REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT fk_friendships_friend
        FOREIGN KEY (friend_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_friendships_not_self
        CHECK (user_id <> friend_id)
);

-- 차단은 한 방향으로 저장하고 확인은 두 방향으로 한다. blocked_id 인덱스가 반대 방향 조회용.
CREATE TABLE IF NOT EXISTS user_blocks (
    blocker_id UUID       NOT NULL,
    blocked_id UUID       NOT NULL,
    created_at TIMESTAMP  NOT NULL,

    CONSTRAINT pk_user_blocks PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT fk_user_blocks_blocker
        FOREIGN KEY (blocker_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT fk_user_blocks_blocked
        FOREIGN KEY (blocked_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_user_blocks_not_self
        CHECK (blocker_id <> blocked_id)
);

CREATE INDEX IF NOT EXISTS idx_user_blocks_blocked
    ON user_blocks (blocked_id);

-- =====================================================================
-- 4) 여권 일기·좋아요·댓글·댓글 신고
-- =====================================================================
ALTER TABLE passports ADD COLUMN IF NOT EXISTS diary            VARCHAR(200);
ALTER TABLE passports ADD COLUMN IF NOT EXISTS diary_updated_at TIMESTAMP;

CREATE TABLE IF NOT EXISTS passport_likes (
    passport_id UUID       NOT NULL,
    user_id     UUID       NOT NULL,
    created_at  TIMESTAMP  NOT NULL,

    CONSTRAINT pk_passport_likes PRIMARY KEY (passport_id, user_id),
    CONSTRAINT fk_passport_likes_passport
        FOREIGN KEY (passport_id) REFERENCES passports (passport_id) ON DELETE CASCADE,
    CONSTRAINT fk_passport_likes_user
        FOREIGN KEY (user_id)     REFERENCES users (user_id)         ON DELETE CASCADE
);

-- 탈퇴 시 "내가 누른 좋아요"를 지울 때 PK 로는 못 찾는다.
CREATE INDEX IF NOT EXISTS idx_passport_likes_user
    ON passport_likes (user_id);

CREATE TABLE IF NOT EXISTS passport_comments (
    comment_id   UUID          PRIMARY KEY,
    passport_id  UUID          NOT NULL,
    author_id    UUID          NOT NULL,
    content      VARCHAR(200)  NOT NULL,
    blind_status VARCHAR(20)   NOT NULL DEFAULT 'NORMAL',
    blinded_at   TIMESTAMP     NULL,
    created_at   TIMESTAMP     NOT NULL,

    CONSTRAINT fk_passport_comments_passport
        FOREIGN KEY (passport_id) REFERENCES passports (passport_id) ON DELETE CASCADE,
    CONSTRAINT fk_passport_comments_author
        FOREIGN KEY (author_id)   REFERENCES users (user_id)         ON DELETE CASCADE,
    CONSTRAINT ck_passport_comments_blind_status
        CHECK (blind_status IN ('NORMAL', 'BLINDED', 'DELETED'))
);

-- 도장 댓글 목록과 commentCount 는 보이는 댓글만 센다.
CREATE INDEX IF NOT EXISTS idx_passport_comments_passport_visible
    ON passport_comments (passport_id, created_at)
    WHERE blind_status = 'NORMAL';

CREATE INDEX IF NOT EXISTS idx_passport_comments_author
    ON passport_comments (author_id);

CREATE TABLE IF NOT EXISTS comment_reports (
    report_id   UUID         PRIMARY KEY,
    comment_id  UUID         NOT NULL,
    reporter_id UUID         NOT NULL,
    reason      VARCHAR(50)  NOT NULL,
    created_at  TIMESTAMP    NOT NULL,

    CONSTRAINT fk_comment_reports_comment
        FOREIGN KEY (comment_id)  REFERENCES passport_comments (comment_id) ON DELETE CASCADE,
    CONSTRAINT fk_comment_reports_reporter
        FOREIGN KEY (reporter_id) REFERENCES users (user_id)               ON DELETE CASCADE,
    -- 한 사람이 같은 댓글을 여러 번 신고해 수를 부풀리지 못하게
    CONSTRAINT uk_comment_reports_comment_reporter UNIQUE (comment_id, reporter_id)
);

CREATE INDEX IF NOT EXISTS idx_comment_reports_reporter
    ON comment_reports (reporter_id);

-- =====================================================================
-- 5) 영수증 지문 — 원문 없이 해시만
-- =====================================================================
CREATE TABLE IF NOT EXISTS receipt_fingerprints (
    fingerprint VARCHAR(64)  PRIMARY KEY,   -- SHA-256(사업자등록번호+거래일시+승인번호+결제 금액)
    image_hash  VARCHAR(64)  NULL,          -- 영수증 이미지 SHA-256
    store_id    UUID         NOT NULL,
    review_id   UUID         NULL,          -- 리뷰가 지워지면 비워진다
    created_at  TIMESTAMP    NOT NULL,

    CONSTRAINT fk_receipt_fingerprints_store
        FOREIGN KEY (store_id)  REFERENCES stores (store_id),
    CONSTRAINT fk_receipt_fingerprints_review
        FOREIGN KEY (review_id) REFERENCES reviews (review_id) ON DELETE SET NULL
);

-- ON DELETE SET NULL 이 리뷰를 지울 때 이 인덱스로 행을 찾는다.
CREATE INDEX IF NOT EXISTS idx_receipt_fingerprints_review
    ON receipt_fingerprints (review_id)
    WHERE review_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_receipt_fingerprints_image_hash
    ON receipt_fingerprints (image_hash)
    WHERE image_hash IS NOT NULL;

-- =====================================================================
-- 6) outbox — 도장 비동기 생성
-- =====================================================================
-- aggregate_id 에는 FK 를 걸지 않는다 (대상이 지워져도 이벤트 기록은 남긴다).
-- 재시도 횟수·마지막 오류 컬럼은 도장 비동기 설계(11/25 AI 측정 후) 확정 뒤 추가한다.
CREATE TABLE IF NOT EXISTS outbox_events (
    id           UUID         PRIMARY KEY,
    aggregate_id UUID         NOT NULL,
    type         VARCHAR(30)  NOT NULL,
    status       VARCHAR(20)  NOT NULL,
    payload      TEXT         NOT NULL,
    created_at   TIMESTAMP    NOT NULL,
    sent_at      TIMESTAMP    NULL,

    CONSTRAINT ck_outbox_events_type
        CHECK (type IN ('STAMP')),
    CONSTRAINT ck_outbox_events_status
        CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
);

-- 릴레이는 보내지 않은 것만 오래된 순으로 집어 간다.
CREATE INDEX IF NOT EXISTS idx_outbox_events_pending
    ON outbox_events (created_at)
    WHERE status = 'PENDING';

-- =====================================================================
-- 7) stores — 법정동 코드 (전국 확대용)
-- =====================================================================
ALTER TABLE stores ADD COLUMN IF NOT EXISTS ldong_regn_cd   VARCHAR(10);
ALTER TABLE stores ADD COLUMN IF NOT EXISTS ldong_signgu_cd VARCHAR(10);

-- =====================================================================
-- 8) saved_courses — 출발 가게
-- =====================================================================
-- start_lat / start_lng 는 더 이상 쓰지 않는다. 지우는 건 새 코드가 배포되고 안정된 뒤에 따로 한다.
ALTER TABLE saved_courses ADD COLUMN IF NOT EXISTS start_store_id UUID;
ALTER TABLE saved_courses DROP CONSTRAINT IF EXISTS fk_saved_courses_start_store;
ALTER TABLE saved_courses
    ADD CONSTRAINT fk_saved_courses_start_store
        FOREIGN KEY (start_store_id) REFERENCES stores (store_id);

COMMIT;

-- =====================================================================
-- 확인
-- =====================================================================
--   -- 신규 테이블 9개가 다 있는지
--   SELECT table_name FROM information_schema.tables
--    WHERE table_schema = 'public'
--      AND table_name IN ('user_social_accounts', 'friend_requests', 'friendships', 'user_blocks',
--                         'passport_likes', 'passport_comments', 'comment_reports',
--                         'receipt_fingerprints', 'outbox_events')
--    ORDER BY table_name;
--   -> 9행
--
--   -- users 새 컬럼이 기존 회원까지 다 채워졌는지
--   SELECT count(*)                                                     AS users,
--          count(*) FILTER (WHERE profile_visibility = 'PRIVATE')       AS private,
--          count(*) FILTER (WHERE friend_code IS NULL)                  AS no_code,
--          count(DISTINCT friend_code)                                  AS distinct_codes,
--          count(*) FILTER (WHERE created_at IS NULL)                   AS no_created_at
--     FROM users;
--   -> private = users, no_code = 0, distinct_codes = users, no_created_at = 0
--
--   -- 가입 시각을 지금으로 채운 회원 (약관 동의·이메일 인증 기록이 둘 다 없던 회원, 정상이면 0)
--   SELECT u.user_id, u.created_at FROM users u
--    WHERE u.email_verified_at IS NULL
--      AND NOT EXISTS (SELECT 1 FROM user_agreements a WHERE a.user_id = u.user_id);
--
--   -- 친구 코드 형식
--   SELECT count(*) FROM users WHERE friend_code !~ '^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{8}$';
--   -> 0
--
--   -- NOT NULL 이 풀렸는지
--   SELECT column_name, is_nullable FROM information_schema.columns
--    WHERE table_name = 'users' AND column_name IN ('email', 'password');
--   -> 둘 다 YES
--
-- =====================================================================
-- 되돌리기 (신규 기능 배포 전에만. 데이터가 쌓인 뒤에는 지우지 말 것)
-- =====================================================================
--   BEGIN;
--   DROP TABLE IF EXISTS comment_reports, passport_comments, passport_likes,
--                        friend_requests, friendships, user_blocks,
--                        user_social_accounts, receipt_fingerprints, outbox_events;
--   ALTER TABLE saved_courses DROP CONSTRAINT IF EXISTS fk_saved_courses_start_store;
--   ALTER TABLE saved_courses DROP COLUMN IF EXISTS start_store_id;
--   ALTER TABLE stores   DROP COLUMN IF EXISTS ldong_regn_cd, DROP COLUMN IF EXISTS ldong_signgu_cd;
--   ALTER TABLE passports DROP COLUMN IF EXISTS diary, DROP COLUMN IF EXISTS diary_updated_at;
--   ALTER TABLE users DROP CONSTRAINT IF EXISTS uk_users_friend_code;
--   ALTER TABLE users DROP CONSTRAINT IF EXISTS ck_users_profile_visibility;
--   ALTER TABLE users DROP COLUMN IF EXISTS friend_code, DROP COLUMN IF EXISTS created_at,
--                     DROP COLUMN IF EXISTS profile_image_url, DROP COLUMN IF EXISTS profile_visibility;
--   -- email / password 의 NOT NULL 복구는 카카오 전용 회원이 한 명도 없을 때만 가능하다
--   --   ALTER TABLE users ALTER COLUMN email SET NOT NULL;
--   --   ALTER TABLE users ALTER COLUMN password SET NOT NULL;
--   COMMIT;
