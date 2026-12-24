-- ─────────────────────────────────────────────────────────────
-- KAN-76 인덱스 정리 (2026-12-20 작성)
--
-- 순서: 개발 DB 에 먼저 → 확인 쿼리(맨 아래)로 결과 확인 → 운영 DB 는 12/24 배포 때(KAN-68).
-- 몇 번 돌려도 결과가 같다(IF NOT EXISTS / IF EXISTS / 존재 확인 후 실행).
--
-- CONCURRENTLY 를 쓰지 않는다. Supabase SQL 편집기는 여러 문장을 한 트랜잭션으로 돌려
-- CONCURRENTLY 가 거부된다. 지금 테이블 크기(가게 수천, 리뷰 수백)에서는 잠금이 잠깐이다.
-- 운영에서 리뷰가 크게 늘었다면 인덱스 하나씩 CONCURRENTLY 로 따로 돌린다.
-- ─────────────────────────────────────────────────────────────


-- 1. 추가 ─────────────────────────────────────────────────────

-- 가게 리뷰 목록(블라인드 제외, 최신순). 신규 API 는 is_demo 로 나누지 않는다.
CREATE INDEX IF NOT EXISTS idx_reviews_store_created_visible
    ON reviews (store_id, created_at DESC)
    WHERE blind_status = 'NORMAL';

-- 내 리뷰·작성자 프로필 리뷰(최신순). schema-demo.sql 의 idx_reviews_user_created 와 같은 정의라
-- 이미 있으면 건너뛴다 — 환경마다 그 파일을 돌렸는지 달라서 여기서도 건다.
CREATE INDEX IF NOT EXISTS idx_reviews_user_created
    ON reviews (user_id, created_at DESC);

-- 여권(내 여권·작성자 프로필 여권, 최신순).
CREATE INDEX IF NOT EXISTS idx_passports_user_created
    ON passports (user_id, created_at DESC);

-- 가게 이름 부분 일치 검색(LIKE '%..%'). 전국으로 넓히면 가장 먼저 느려질 자리다.
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX IF NOT EXISTS idx_stores_name_trgm
    ON stores USING gin (name gin_trgm_ops);

-- 인덱스가 없던 FK·조회 컬럼
CREATE INDEX IF NOT EXISTS idx_passports_status_created
    ON passports (status, created_at);              -- 도장 재시도 스케줄러(PENDING 오래된 순)
CREATE INDEX IF NOT EXISTS idx_passports_store
    ON passports (store_id);
CREATE INDEX IF NOT EXISTS idx_user_agreements_user
    ON user_agreements (user_id);
CREATE INDEX IF NOT EXISTS idx_review_report_reporter
    ON review_report (reporter_id);
CREATE INDEX IF NOT EXISTS idx_saved_course_stores_store
    ON saved_course_stores (store_id);


-- 2. 확인하고 없으면 만든다 ────────────────────────────────────

-- 지도 반경 검색 GIST. schema-demo.sql 로만 만들어져 환경마다 있을 수도 없을 수도 있다.
CREATE INDEX IF NOT EXISTS idx_stores_geog
    ON stores USING GIST (geog);

-- passports.review_id UNIQUE 를 SQL 에도 명시한다. 지금은 엔티티(unique = true)에만 있어
-- ddl-auto 로 만든 DB 에만 걸려 있다. 도장 생성의 ON CONFLICT (review_id) 가 이 제약을 전제로 한다.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_index i
          JOIN pg_class t ON t.oid = i.indrelid
          JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY (i.indkey)
         WHERE t.relname = 'passports'
           AND i.indisunique
           AND i.indnatts = 1
           AND a.attname = 'review_id'
    ) THEN
        ALTER TABLE passports ADD CONSTRAINT uk_passports_review UNIQUE (review_id);
    END IF;
END $$;


-- 3. 삭제(중복) ────────────────────────────────────────────────

-- reviews: 같은 컬럼에 부분 인덱스와 전체 인덱스가 둘 다 있다. 전체 인덱스가 부분 인덱스의
-- 조회를 모두 받으므로 부분 쪽을 지운다.
--   idx_reviews_store_visible (store_id, is_demo, created_at) WHERE NORMAL
--     = idx_reviews_store_demo_created (store_id, is_demo, created_at)
--   idx_reviews_user_visible  (user_id, created_at) WHERE NORMAL
--     = idx_reviews_user_created (user_id, created_at)
DROP INDEX IF EXISTS idx_reviews_store_visible;
DROP INDEX IF EXISTS idx_reviews_user_visible;
-- 세 번째 겹침 후보 idx_reviews_user_demo_created (user_id, is_demo, created_at) WHERE NORMAL 은
-- 구버전 앱의 demo 조회가 아직 써서 남긴다. 구버전 지원을 끝낼 때 같이 지운다.

-- review_report: UNIQUE (review_id, reporter_id) 의 인덱스가 review_id 로 시작하므로 따로 둘 필요가 없다.
DROP INDEX IF EXISTS idx_review_report_review;

-- stores.external_id: 엔티티의 unique = true 로 생긴 제약과 schema-demo.sql 의 유니크 인덱스가 두 벌이다.
-- 제약이 있을 때만 인덱스를 지운다(제약이 없는 DB 에서 지우면 중복 방지가 사라진다).
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM pg_constraint c
          JOIN pg_class t ON t.oid = c.conrelid
          JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY (c.conkey)
         WHERE t.relname = 'stores'
           AND c.contype = 'u'
           AND array_length(c.conkey, 1) = 1
           AND a.attname = 'external_id'
    ) THEN
        DROP INDEX IF EXISTS idx_stores_external_id;
    END IF;
END $$;


-- ─────────────────────────────────────────────────────────────
-- 확인
-- ─────────────────────────────────────────────────────────────
-- 테이블별 인덱스 목록 (정의까지)
--   SELECT tablename, indexname, indexdef FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND tablename IN ('reviews', 'passports', 'stores', 'review_report',
--                        'user_agreements', 'saved_course_stores')
--    ORDER BY tablename, indexname;
--
-- 같은 컬럼 목록을 가진 인덱스가 아직 두 개 이상인지 (결과가 없어야 한다)
--   SELECT indrelid::regclass AS tbl, indkey, array_agg(indexrelid::regclass) AS dup
--     FROM pg_index
--    WHERE indrelid::regclass::text IN ('reviews', 'stores', 'passports', 'review_report')
--    GROUP BY indrelid, indkey, indpred IS NULL
--   HAVING count(*) > 1;
--
-- 되돌리기 (지운 인덱스 다시 만들기)
--   CREATE INDEX IF NOT EXISTS idx_reviews_store_visible ON reviews (store_id, is_demo, created_at DESC) WHERE blind_status = 'NORMAL';
--   CREATE INDEX IF NOT EXISTS idx_reviews_user_visible  ON reviews (user_id, created_at DESC) WHERE blind_status = 'NORMAL';
--   CREATE INDEX IF NOT EXISTS idx_review_report_review  ON review_report (review_id);
--   CREATE UNIQUE INDEX IF NOT EXISTS idx_stores_external_id ON stores (external_id);
