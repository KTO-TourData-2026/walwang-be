package com.server.walwang_be.service;

import com.server.walwang_be.dto.CourseLegResponse;
import com.server.walwang_be.dto.CourseComposeRequest;
import com.server.walwang_be.dto.CourseRecommendRequest;
import com.server.walwang_be.dto.CourseResponse;
import com.server.walwang_be.dto.CourseSaveRequest;
import com.server.walwang_be.dto.CourseStoreResponse;
import com.server.walwang_be.dto.NearbyPlaceResponse;
import com.server.walwang_be.dto.SavedCourseSummaryResponse;
import com.server.walwang_be.entity.CourseDuration;
import com.server.walwang_be.entity.CoursePurpose;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.SavedCourse;
import com.server.walwang_be.entity.SavedCourseStore;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.entity.StoreSizeStatus;
import com.server.walwang_be.entity.StoreTagCount;
import com.server.walwang_be.repo.SavedCourseRepository;
import com.server.walwang_be.repo.StoreRepository;
import com.server.walwang_be.repo.StoreSizeStatusRepository;
import com.server.walwang_be.client.TmapClient;
import com.server.walwang_be.repo.PlaceEmbeddingRepository;
import com.server.walwang_be.repo.StoreTagCountRepository;
import com.server.walwang_be.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 코스 추천과 저장.
 *
 * 추천은 지금 우리 DB의 가게만 보고 고른다. 나중에는 벡터 기반 추천 모델이
 * 외부 데이터까지 섞어 후보를 내려줄 예정이라, 이 클래스에서 바뀌는 건
 * recommend()가 후보를 얻어오는 부분 하나다 — 응답을 만드는 코드는 그대로 쓴다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CourseService {

    /** 성인 도보 속도(m/분). 4.2km/h 정도로 잡는다. */
    private static final double WALK_SPEED_METERS_PER_MINUTE = 70.0;
    /** 한 곳에 머무는 시간(분). 카페든 공원이든 일단 같게 본다. */
    private static final int DWELL_MINUTES_PER_STORE = 30;

    private final StoreRepository storeRepository;
    private final StoreSizeStatusRepository storeSizeStatusRepository;
    private final StoreTagCountRepository storeTagCountRepository;
    private final SavedCourseRepository savedCourseRepository;
    private final UserRepository userRepository;
    private final PlaceEmbeddingRepository placeEmbeddingRepository;
    private final TmapClient tmapClient;
    private final NearbyPlaceFinder nearbyPlaceFinder;
    private final TourVerifier tourVerifier;
    private final StoreCandidates storeCandidates;
    private final EmbeddingService embeddingService;
    private final PlatformTransactionManager transactionManager;

    /**
     * 코스 추천.
     *
     * 조건에 맞는 곳이 모자라면 기준을 단계적으로 낮춘다 — 빈 코스를 주느니
     * 조금 어긋나더라도 갈 만한 곳을 주고 relaxed로 알리는 편이 낫다.
     */
    public CourseResponse recommend(CourseRecommendRequest request, boolean demo) {
        CourseDuration duration = request.duration();
        // 출발 가게가 있으면 그 가게 좌표가 지도 중심을 대신한다 (KAN-49).
        Store startStore = request.startStoreId() == null ? null : loadStore(request.startStoreId());
        double centerLat = startStore == null ? request.lat() : startStore.getLat();
        double centerLng = startStore == null ? request.lng() : startStore.getLng();
        // 공사 매칭은 검색 반경보다 넓게(반경 + 600m) 읽어 판정하고, 후보는 검색 반경으로 좁혀 받는다.
        // 지도·대안과 같은 셈이라 같은 가게는 어느 화면에서든 같은 판정을 받는다.
        TourVerifier.Scope scope = tourVerifier.within(
                centerLat, centerLng, duration.searchRadius());
        List<Store> nearby = scope.stores();

        // 공사 목록과 리뷰 점수, 두 갈래의 근거를 모아 후보를 고른다.
        Set<UUID> verified = scope.verified();
        Map<UUID, StoreSizeStatus> statusByStore = storeCandidates.statuses(nearby, request.dogSize(), demo);

        List<Store> pool = nearby.stream()
                .filter(store -> storeCandidates.hasEvidence(store, verified, statusByStore))
                .toList();
        List<Store> candidates = pool.stream()
                .filter(store -> matchesPurpose(store, request.purposes()))
                .toList();
        boolean relaxed = false;

        if (candidates.size() < duration.maxStores() && pool.size() > candidates.size()) {
            // 목적에 맞는 곳이 모자라면 목적만 내려놓는다.
            // 근거 조건(hasEvidence)은 어떤 경우에도 풀지 않는다 —
            // 추천해도 되는 곳인지를 가르는 기준이라 자리를 채우려고 양보할 수 없다.
            candidates = pool;
            relaxed = true;
        }

        // 유사도로 "어디를 갈지"를 먼저 정하고, 그 안에서 "어떤 순서로 걸을지"를 짠다.
        // 벡터를 못 받으면 예전처럼 후보 전체를 거리순 동선에 그대로 맡긴다.
        List<Store> selected = rankCandidates(candidates, request.tags(), demo)
                .map(ranked -> pickWithinWalkBudget(ranked, centerLat, centerLng, duration))
                .orElse(candidates);
        // 출발점 가게를 후보에서 빼지 않는다. 조건에 맞으면 거리 0이라 맨 먼저 담기고,
        // 출발점 바로 뒤에 다시 나온다(그 사이 구간은 0m/0분).
        List<Store> route = buildRoute(selected, centerLat, centerLng, duration.maxStores());
        if (startStore != null) {
            // 출발 가게는 조건과 상관없이 첫 가게다 — 이용자가 고른 곳이다. 자리는 maxStores 안에서 낸다.
            route = startingWith(startStore, route, duration.maxStores());
        }
        // 출발 가게는 주변 후보(nearby) 밖일 수 있어 그때만 경로 기준으로 다시 읽는다.
        Map<UUID, StoreSizeStatus> routeStatuses = startStore == null
                ? statusByStore
                : storeCandidates.statuses(route, request.dogSize(), demo);
        Point start = new Point(centerLat, centerLng);
        Walk walk = walk(route, start);

        return new CourseResponse(
                null,
                null,
                request.dogSize(),
                request.purposes(),
                duration,
                walk.distanceMeters(),
                walk.durationMinutes(),
                walk.path(),
                walk.legs(),
                null,
                relaxed,
                withStart(start, storeCandidates.toResponses(
                        route, routeStatuses, storeCandidates.tags(route, demo), demo)),
                nearbyPlaceFinder.around(route));
    }

    /** @param demo 시연 중에 저장한 코스는 시연 쪽에만 남는다. */
    @Transactional
    public UUID save(UUID userId, CourseSaveRequest request, boolean demo) {
        // 추천 응답을 그대로 돌려보내면 출발점의 nil UUID가 섞여 온다. 가게가 아니니 건너뛴다.
        List<UUID> storeIds = request.storeIds().stream()
                .filter(id -> !CourseStoreResponse.START_POINT_ID.equals(id))
                .toList();
        if (storeIds.isEmpty()) {
            throw new IllegalArgumentException("코스에 가게가 한 곳 이상 있어야 합니다.");
        }
        if (storeIds.size() > CourseComposeRequest.MAX_STORES) {
            throw new IllegalArgumentException("코스에는 가게를 " + CourseComposeRequest.MAX_STORES + "곳까지 담을 수 있습니다.");
        }
        List<Store> stores = loadStoresInOrder(storeIds);
        // 출발 좌표는 저장하지 않는다(처리방침). 가게에서 출발한 코스만 출발 가게를 남긴다 (KAN-49).
        Store startStore = request.startStoreId() == null ? null : loadStore(request.startStoreId());

        SavedCourse course = SavedCourse.builder()
                // 저장만 할 것이라 User를 실제로 읽어올 필요가 없다.
                .user(userRepository.getReferenceById(userId))
                .title(request.title())
                .dogSize(request.dogSize())
                .purposes(request.purposes())
                .duration(request.duration())
                .description(request.description())
                .startStore(startStore)
                .demo(demo)
                .build();

        // DB의 arrival_order는 가게만 1부터 센다. 출발점(응답의 0번)은 여기 들어가지 않는다.
        for (int i = 0; i < stores.size(); i++) {
            course.addStore(stores.get(i), i + 1);
        }
        return savedCourseRepository.save(course).getCourseId();
    }

    /**
     * 저장된 코스 조회. 남의 코스는 존재를 알려주지 않고 403으로 끊는다.
     *
     * DB 읽기와 외부 호출을 나눈다 (KAN-75). 코스·가게·상태는 짧은 읽기 트랜잭션에서 다 꺼내 두고,
     * 티맵(구간마다 최대 수 초)과 공사 API(주변 관광지)는 트랜잭션이 끝난 뒤에 부른다.
     * purposes·stores 는 지연 로딩이라 읽기 트랜잭션 안에서 꺼내야 한다 — open-in-view 에 기대지 않는다.
     *
     * 메서드에는 트랜잭션을 걸지 않는다. 컨트롤러에서 부르면 바깥 트랜잭션이 없어 읽기만 짧은 트랜잭션이 되고,
     * 바깥 트랜잭션 안에서 부르면(테스트) 거기에 참여해 같은 데이터를 본다.
     */
    public CourseResponse findOne(UUID userId, UUID courseId, boolean demo) {
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        LoadedCourse loaded = readOnly.execute(status -> {
            SavedCourse course = loadOwnedCourse(userId, courseId);

            // 지금 모드에 속하지 않는 코스는 내 것이어도 404로 끊는다 — 목록에 없는 코스를
            // 상세로는 열 수 있으면 모드를 나눈 의미가 없다. 여권 상세와 같은 규칙이다.
            // 소유자 확인이 먼저라 남의 코스가 모드에 따라 404와 403을 오가지는 않는다.
            if (course.isDemo() != demo) {
                throw new NoSuchElementException("존재하지 않는 코스입니다.");
            }

            List<Store> stores = course.getStores().stream()
                    .map(SavedCourseStore::getStore)
                    .toList();
            Map<UUID, StoreSizeStatus> statusByStore = storeCandidates.statuses(stores, course.getDogSize(), demo);
            // 가게가 하나도 남지 않은 코스는 출발점도 없다. walk·withStart가 빈 목록에서 먼저 돌아가
            // start를 읽지 않는다.
            Point start = stores.isEmpty() ? null : startOf(course, stores);
            return new LoadedCourse(course.getCourseId(), course.getTitle(), course.getDogSize(),
                    List.copyOf(course.getPurposes()), course.getDuration(), course.getDescription(),
                    stores, start,
                    storeCandidates.toResponses(stores, statusByStore, storeCandidates.tags(stores, demo), demo));
        });

        // 경로·거리·시간은 저장하지 않으므로 조회할 때마다 다시 얻는다.
        // 추천과 같은 출발점에서 같은 지점들을 이어야 같은 코스가 된다.
        Walk walk = walk(loaded.stores(), loaded.start());

        return new CourseResponse(
                loaded.id(),
                loaded.title(),
                loaded.dogSize(),
                loaded.purposes(),
                loaded.duration(),
                walk.distanceMeters(),
                walk.durationMinutes(),
                walk.path(),
                walk.legs(),
                loaded.description(),
                // 저장된 코스는 이미 확정된 결과라 완화 여부를 따지지 않는다.
                false,
                withStart(loaded.start(), loaded.storeResponses()),
                nearbyPlaceFinder.around(loaded.stores()));
    }

    /** findOne 이 읽기 트랜잭션에서 꺼내 오는 값. 엔티티 연관은 이 안에서 다 풀어 둔다. */
    private record LoadedCourse(UUID id, String title, DogSize dogSize, List<CoursePurpose> purposes,
                                CourseDuration duration, String description, List<Store> stores, Point start,
                                List<CourseStoreResponse> storeResponses) {
    }

    /**
     * 저장한 코스 목록. 최근에 저장한 것부터.
     *
     * 여기 EntityGraph는 컬렉션을 stores 하나만 끌어오므로 행이 곱해지지 않는다.
     * purposes를 더하는 순간 상세 조회와 같은 중복이 생기니 늘리지 않는다.
     */
    @Transactional(readOnly = true)
    public List<SavedCourseSummaryResponse> findMyCourses(UUID userId, boolean demo) {
        return savedCourseRepository.findByUser_UserIdAndDemoOrderByCreatedAtDesc(userId, demo).stream()
                .map(course -> {
                    List<Store> stores = course.getStores().stream()
                            .map(SavedCourseStore::getStore)
                            .toList();
                    // 목록은 직선 추정치로 채운다. 코스마다 티맵을 부르면
                    // 호출이 코스 수만큼 늘어나고, 미리보기에는 이 정도면 충분하다.
                    // 상세와 같이 출발점에서부터 센다. storeCount에는 출발점을 넣지 않는다.
                    double distance = stores.isEmpty() ? 0
                            : totalDistance(toWalkPath(stores, startOf(course, stores)));
                    return SavedCourseSummaryResponse.of(course, demo,
                            (int) Math.round(distance),
                            totalDuration(distance, stores.size()));
                })
                .toList();
    }

    /** 제목만 바꾼다. 남의 코스면 403, 없으면 404. */
    @Transactional
    public void rename(UUID userId, UUID courseId, String title) {
        loadOwnedCourse(userId, courseId).rename(title);
    }

    @Transactional
    public void delete(UUID userId, UUID courseId) {
        savedCourseRepository.delete(loadOwnedCourse(userId, courseId));
    }

    /**
     * POST /courses/compose (KAN-49). 이용자가 고른 가게들로 경로·거리만 다시 계산한다. 순서는 그대로 둔다.
     * 저장하지 않으므로 좌표도 남지 않는다.
     */
    // 트랜잭션 밖 (KAN-75). 가게·상태 읽기는 레포지토리 호출마다 짧게 끝나고, 티맵·공사 API 는 그 뒤에 부른다.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public CourseResponse compose(CourseComposeRequest request, boolean demo) {
        List<UUID> storeIds = request.storeIds().stream()
                .filter(id -> id != null && !CourseStoreResponse.START_POINT_ID.equals(id))
                .toList();
        if (storeIds.size() < CourseComposeRequest.MIN_STORES || storeIds.size() > CourseComposeRequest.MAX_STORES) {
            throw new IllegalArgumentException("가게는 " + CourseComposeRequest.MIN_STORES + "~"
                    + CourseComposeRequest.MAX_STORES + "곳이어야 합니다.");
        }
        if (storeIds.stream().distinct().count() != storeIds.size()) {
            throw new IllegalArgumentException("같은 가게를 두 번 넣을 수 없습니다.");
        }
        if (request.startStoreId() == null && (request.lat() == null) != (request.lng() == null)) {
            throw new IllegalArgumentException("lat·lng 는 함께 보내야 합니다.");
        }
        List<Store> stores = loadStoresInOrder(storeIds);
        Point start;
        if (request.startStoreId() != null) {
            Store startStore = loadStore(request.startStoreId());
            start = new Point(startStore.getLat(), startStore.getLng());
        } else if (request.lat() != null) {
            start = new Point(request.lat(), request.lng());
        } else {
            start = new Point(stores.get(0).getLat(), stores.get(0).getLng());
        }

        Map<UUID, StoreSizeStatus> statusByStore = storeCandidates.statuses(stores, request.dogSize(), demo);
        Walk walk = walk(stores, start);
        return new CourseResponse(
                null,
                null,
                request.dogSize(),
                List.of(),
                request.duration(),
                walk.distanceMeters(),
                walk.durationMinutes(),
                walk.path(),
                walk.legs(),
                null,
                false,
                withStart(start, storeCandidates.toResponses(
                        stores, statusByStore, storeCandidates.tags(stores, demo), demo)),
                nearbyPlaceFinder.around(stores));
    }

    private Store loadStore(UUID storeId) {
        return storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("존재하지 않는 가게입니다."));
    }

    /** first 를 맨 앞에 두고, 이미 있으면 그 자리에서 빼고, maxStores 를 넘으면 뒤에서 자른다. */
    static List<Store> startingWith(Store first, List<Store> route, int maxStores) {
        List<Store> result = new ArrayList<>(maxStores);
        result.add(first);
        for (Store store : route) {
            if (result.size() >= maxStores) {
                break;
            }
            if (!store.getStoreId().equals(first.getStoreId())) {
                result.add(store);
            }
        }
        return result;
    }

    private SavedCourse loadOwnedCourse(UUID userId, UUID courseId) {
        SavedCourse course = savedCourseRepository.findWithStoresByCourseId(courseId)
                .orElseThrow(() -> new NoSuchElementException("존재하지 않는 코스입니다."));

        if (!course.getUser().getUserId().equals(userId)) {
            throw new AccessDeniedException("자신이 저장한 코스만 볼 수 있습니다.");
        }
        return course;
    }

    /**
     * 저장된 코스의 출발점.
     *
     * 출발 좌표를 남기기 전에 저장한 코스(start_lat이 null)는 첫 가게에서 출발한 것으로 본다 —
     * 첫 구간이 0m라 거리는 예전 조회값 그대로이고, 응답 모양은 새 코스와 같아진다.
     *
     * @param stores 비어 있지 않아야 한다
     */
    private Point startOf(SavedCourse course, List<Store> stores) {
        if (course.getStartStore() != null) {
            return new Point(course.getStartStore().getLat(), course.getStartStore().getLng());
        }
        // 12/24 전에 저장한 코스는 첫 가게 좌표가 여기 들어 있다. 첫 가게 좌표라 결과가 같다.
        if (course.getStartLat() != null && course.getStartLng() != null) {
            return new Point(course.getStartLat(), course.getStartLng());
        }
        Store first = stores.get(0);
        return new Point(first.getLat(), first.getLng());
    }

    /**
     * 출발점 항목을 맨 앞에 붙인다. 추천과 조회가 같은 자리에서 붙여야 두 응답이 같은 모양이 된다.
     *
     * 갈 곳이 하나도 없으면 붙이지 않는다 — 출발점만 있는 코스는 코스가 아니고,
     * 화면은 빈 stores로 "결과 없음"을 가른다.
     */
    private List<CourseStoreResponse> withStart(Point start, List<CourseStoreResponse> stores) {
        if (stores.isEmpty()) {
            return stores;
        }
        List<CourseStoreResponse> withStart = new ArrayList<>(stores.size() + 1);
        withStart.add(CourseStoreResponse.startPoint(start.lat(), start.lng()));
        withStart.addAll(stores);
        return withStart;
    }

    /**
     * 요청한 순서를 그대로 지킨다 — 순서가 곧 방문 순서라 정렬이 바뀌면 코스가 달라진다.
     * findAllById는 순서를 보장하지 않으므로 한 번 읽어 맵으로 되짚는다.
     */
    private List<Store> loadStoresInOrder(List<UUID> storeIds) {
        Map<UUID, Store> found = storeRepository.findAllById(storeIds).stream()
                .collect(Collectors.toMap(Store::getStoreId, store -> store));

        List<Store> ordered = new ArrayList<>(storeIds.size());
        for (UUID storeId : storeIds) {
            Store store = found.get(storeId);
            if (store == null) {
                throw new NoSuchElementException("존재하지 않는 가게입니다: " + storeId);
            }
            ordered.add(store);
        }
        return ordered;
    }

    /**
     * 후보를 벡터 유사도순으로 줄 세운다.
     *
     * 실제 모드에는 리뷰가 없어 임베딩도 없는데, 그건 오류가 아니라 정상 경로다 —
     * 시연이든 아니든 같은 코드가 돌고 파라미터만 달라진다.
     *
     * 기준 벡터는 사용자가 고른 태그로 AI에서 받아온다. 태그가 없거나 AI가 답하지
     * 않으면 null이 온다.
     *
     * @return 유사도순 후보. 줄을 세우지 못했으면 비어 있다 —
     *         부르는 쪽은 후보를 손대지 않고 거리순으로 간다
     */
    private Optional<List<Store>> rankCandidates(List<Store> candidates, List<String> tags, boolean demo) {
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        List<UUID> ids = candidates.stream().map(Store::getStoreId).toList();
        if (!placeEmbeddingRepository.existsAny(ids, demo)) {
            // 임베딩이 하나도 없다 -> 거리순으로 간다. AI를 부를 필요도 없다.
            return Optional.empty();
        }
        float[] query = embeddingService.queryEmbedding(tags);
        if (query == null) {
            return Optional.empty();
        }
        List<UUID> ranked = placeEmbeddingRepository.rankBySimilarity(query, ids, demo);
        if (ranked.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, Store> byId = candidates.stream()
                .collect(Collectors.toMap(Store::getStoreId, store -> store));

        List<Store> ordered = new ArrayList<>(candidates.size());
        ranked.forEach(id -> {
            Store store = byId.remove(id);
            if (store != null) {
                ordered.add(store);
            }
        });
        // 임베딩이 없는 후보는 뒤에 붙인다. 버리면 코스가 짧아진다.
        ordered.addAll(byId.values());
        return Optional.of(ordered);
    }

    /**
     * 유사도 상위부터 코스에 담되, 총 도보 거리가 예산을 넘기면 그 곳은 건너뛰고
     * 다음 후보로 넘어간다.
     *
     * 유사도만 보고 뽑으면 잘 맞는 세 곳이 3km씩 떨어져 있는 코스가 나온다 —
     * 하나하나는 맞는 추천인데 묶어 놓으면 걸어서 갈 수 없다.
     *
     * 거리는 직선 추정이다. 실제 도보는 이보다 조금 더 나오지만,
     * 티맵을 후보 조합마다 부를 수는 없어 여기서는 추정으로 거른다.
     *
     * 예산 안에 드는 곳이 하나도 없으면 손대지 않고 돌려준다 —
     * 빈 코스를 주느니 거리순으로라도 채우는 편이 낫다.
     */
    private List<Store> pickWithinWalkBudget(List<Store> ranked, double lat, double lng,
                                             CourseDuration duration) {
        List<Store> picked = new ArrayList<>(duration.maxStores());

        for (Store candidate : ranked) {
            if (picked.size() == duration.maxStores()) {
                break;
            }
            List<Store> tentative = new ArrayList<>(picked);
            tentative.add(candidate);

            if (walkDistance(tentative, lat, lng) <= duration.maxWalkMeters()) {
                picked.add(candidate);
            }
        }
        return picked.isEmpty() ? ranked : picked;
    }

    /** 고른 곳들을 실제 동선(최근접 이웃)으로 이었을 때의 직선 추정 거리. */
    private double walkDistance(List<Store> stores, double lat, double lng) {
        List<Store> route = buildRoute(stores, lat, lng, stores.size());
        return totalDistance(toWalkPath(route, new Point(lat, lng)));
    }

    /**
     * 가까운 곳부터 차례로 이어 붙인다(최근접 이웃).
     *
     * 최적 경로는 아니지만, 지도 중심에서 출발해 계속 가장 가까운 다음 지점으로 가므로
     * 왔다 갔다 하는 동선은 나오지 않는다. 길찾기 API가 붙으면 이 자리를 대체한다.
     */
    private List<Store> buildRoute(List<Store> candidates, double lat, double lng, int maxStores) {
        List<Store> remaining = new ArrayList<>(candidates);
        List<Store> route = new ArrayList<>(Math.min(maxStores, remaining.size()));

        double currentLat = lat;
        double currentLng = lng;

        while (!remaining.isEmpty() && route.size() < maxStores) {
            final double fromLat = currentLat;
            final double fromLng = currentLng;

            Store nearest = remaining.stream()
                    .min(Comparator.comparingDouble(store ->
                            GeoDistance.between(fromLat, fromLng, store.getLat(), store.getLng())))
                    .orElseThrow();

            route.add(nearest);
            remaining.remove(nearest);
            currentLat = nearest.getLat();
            currentLng = nearest.getLng();
        }
        return route;
    }

    /**
     * 실제 보행 경로. 출발점에서 가게를 차례로 잇는다.
     * 티맵이 알려준 길을 쓰고, 못 받으면 직선으로 대신한다.
     *
     * 추천과 저장 코스가 이 한 자리를 지난다 — 출발점과 가게가 같으면 같은 경로가 나온다.
     *
     * 실패해도 코스 자체는 그대로 내보낸다 — 경로선이 안 그려질 뿐이고,
     * 어디를 갈지는 이미 정해져 있기 때문이다.
     */
    private Walk walk(List<Store> route, Point start) {
        if (route.isEmpty()) {
            return new Walk(List.of(), List.of(), 0, 0);
        }
        List<TmapClient.Waypoint> waypoints = new ArrayList<>(route.size() + 1);
        waypoints.add(new TmapClient.Waypoint("출발점", start.lat(), start.lng()));
        route.forEach(store -> waypoints.add(
                new TmapClient.Waypoint(store.getName(), store.getLat(), store.getLng())));

        Optional<TmapClient.WalkRoute> found = tmapClient.walkRoute(waypoints);
        if (found.isPresent()) {
            TmapClient.WalkRoute walk = found.get();
            // 티맵이 준 시간은 걷는 시간뿐이라, 머무는 시간을 더해야 코스 소요시간이 된다.
            // 머무는 곳은 가게뿐이다 — 출발점은 세지 않는다.
            int minutes = (int) Math.round(walk.timeSeconds() / 60.0)
                    + route.size() * DWELL_MINUTES_PER_STORE;
            return new Walk(walk.path(), toLegs(walk.legs()),
                    walk.distanceMeters(), minutes);
        }
        // 경로선 없이 간다. 거리·시간은 직선 기준 추정으로 채운다.
        // legs는 비운다 — 직선으로 나눈 구간별 값은 실제로 걷는 거리가 아니라,
        // 화면에 "여기서 저기까지 320m"라고 적어 놓으면 틀린 값을 읽게 된다.
        double distance = totalDistance(toWalkPath(route, start));
        return new Walk(List.of(), List.of(), (int) Math.round(distance),
                totalDuration(distance, route.size()));
    }

    /**
     * 티맵 구간을 stores 배열 기준 인덱스로 옮긴다.
     *
     * waypoints와 응답 stores가 같은 순서(출발점, 가게들)라 i번째 구간이 곧 (i, i+1)이다.
     * 그래서 구간 합이 totalDistance와 맞는다.
     *
     * 5m 미만이라 티맵을 부르지 않은 구간도 거리 0으로 그대로 들어온다 —
     * 출발점과 첫 가게가 같은 곳이면 첫 구간이 그렇다.
     * 빼 버리면 뒤 구간의 인덱스가 한 칸씩 밀려 화면이 엉뚱한 지점 사이에 값을 적는다.
     */
    private List<CourseLegResponse> toLegs(List<TmapClient.RouteLeg> legs) {
        List<CourseLegResponse> result = new ArrayList<>(legs.size());
        for (int i = 0; i < legs.size(); i++) {
            TmapClient.RouteLeg leg = legs.get(i);
            result.add(new CourseLegResponse(i, i + 1,
                    leg.distanceMeters(), walkMinutes(leg.timeSeconds())));
        }
        return result;
    }

    /**
     * 구간의 걷는 시간을 분으로. 올려서 짧은 구간이 0분으로 사라지지 않게 한다 —
     * 40초 거리라도 화면에는 걸어야 할 구간으로 보여야 한다.
     *
     * 0초는 그대로 0분이다. 걷지 않아서 0인 구간(5m 미만이라 건너뛴, 같은 건물)이라
     * 여기까지 1분으로 올리면 없는 거리를 걷는 것처럼 보인다.
     */
    private int walkMinutes(int seconds) {
        return seconds <= 0 ? 0 : (seconds + 59) / 60;
    }

    /** 화면에 그릴 경로와 그 합계, 그리고 지점 사이 구간별 값. */
    private record Walk(List<List<Double>> path, List<CourseLegResponse> legs,
                        int distanceMeters, int durationMinutes) {
    }

    /** 코스의 출발 좌표. 추천은 요청 좌표, 저장 코스는 저장해 둔 좌표다. */
    private record Point(double lat, double lng) {
    }

    /** 출발점에서 가게를 차례로 잇는다. [[위도, 경도], ...] */
    private List<List<Double>> toWalkPath(List<Store> route, Point start) {
        if (route.isEmpty()) {
            return List.of();
        }
        List<List<Double>> path = new ArrayList<>(route.size() + 1);
        path.add(List.of(start.lat(), start.lng()));
        route.forEach(store -> path.add(List.of(store.getLat(), store.getLng())));
        return path;
    }

    private double totalDistance(List<List<Double>> walkPath) {
        double total = 0;
        for (int i = 1; i < walkPath.size(); i++) {
            List<Double> from = walkPath.get(i - 1);
            List<Double> to = walkPath.get(i);
            total += GeoDistance.between(from.get(0), from.get(1), to.get(0), to.get(1));
        }
        return total;
    }

    /** 걷는 시간 + 각 가게에 머무는 시간. */
    private int totalDuration(double distanceMeters, int storeCount) {
        return (int) Math.round(distanceMeters / WALK_SPEED_METERS_PER_MINUTE)
                + storeCount * DWELL_MINUTES_PER_STORE;
    }

    private boolean matchesPurpose(Store store, List<CoursePurpose> purposes) {
        return purposes.stream().anyMatch(purpose -> purpose.matches(store.getType()));
    }


}
