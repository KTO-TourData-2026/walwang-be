package com.server.walwang_be.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 유저가 저장해 둔 코스.
 *
 * 어디를 갈지(출발 좌표, 가게와 방문 순서)만 저장한다.
 *
 * 경로선·거리·소요시간은 담지 않는다 — 티맵에서 얻은 값이라
 * 약관상 24시간을 넘겨 보관할 수 없다. 조회할 때마다 다시 계산한다.
 */
@Entity
@Table(name = "saved_courses")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavedCourse {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "course_id")
    private UUID courseId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 100)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "dog_size", nullable = false, length = 20)
    private DogSize dogSize;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "saved_course_purposes",
            joinColumns = @JoinColumn(name = "course_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 30)
    private Set<CoursePurpose> purposes = EnumSet.noneOf(CoursePurpose.class);

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CourseDuration duration;

    @Column(length = 500)
    private String description;

    /**
     * 코스에 담긴 가게. 코스가 지워지면 함께 사라져야 하므로 cascade + orphanRemoval을 건다.
     * 방문 순서대로 꺼내야 화면에 그대로 그릴 수 있다.
     */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL,
            orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("arrivalOrder ASC")
    private List<SavedCourseStore> stores = new ArrayList<>();

    /**
     * 출발 좌표. 저장할 때 서버가 첫 가게의 좌표로 채운다 — 프론트에서 받지 않는다.
     * 가게가 아니라 saved_course_stores(store_id FK)에는 넣을 수 없어 코스에 둔다.
     *
     * 이 컬럼이 생기기 전에 저장한 코스는 null이다 — 조회 때 첫 가게를 출발점으로 삼으므로
     * 새로 저장한 코스와 결과가 같다.
     */
    @Column(name = "start_lat")
    private Double startLat;

    @Column(name = "start_lng")
    private Double startLng;

    /**
     * 출발 가게. 가게에서 출발한 코스만 채운다 — 지도 중심에서 출발한 코스는 비어 있고,
     * 조회 때 첫 가게부터 보여준다(API 명세서 v2, POST /courses).
     *
     * start_lat / start_lng 를 대신한다. 두 컬럼은 더 이상 쓰지 않으며 나중에 삭제한다 —
     * 첫 가게 좌표를 출발점으로 넣던 탓에 출발점이 없는 코스와 구분되지 않았다.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "start_store_id")
    private Store startStore;

    /** 시연 중에 저장한 코스인지. 조회는 항상 이 값으로 갈라진다. */
    @Column(name = "is_demo", nullable = false)
    private boolean demo;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private SavedCourse(User user, String title, DogSize dogSize,
                        Collection<CoursePurpose> purposes, CourseDuration duration,
                        String description, Double startLat, Double startLng, Store startStore,
                        boolean demo) {
        this.user = user;
        this.demo = demo;
        this.startLat = startLat;
        this.startLng = startLng;
        this.startStore = startStore;
        this.title = title;
        this.dogSize = dogSize;
        this.purposes = (purposes == null || purposes.isEmpty())
                ? EnumSet.noneOf(CoursePurpose.class)
                : EnumSet.copyOf(purposes);
        this.duration = duration;
        this.description = description;
        this.createdAt = Instant.now();
    }

    /** 제목만 바꾼다. 코스 내용(가게·경로·거리)은 저장된 그대로 둔다. */
    public void rename(String title) {
        this.title = title;
    }

    /** 방문 순서는 넘겨받은 목록의 순서를 그대로 따른다. */
    public void addStore(Store store, int arrivalOrder) {
        stores.add(SavedCourseStore.builder()
                .course(this)
                .store(store)
                .arrivalOrder(arrivalOrder)
                .build());
    }
}
