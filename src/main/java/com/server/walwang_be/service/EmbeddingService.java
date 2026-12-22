package com.server.walwang_be.service;

import com.server.walwang_be.client.EmbeddingClient;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.repo.PlaceEmbeddingRepository;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.StoreRepository;
import com.server.walwang_be.repo.StoreTagCountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * 임베딩.
 *
 * 리뷰가 붙거나 빠지면 그 가게의 설명이 달라지므로 가게 벡터를 다시 만든다.
 * AI 서버는 DB를 읽지 않는다 — 재료(이름·업종·상위 태그 5개·최신 리뷰 5개)를 백엔드가 골라 보내고,
 * 돌려받은 벡터를 place_embedding 에 넣는 것도 백엔드다.
 *
 * 리뷰는 공개(NORMAL)이고 인증된 실제 리뷰만 넣는다. 블라인드·의심 보류 리뷰의 문장으로
 * 가게가 검색되면 안 된다. 그런 리뷰만 남은 가게는 벡터를 지운다.
 *
 * 반대로 코스 추천에서는 태그를 기준 벡터로 바꿔 받아온다. 그 값이 있어야
 * 저장된 장소 벡터와 견줘 유사도순으로 줄을 세울 수 있다.
 *
 * 리뷰 등록과 분리한 이유는 도장과 같다. 갱신이 늦어지거나 실패해도
 * 사용자의 리뷰는 이미 저장돼 있어야 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbeddingService {

    /** AI 와 정한 재료 수. */
    static final int TAG_LIMIT = 5;
    static final int REVIEW_LIMIT = 5;

    private final EmbeddingClient embeddingClient;
    private final StoreRepository storeRepository;
    private final StoreTagCountRepository storeTagCountRepository;
    private final ReviewRepository reviewRepository;
    private final PlaceEmbeddingRepository placeEmbeddingRepository;

    /**
     * 반드시 리뷰 트랜잭션이 커밋된 뒤에 불러야 한다 —
     * 커밋 전에는 방금 쓴(지운) 리뷰가 재료에 반영되지 않는다.
     *
     * 실패는 모두 삼킨다. 재시도하지 않는 것도 의도다 —
     * 다음 리뷰가 들어오면 어차피 같은 가게를 다시 갱신한다.
     */
    @Async("embeddingExecutor")
    public void refreshAsync(UUID storeId) {
        try {
            refresh(storeId);
        } catch (Exception e) {
            log.warn("임베딩 갱신 실패: storeId={} / {}", storeId, e.toString());
        }
    }

    /** 실제 축(is_demo = false)만 갱신한다. 시연 리뷰는 임베딩에 넣지 않는다. */
    void refresh(UUID storeId) {
        Store store = storeRepository.findById(storeId).orElse(null);
        if (store == null) {
            placeEmbeddingRepository.delete(storeId, false);
            return;
        }
        List<String> reviews = reviewRepository.findEmbeddingTexts(storeId, PageRequest.of(0, REVIEW_LIMIT));
        if (reviews.isEmpty()) {
            // 공개 리뷰가 하나도 없다 — 남은 벡터는 지워진(블라인드된) 리뷰로 만든 것이다.
            placeEmbeddingRepository.delete(storeId, false);
            return;
        }
        List<String> tags = storeTagCountRepository.findByStore_StoreIdAndDemoOrderByCountDesc(storeId, false).stream()
                .filter(count -> count.getCount() > 0)
                .limit(TAG_LIMIT)
                .map(count -> count.getTag().code())
                .toList();

        embeddingClient.store(new EmbeddingClient.StoreText(store.getName(), store.getType(), tags, reviews))
                .ifPresent(vector -> placeEmbeddingRepository.upsert(storeId, false, vector));
    }

    /**
     * 사용자가 고른 태그를 같은 벡터 공간의 한 점으로 바꿔 받는다.
     *
     * 여기만 동기다 — 추천 결과를 만드는 데 필요한 값이라 기다려야 한다.
     * 그래서 타임아웃도 따로(3초) 짧게 잡혀 있다.
     *
     * @return 기준 벡터. 태그가 없거나 AI가 답하지 않으면 null —
     *         부르는 쪽은 그대로 거리순 폴백으로 간다
     */
    public float[] queryEmbedding(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        try {
            return embeddingClient.query(tags).orElse(null);
        } catch (Exception e) {
            // 추천을 실패로 끝내지 않는다. 순서가 거리순이 될 뿐 코스는 나간다.
            log.warn("기준 벡터 조회 실패 (거리순으로 대체): tags={} / {}", tags, e.toString());
            return null;
        }
    }
}
