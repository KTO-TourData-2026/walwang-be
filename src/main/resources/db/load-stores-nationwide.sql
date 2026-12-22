-- KAN-82 전국 가게 적재 (소상공인시장진흥공단 상가(상권)정보 2026-09-30 기준)
--
-- 기존 성동구 데이터와 같은 기준으로 거른 파일을 시도별로 나눠 넣는다(stores_11_seoul.csv ..., 숫자는 시도코드).
-- 출처·가공 내역은 파일과 함께 둔 README.txt 에 적었다. 값은 바꾸지 않고 행·열 선택과 분할만 했다.
--   cafe       : 카페(I21201)
--   restaurant : 음식 전체에서 카페·주점(I211xx) 제외
--   shopping   : 소매 전체에서 자동차부품·모터사이클·담배·철물건설자재·연료·중고·가축사료 제외
-- 이름은 기존처럼 상호명만, 주소는 도로명주소(없으면 지번)다.
--
-- 순서 (시도 파일마다 2~4를 반복)
--   1) 아래 1단계로 임시 테이블을 만든다. (처음 한 번)
--   2) 시도 파일 하나를 Supabase 테이블 에디터의 "Import data from CSV" 로 stores_import 에 올린다.
--   3) 2단계를 돌린다.
--   4) 3단계로 임시 테이블을 비운다.
--   다 끝나면 4단계로 임시 테이블을 지운다.
--
-- 개발 DB(Free, 500MB)는 전국이 다 안 들어간다. 서울 하나로 시간과 크기를 먼저 잰다(5단계).
-- 운영은 Pro 전환 뒤, 배포 당일(12/24)을 피해서 넣는다.
--
-- 다시 돌려도 된다. 이미 있는 가게(external_id 같음)는 이름·주소를 건드리지 않고,
-- 법정동 코드가 비어 있을 때만 채운다 — 기존 성동구 가게의 코드도 이걸로 채워진다.

-- 1단계
CREATE TABLE IF NOT EXISTS stores_import (
    external_id     text,
    name            text,
    type            text,
    lat             text,
    lng             text,
    address         text,
    ldong_regn_cd   text,
    ldong_signgu_cd text
);

-- 2단계
INSERT INTO stores (store_id, external_id, name, geog, address, type, ldong_regn_cd, ldong_signgu_cd)
SELECT gen_random_uuid(),
       i.external_id,
       left(i.name, 100),
       ST_SetSRID(ST_MakePoint(i.lng::float8, i.lat::float8), 4326)::geography,
       left(i.address, 255),
       i.type,
       i.ldong_regn_cd,
       i.ldong_signgu_cd
FROM stores_import i
WHERE i.external_id IS NOT NULL
  AND i.lat IS NOT NULL AND i.lng IS NOT NULL
ON CONFLICT (external_id) DO UPDATE
SET ldong_regn_cd   = EXCLUDED.ldong_regn_cd,
    ldong_signgu_cd = EXCLUDED.ldong_signgu_cd
WHERE stores.ldong_regn_cd IS NULL;

-- 3단계
TRUNCATE stores_import;

-- 4단계 (전부 끝난 뒤)
-- DROP TABLE IF EXISTS stores_import;

-- 5단계: 확인
-- SELECT ldong_regn_cd, count(*) FROM stores GROUP BY 1 ORDER BY 1;
-- SELECT count(*) FROM stores WHERE ldong_regn_cd IS NULL;   -- 새 데이터에 없는 기존 가게(폐업 추정, 약 680건)
-- SELECT pg_size_pretty(pg_database_size(current_database())) AS db,
--        pg_size_pretty(pg_total_relation_size('stores'))     AS stores;
