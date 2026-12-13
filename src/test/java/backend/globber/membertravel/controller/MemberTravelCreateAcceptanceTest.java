package backend.globber.membertravel.controller;

import static org.assertj.core.api.Assertions.assertThat;

import backend.globber.auth.domain.Member;
import backend.globber.auth.domain.constant.AuthProvider;
import backend.globber.auth.domain.constant.Role;
import backend.globber.auth.repository.MemberRepository;
import backend.globber.auth.util.JwtTokenProvider;
import backend.globber.city.domain.City;
import backend.globber.city.repository.CityRepository;
import backend.globber.city.service.RedisWarmUp;
import backend.globber.membertravel.repository.MemberTravelCityRepository;
import backend.globber.membertravel.repository.MemberTravelRepository;
import backend.globber.support.PostgresTestConfig;
import backend.globber.support.RedisTestConfig;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 여행지(도시) 추가 API가 중복·동시 요청에도 500 없이 같은 결과를 내는지 확인한다(GLB-403, #122).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = RedisTestConfig.Initializer.class)
@Import({RedisTestConfig.class, PostgresTestConfig.class})
class MemberTravelCreateAcceptanceTest {

    private static final int CONCURRENCY = 8;
    private static final int ROUNDS = 3;

    @MockitoBean
    private RedisWarmUp redisWarmUp;

    @LocalServerPort
    private int port;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private MemberTravelRepository memberTravelRepository;

    @Autowired
    private MemberTravelCityRepository memberTravelCityRepository;

    @Autowired
    private CityRepository cityRepository;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
        executor = Executors.newFixedThreadPool(CONCURRENCY);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("이미 추가한 도시를 다시 추가하면 201이고 중복 없이 현재 여행지를 돌려준다")
    void addAlreadyAddedCity_isIdempotent() {
        // given
        Member me = saveMember();
        String token = token(me);
        Map<String, Object> city = cityBody(uniqueCityName());
        post(token, List.of(city));

        // when & then
        List<String> names = post(token, List.of(city));
        assertThat(names).containsExactly((String) city.get("cityName"));
        assertThat(mtcCount(me)).isEqualTo(1);
    }

    @Test
    @DisplayName("한 요청에 같은 도시가 두 번 있으면 한 번만 추가한다")
    void duplicateCityInOneRequest_addedOnce() {
        // given
        Member me = saveMember();
        Map<String, Object> city = cityBody(uniqueCityName());

        // when
        List<String> names = post(token(me), List.of(city, city));

        // then
        assertThat(names).containsExactly((String) city.get("cityName"));
        assertThat(mtcCount(me)).isEqualTo(1);
    }

    @Test
    @DisplayName("기존 도시 A가 있는 회원이 [A, 새 도시 B, A]를 보내면 A와 B가 한 번씩만 남는다")
    void existingAndNewCitiesMixedInOneRequest_eachAddedOnce() {
        // given
        Member me = saveMember();
        String token = token(me);
        Map<String, Object> cityA = cityBody(uniqueCityName());
        Map<String, Object> cityB = cityBody(uniqueCityName());
        post(token, List.of(cityA));

        // when
        List<String> names = post(token, List.of(cityA, cityB, cityA));

        // then
        assertThat(names).containsExactlyInAnyOrder((String) cityA.get("cityName"), (String) cityB.get("cityName"));
        assertThat(mtcCount(me)).isEqualTo(2);
    }

    @Test
    @DisplayName("이미 있는 도시를 좌표만 다르게 보내도 기존 도시를 쓴다")
    void existingCityWithDifferentCoordinates_reusesCity() {
        // given
        String name = uniqueCityName();
        City existing = cityRepository.save(City.builder()
                .cityName(name).countryName("대한민국").countryCode("KOR").lat(37.0).lng(127.0).build());
        Map<String, Object> body = cityBody(name);
        body.put("lat", 35.1);
        body.put("lng", 129.0);

        // when
        post(token(saveMember()), List.of(body));

        // then
        Integer cities = jdbcTemplate.queryForObject(
                "select count(*) from city where country_code = 'KOR' and city_name = ?", Integer.class, name);
        assertThat(cities).isEqualTo(1);
        assertThat(cityRepository.findById(existing.getCityId())).isPresent();
    }

    @Test
    @DisplayName("같은 회원이 첫 여행지 추가를 동시에 여러 번 보내도(중복 클릭) 모두 201이고 여행 기록·도시가 하나씩만 생긴다")
    void concurrentFirstSubmitBySameMember_noServerError() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            // given: 여행 기록(member_travel)이 아직 없는 회원과 처음 보는 도시
            Member me = saveMember();
            String token = token(me);
            Map<String, Object> city = cityBody(uniqueCityName());

            // when
            List<Integer> statuses = concurrently(() -> postStatus(token, List.of(city)));

            // then
            assertThat(statuses).as("round %d", round).containsOnly(201);
            Integer travels = jdbcTemplate.queryForObject(
                    "select count(*) from member_travel where member_id = ?", Integer.class, me.getId());
            assertThat(travels).isEqualTo(1);
            assertThat(mtcCount(me)).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("여러 회원이 아직 없는 같은 도시를 동시에 추가해도 모두 201이고 도시는 하나만 생긴다")
    void concurrentNewCityByDifferentMembers_noServerError() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            // given
            String name = uniqueCityName();
            Map<String, Object> city = cityBody(name);
            List<String> tokens = new ArrayList<>();
            for (int i = 0; i < CONCURRENCY; i++) {
                tokens.add(token(saveMember()));
            }

            // when
            List<Integer> statuses = concurrentlyEach(tokens, token -> postStatus(token, List.of(city)));

            // then
            assertThat(statuses).as("round %d", round).containsOnly(201);
            Integer cities = jdbcTemplate.queryForObject(
                    "select count(*) from city where country_code = 'KOR' and city_name = ?", Integer.class, name);
            assertThat(cities).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("여행 기록이 있는 회원이 같은 도시 추가를 동시에 보내도 모두 201이고 한 번만 추가된다")
    void concurrentSameCityByExistingTraveler_noServerError() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            // given: 이미 다른 도시가 있는 회원
            Member me = saveMember();
            String token = token(me);
            post(token, List.of(cityBody(uniqueCityName())));
            Map<String, Object> city = cityBody(uniqueCityName());

            // when
            List<Integer> statuses = concurrently(() -> postStatus(token, List.of(city)));

            // then
            assertThat(statuses).as("round %d", round).containsOnly(201);
            assertThat(mtcCount(me)).isEqualTo(2);
        }
    }

    private List<Integer> concurrently(java.util.concurrent.Callable<Integer> task) throws Exception {
        List<String> slots = new ArrayList<>();
        for (int i = 0; i < CONCURRENCY; i++) {
            slots.add("slot");
        }
        return concurrentlyEach(slots, ignored -> task.call());
    }

    private <T> List<Integer> concurrentlyEach(List<T> inputs, ThrowingFunction<T, Integer> task) throws Exception {
        CountDownLatch ready = new CountDownLatch(inputs.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (T input : inputs) {
            futures.add(executor.submit(() -> {
                ready.countDown();
                start.await();
                return task.apply(input);
            }));
        }
        ready.await(10, TimeUnit.SECONDS);
        start.countDown();
        List<Integer> results = new ArrayList<>();
        for (Future<Integer> future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        return results;
    }

    @FunctionalInterface
    private interface ThrowingFunction<T, R> {
        R apply(T input) throws Exception;
    }

    private List<String> post(String token, List<Map<String, Object>> body) {
        return RestAssured.given()
                .contentType(ContentType.JSON)
                .header("Authorization", token)
                .body(body)
                .when()
                .post("/api/v1/member-travels")
                .then()
                .statusCode(201)
                .extract()
                .jsonPath()
                .getList("data.travels[0].cities.cityName", String.class);
    }

    private int postStatus(String token, List<Map<String, Object>> body) {
        return RestAssured.given()
                .contentType(ContentType.JSON)
                .header("Authorization", token)
                .body(body)
                .when()
                .post("/api/v1/member-travels")
                .then()
                .extract()
                .statusCode();
    }

    private int mtcCount(Member member) {
        Integer count = jdbcTemplate.queryForObject("""
                select count(*) from member_travel_city mtc
                join member_travel mt on mt.id = mtc.member_travel_id
                where mt.member_id = ?
                """, Integer.class, member.getId());
        return count == null ? 0 : count;
    }

    private Map<String, Object> cityBody(String cityName) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("countryName", "대한민국");
        body.put("cityName", cityName);
        body.put("lat", 37.5665);
        body.put("lng", 126.9780);
        body.put("countryCode", "KOR");
        return body;
    }

    private String uniqueCityName() {
        return "추가테스트-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String token(Member member) {
        return jwtTokenProvider.createAccessToken(member.getEmail(), List.of(Role.ROLE_USER.name()));
    }

    private Member saveMember() {
        return memberRepository.save(Member.of(
                "create-test-" + UUID.randomUUID() + "@example.com",
                "추가테스트유저",
                "password",
                AuthProvider.KAKAO,
                List.of(Role.ROLE_USER),
                UUID.randomUUID().toString().substring(0, 6)
        ));
    }
}
