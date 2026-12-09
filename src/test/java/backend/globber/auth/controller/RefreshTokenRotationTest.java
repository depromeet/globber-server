package backend.globber.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import backend.globber.auth.domain.Member;
import backend.globber.auth.domain.constant.AuthProvider;
import backend.globber.auth.domain.constant.Role;
import backend.globber.auth.repository.MemberRepository;
import backend.globber.auth.service.TokenService;
import backend.globber.auth.util.JwtTokenProvider;
import backend.globber.city.service.RedisWarmUp;
import backend.globber.support.PostgresTestConfig;
import backend.globber.support.RedisTestConfig;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "jwt.refresh-rotation-grace-seconds=2")
@ContextConfiguration(initializers = RedisTestConfig.Initializer.class)
@Import({PostgresTestConfig.class, RedisTestConfig.class})
@DirtiesContext
class RefreshTokenRotationTest {

    private static final String REISSUE = "/api/v1/auth/reissue";

    @MockitoBean
    private RedisWarmUp redisWarmUp;

    @LocalServerPort
    private int port;

    @Value("${jwt.secret}")
    private String secretKey;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private Member member;
    private String initialRefreshToken;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
        member = memberRepository.save(Member.of(
            "rotation-" + UUID.randomUUID() + "@example.com", "테스트유저", "password",
            AuthProvider.KAKAO, List.of(Role.ROLE_USER), UUID.randomUUID().toString().substring(0, 6)));
        initialRefreshToken = jwtTokenProvider.createRefreshToken();
        tokenService.updateRefreshToken(member.getEmail(), initialRefreshToken);
    }

    private String expiredAccessToken() {
        Date expiration = new Date(System.currentTimeMillis() - 60_000);
        return "Bearer " + Jwts.builder()
            .setSubject(member.getEmail())
            .claim("role", List.of(Role.ROLE_USER.name()))
            .setIssuedAt(new Date(expiration.getTime() - 60_000))
            .setExpiration(expiration)
            .signWith(SignatureAlgorithm.HS256, secretKey)
            .compact();
    }

    private Response reissue(String refreshToken) {
        return RestAssured.given()
            .header("Authorization", expiredAccessToken())
            .cookie("RefreshToken", refreshToken)
            .when()
            .post(REISSUE);
    }

    private String refreshCookie(Response response) {
        return response.getCookie("RefreshToken");
    }

    @Test
    @DisplayName("재발급하면 새 리프레시 토큰을 쿠키로 주고, 응답 본문에는 리프레시 토큰을 넣지 않는다")
    void reissue_rotatesAndHidesRefreshTokenInBody() {
        // when
        Response response = reissue(initialRefreshToken);

        // then
        response.then().statusCode(200)
            .body("data.accessToken", notNullValue())
            .body("data.refreshToken", nullValue());
        String rotated = refreshCookie(response);
        assertThat(rotated).isNotBlank().isNotEqualTo(initialRefreshToken);
        reissue(rotated).then().statusCode(200);
    }

    @Test
    @DisplayName("유예 시간 안에 이전 토큰으로 다시 요청하면 성공하고 이미 교체된 같은 토큰을 받는다")
    void reissue_withinGrace_convergesOnCurrentToken() {
        // given
        String rotated = refreshCookie(reissue(initialRefreshToken));

        // when
        Response again = reissue(initialRefreshToken);

        // then
        again.then().statusCode(200).body("data.accessToken", notNullValue());
        assertThat(refreshCookie(again)).isEqualTo(rotated);
        reissue(rotated).then().statusCode(200);
    }

    @Test
    @DisplayName("동시에 같은 토큰으로 재발급해도 유효한 리프레시 토큰은 하나로 모인다")
    void reissue_concurrent_singleValidToken() throws Exception {
        // given
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Response>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Response> call = () -> {
                start.await();
                return reissue(initialRefreshToken);
            };
            futures.add(pool.submit(call));
        }

        // when
        start.countDown();
        Set<String> issued = new HashSet<>();
        for (Future<Response> future : futures) {
            Response response = future.get();
            assertThat(response.statusCode()).isEqualTo(200);
            issued.add(refreshCookie(response));
        }
        pool.shutdown();

        // then
        assertThat(issued).hasSize(1);
        reissue(issued.iterator().next()).then().statusCode(200);
    }

    @Test
    @DisplayName("유예 시간이 지난 이전 토큰을 다시 쓰면 401이고, 그 회원의 리프레시 토큰을 모두 무효화한다")
    void reissue_reuseAfterGrace_revokesAll() throws Exception {
        // given
        String rotated = refreshCookie(reissue(initialRefreshToken));
        Thread.sleep(2_500);

        // when & then
        reissue(initialRefreshToken).then().statusCode(401).body("status", equalTo("fail"));
        reissue(rotated).then().statusCode(401);
    }

    @Test
    @DisplayName("로그아웃하면 현재·이전 리프레시 토큰이 모두 무효가 된다")
    void logout_clearsCurrentAndGrace() {
        // given
        String rotated = refreshCookie(reissue(initialRefreshToken));
        String accessToken = jwtTokenProvider.createAccessToken(member.getEmail(), List.of(Role.ROLE_USER.name()));

        // when
        RestAssured.given().header("Authorization", accessToken)
            .when().post("/api/v1/auth/logout").then().statusCode(200);

        // then
        reissue(rotated).then().statusCode(401);
        reissue(initialRefreshToken).then().statusCode(401);
        assertThat(stringRedisTemplate.keys("refresh:*:" + member.getEmail())).isEmpty();
    }

    @Test
    @DisplayName("재발급 직후 다시 로그인하면 이전 기기의 유예 기록이 지워져, 이전 토큰으로는 재발급되지 않고 새 로그인 토큰은 그대로 쓸 수 있다")
    void login_afterRotation_clearsGraceAndKeepsNewLogin() {
        // given: 재발급으로 유예 기록(이전 토큰 → 교체된 토큰)이 생긴 상태
        refreshCookie(reissue(initialRefreshToken));
        String loginToken = jwtTokenProvider.createRefreshToken();

        // when: 다른 기기에서 로그인
        tokenService.updateRefreshToken(member.getEmail(), loginToken);

        // then: 직전·유예 키가 없고, 이전 토큰은 거절되며, 새 로그인 토큰은 살아 있다
        assertThat(stringRedisTemplate.hasKey("refresh:prev:" + member.getEmail())).isFalse();
        assertThat(stringRedisTemplate.hasKey("refresh:grace:" + member.getEmail())).isFalse();
        assertThat(stringRedisTemplate.getExpire(member.getEmail())).isPositive();
        reissue(loginToken).then().statusCode(200);
    }

    @Test
    @DisplayName("로그인과 재발급을 동시에 실행해도, 새 로그인 토큰이 현재 토큰이면 직전·유예 기록이 남지 않는다")
    void login_concurrentWithReissue_neverLeavesStaleGrace() throws Exception {
        for (int round = 0; round < 20; round++) {
            // given: 재발급으로 한 번 교체된 상태에서 시작
            String rotated = refreshCookie(reissue(initialRefreshToken));
            String loginToken = jwtTokenProvider.createRefreshToken();
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            // 현재 토큰(rotated)으로 재발급해야 직전·유예 기록을 새로 쓰는 경로를 탄다
            Future<Response> reissueCall = pool.submit(() -> {
                start.await();
                return reissue(rotated);
            });
            Future<?> loginCall = pool.submit(() -> {
                start.await();
                tokenService.updateRefreshToken(member.getEmail(), loginToken);
                return null;
            });

            // when
            start.countDown();
            reissueCall.get();
            loginCall.get();
            pool.shutdown();

            // then: 어느 순서로 끝났든, 현재 토큰이 새 로그인 토큰이면 이전 기기용 직전·유예 기록은 없어야 한다
            String current = stringRedisTemplate.opsForValue().get(member.getEmail());
            if (current != null && current.contains(backend.globber.auth.domain.RefreshToken.hashOf(loginToken))) {
                assertThat(stringRedisTemplate.hasKey("refresh:prev:" + member.getEmail())).isFalse();
                assertThat(stringRedisTemplate.hasKey("refresh:grace:" + member.getEmail())).isFalse();
            }

            // 다음 라운드를 위해 초기 상태로 되돌린다
            initialRefreshToken = jwtTokenProvider.createRefreshToken();
            tokenService.updateRefreshToken(member.getEmail(), initialRefreshToken);
        }
    }
}
