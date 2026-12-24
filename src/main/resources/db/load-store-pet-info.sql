-- KAN-89 한국문화정보원 반려동물 동반 정보 적재
--
-- 순서
--   1) schema-store-pet-info.sql 을 먼저 돌린다.
--   2) 아래 1단계로 임시 테이블을 만든다.
--   3) pet_info_kcisa_matched.csv 를 Supabase 테이블 에디터의 "Import data from CSV" 로
--      pet_info_import 에 올린다 (헤더 이름이 컬럼 이름과 같다).
--   4) 2단계를 돌린다. 가게(stores)가 먼저 적재되어 있어야 붙는다 — 없는 가게는 건너뛴다.
--   5) 3단계로 임시 테이블을 지운다.
--
-- 다시 돌려도 된다. 같은 가게는 최신 값으로 덮어쓴다.

-- 1단계
CREATE TABLE IF NOT EXISTS pet_info_import (
    external_id    text,
    store_name     text,
    store_type     text,
    kcisa_name     text,
    kcisa_category text,
    distance_m     text,
    pet_allowed    text,
    allowed_size   text,
    restriction    text,
    indoor         text,
    outdoor        text,
    extra_fee      text,
    open_hours     text,
    closed_days    text,
    kcisa_updated  text
);

-- 2단계: 동반 가능(Y)으로 적힌 것만 넣는다.
INSERT INTO store_pet_info (store_id, source, source_name, allowed_size, restriction,
                            indoor, outdoor, extra_fee, source_updated_at)
SELECT s.store_id,
       '한국문화정보원',
       left(i.kcisa_name, 200),
       left(nullif(i.allowed_size, '해당없음'), 100),
       left(nullif(nullif(i.restriction, '해당없음'), '제한사항 없음'), 300),
       i.indoor = 'Y',
       i.outdoor = 'Y',
       left(nullif(i.extra_fee, ''), 300),
       to_date(nullif(i.kcisa_updated, ''), 'YYYY-MM-DD')
FROM pet_info_import i
JOIN stores s ON s.external_id = i.external_id
WHERE i.pet_allowed = 'Y'
ON CONFLICT (store_id) DO UPDATE
SET source            = EXCLUDED.source,
    source_name       = EXCLUDED.source_name,
    allowed_size      = EXCLUDED.allowed_size,
    restriction       = EXCLUDED.restriction,
    indoor            = EXCLUDED.indoor,
    outdoor           = EXCLUDED.outdoor,
    extra_fee         = EXCLUDED.extra_fee,
    source_updated_at = EXCLUDED.source_updated_at;

-- 확인
SELECT count(*) FROM store_pet_info WHERE source = '한국문화정보원';

-- 3단계
DROP TABLE IF EXISTS pet_info_import;
