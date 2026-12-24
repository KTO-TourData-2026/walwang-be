-- KAN-89 가게 반려동물 동반 정보 (한국문화정보원 등 파일 데이터를 미리 적재)
--
-- 상세 조회에서 store_id 로 한 건만 찾는다. PK 가 곧 조회 인덱스라 따로 만들 인덱스가 없다.
-- 가게가 지워지면 같이 지운다.
CREATE TABLE IF NOT EXISTS store_pet_info (
    store_id          uuid         PRIMARY KEY REFERENCES stores (store_id) ON DELETE CASCADE,
    source            varchar(50)  NOT NULL,
    source_name       varchar(200),
    allowed_size      varchar(100),
    restriction       varchar(300),
    indoor            boolean,
    outdoor           boolean,
    extra_fee         varchar(300),
    source_updated_at date,
    created_at        timestamptz  NOT NULL DEFAULT now()
);
