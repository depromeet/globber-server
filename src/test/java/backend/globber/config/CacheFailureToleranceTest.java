package backend.globber.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import backend.globber.auth.domain.Member;
import backend.globber.auth.domain.constant.AuthProvider;
import backend.globber.auth.domain.constant.Role;
import backend.globber.auth.repository.MemberRepository;
import backend.globber.city.controller.dto.CityRequest;
import backend.globber.city.domain.City;
import backend.globber.city.repository.CityRepository;
import backend.globber.city.service.CityService;
import backend.globber.city.service.RedisWarmUp;
import backend.globber.membertravel.service.MemberTravelService;
import backend.globber.support.PostgresTestConfig;
import backend.globber.support.RedisTestConfig;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Redis(캐시 저장소)가 응답하지 않아도 캐시 때문에 요청이 실패하지 않는지 확인한다.
 */
@SpringBootTest
@ContextConfiguration(initializers = RedisTestConfig.Initializer.class)
@Import({RedisTestConfig.class, PostgresTestConfig.class})
class CacheFailureToleranceTest {

    @MockitoBean
    private RedisWarmUp redisWarmUp;

    @MockitoBean(name = "memberTravelCacheManager")
    private CacheManager memberTravelCacheManager;

    @Autowired
    private CityService cityService;

    @Autowired
    private MemberTravelService memberTravelService;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private CityRepository cityRepository;

    @BeforeEach
    void brokenCache() {
        Cache cache = mock(Cache.class);
        given(cache.getName()).willReturn("memberTravels");
        RedisConnectionFailureException down = new RedisConnectionFailureException("Unable to connect to Redis");
        willThrow(down).given(cache).get(any());
        willThrow(down).given(cache).put(any(), any());
        willThrow(down).given(cache).evict(any());
        willThrow(down).given(cache).clear();
        given(memberTravelCacheManager.getCache(anyString())).willReturn(cache);
    }

    private Member member() {
        return memberRepository.save(Member.of(
            "cache-down-" + UUID.randomUUID() + "@example.com", "캐시장애", "password",
            AuthProvider.KAKAO, List.of(Role.ROLE_USER), UUID.randomUUID().toString().substring(0, 6)));
    }

    @Test
    @DisplayName("캐시 저장소 장애 중에도 도시 수정·삭제는 성공한다")
    void cityUpdateAndDelete_surviveCacheFailure() {
        // given
        Member member = member();
        City city = cityRepository.save(City.builder()
            .cityName("장애도시-" + UUID.randomUUID().toString().substring(0, 8))
            .countryName("대한민국").countryCode("KOR").lat(37.5).lng(127.0).build());

        // when & then
        assertThatCode(() -> cityService.updateCity(member.getId(), city.getCityId(),
            new CityRequest("장애수정-" + UUID.randomUUID().toString().substring(0, 6), "대한민국", 37.6, 127.1, "KOR")))
            .doesNotThrowAnyException();
        assertThatCode(() -> cityService.deleteCity(member.getId(), city.getCityId()))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("캐시 저장소 장애 중에도 내 여행지 조회는 DB에서 읽어 성공한다")
    void memberTravelRetrieve_survivesCacheFailure() {
        // given
        Member member = member();

        // when & then
        assertThatCode(() -> memberTravelService.retrieveMemberTravel(member.getId()))
            .doesNotThrowAnyException();
    }
}
