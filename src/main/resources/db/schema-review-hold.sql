-- KAN-55·78·79·80 의심 리뷰 보류 + 관리자 검토 (2026-12-21)
--
-- ⚠️ 앱을 배포하기 "전에" 돌린다. 순서를 어기면
--   - 보류 대상 리뷰를 저장하는 순간 blind_status CHECK 에 걸려 리뷰 등록이 실패하고
--   - 의심 리뷰 화면을 여는 순간 access_log CHECK 에 걸려 화면이 열리지 않는다.
-- 몇 번 돌려도 결과가 같다.

-- 1) 보류 사유. ReviewHoldRules.Reason 이름을 쉼표로 이어 담는다(STORE_BURST,USER_BURST,NEW_ACCOUNT).
ALTER TABLE reviews ADD COLUMN IF NOT EXISTS hold_reason VARCHAR(100);

-- 2) blind_status 에 HELD 추가. 앱·집계·AI 임베딩은 모두 NORMAL 만 읽으므로 HELD 는 저절로 빠진다.
ALTER TABLE reviews DROP CONSTRAINT IF EXISTS ck_reviews_blind_status;
ALTER TABLE reviews
    ADD CONSTRAINT ck_reviews_blind_status
        CHECK (blind_status IN ('NORMAL', 'BLINDED', 'DELETED', 'HELD'));

-- 3) 관리자 화면 목록 (보류만 담는 부분 인덱스라 작다)
CREATE INDEX IF NOT EXISTS idx_reviews_held
    ON reviews (created_at)
    WHERE blind_status = 'HELD';

-- 4) 접속기록 action 3개 추가 — schema-access-log.sql 의 "action 목록 맞추기" 블록을 다시 돌린다.
--    (그 파일 맨 아래 ALTER 두 줄만 실행해도 된다. 목록에 VIEW_HELD_REVIEWS, VIEW_HELD_REVIEW, APPROVE_HELD_REVIEW 가 들어 있다.)
