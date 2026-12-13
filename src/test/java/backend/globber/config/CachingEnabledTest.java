package backend.globber.config;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import backend.globber.auth.service.TokenService;
import backend.globber.city.controller.dto.CityRequest;
import backend.globber.city.service.CityService;

import static org.assertj.core.api.Assertions.assertThat;

import backend.globber.auth.domain.Member;
import backend.globber.auth.domain.constant.AuthProvider;
import backend.globber.auth.domain.constant.Role;
import backend.globber.auth.repository.MemberRepository;
import backend.globber.city.domain.City;
import backend.globber.city.repository.CityRepository;
import backend.globber.city.service.RedisWarmUp;
import backend.globber.membertravel.service.MemberTravelService;
import backend.globber.support.PostgresTestConfig;
import backend.globber.support.RedisTestConfig;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 테스트 전용 @EnableCaching 없이, 애플리케이션 설정만으로 캐시가 동작하는지 확인한다.
 */
@SpringBootTest
@ContextConfiguration(initializers = RedisTestConfig.Initializer.class)
@Import({RedisTestConfig.class, PostgresTestConfig.class})
class CachingEnabledTest {

    @MockitoBean
    private RedisWarmUp redisWarmUp;

    @Autowired
    private MemberTravelService memberTravelService;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private CityRepository cityRepository;

    @Autowired
    private CityService cityService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    @Qualifier("memberTravelCacheManager")
    private CacheManager memberTravelCacheManager;

    @Test
    @DisplayName("내 여행지 조회 결과가 memberTravels 캐시에 저장된다")
    void memberTravelRetrieve_isCached() {
        // given
        Member member = memberRepository.save(Member.of(
            "cache-" + UUID.randomUUID() + "@example.com", "캐시테스트", "password",
            AuthProvider.KAKAO, List.of(Role.ROLE_USER), UUID.randomUUID().toString().substring(0, 6)));

        // when
        memberTravelService.retrieveMemberTravel(member.getId());

        // then
        assertThat(memberTravelCacheManager.getCache("memberTravels").get(member.getId())).isNotNull();
    }

    @Test
    @DisplayName("캐시가 켜져도 국가 코드·도시 이름 조회는 반복 호출해도 정상 동작한다")
    void cityLookup_worksWithCachingEnabled() {
        // given
        String cityName = "캐시도시-" + UUID.randomUUID().toString().substring(0, 8);
        cityRepository.save(City.builder()
            .cityName(cityName).countryName("대한민국").countryCode("KOR").lat(37.5).lng(127.0).build());

        // when & then
        assertThat(cityRepository.findByCountryCodeAndCityName("KOR", cityName)).isPresent();
        assertThat(cityRepository.findByCountryCodeAndCityName("KOR", cityName)).isPresent();
    }

    private Member cachedMember() {
        Member member = memberRepository.save(Member.of(
            "cache-" + UUID.randomUUID() + "@example.com", "캐시테스트", "password",
            AuthProvider.KAKAO, List.of(Role.ROLE_USER), UUID.randomUUID().toString().substring(0, 6)));
        memberTravelService.retrieveMemberTravel(member.getId());
        assertThat(memberTravelCacheManager.getCache("memberTravels").get(member.getId())).isNotNull();
        return member;
    }

    private City savedCity() {
        return cityRepository.save(City.builder()
            .cityName("캐시도시-" + UUID.randomUUID().toString().substring(0, 8))
            .countryName("대한민국").countryCode("KOR").lat(37.5).lng(127.0).build());
    }

    @Test
    @DisplayName("관리자가 도시를 수정하면 모든 회원의 여행지 조회 캐시를 비운다")
    void cityUpdate_evictsAllMemberTravelCaches() {
        // given
        Member first = cachedMember();
        Member second = cachedMember();
        City city = savedCity();

        // when
        cityService.updateCity(first.getId(), city.getCityId(),
            new CityRequest("바뀐도시-" + UUID.randomUUID().toString().substring(0, 6), "대한민국", 37.6, 127.1, "KOR"));

        // then
        assertThat(memberTravelCacheManager.getCache("memberTravels").get(first.getId())).isNull();
        assertThat(memberTravelCacheManager.getCache("memberTravels").get(second.getId())).isNull();
    }

    @Test
    @DisplayName("관리자가 도시를 삭제하면 모든 회원의 여행지 조회 캐시를 비운다")
    void cityDelete_evictsAllMemberTravelCaches() {
        // given
        Member member = cachedMember();
        City city = savedCity();

        // when
        cityService.deleteCity(member.getId(), city.getCityId());

        // then
        assertThat(memberTravelCacheManager.getCache("memberTravels").get(member.getId())).isNull();
    }

    @Test
    @DisplayName("회원이 탈퇴하면 그 회원의 여행지 조회 캐시를 비운다")
    void withdraw_evictsMemberTravelCache() {
        // given
        Member member = cachedMember();

        // when
        tokenService.deleteMember(member.getId());

        // then
        assertThat(memberTravelCacheManager.getCache("memberTravels").get(member.getId())).isNull();
    }

    @Test
    @DisplayName("도시 수정의 캐시 비우기는 트랜잭션 커밋 뒤에 실행된다")
    void cityUpdate_evictsAfterCommit() {
        // given
        Member member = cachedMember();
        City city = savedCity();

        // when & then: 트랜잭션 안에서는 아직 남아 있고, 커밋 뒤에 비워진다
        transactionTemplate.executeWithoutResult(status -> {
            cityService.updateCity(member.getId(), city.getCityId(),
                new CityRequest("커밋후-" + UUID.randomUUID().toString().substring(0, 6), "대한민국", 37.6, 127.1, "KOR"));
            assertThat(memberTravelCacheManager.getCache("memberTravels").get(member.getId())).isNotNull();
        });
        assertThat(memberTravelCacheManager.getCache("memberTravels").get(member.getId())).isNull();
    }

    @Test
    @DisplayName("여행지 조회 캐시는 최대 5분만 보관한다")
    void memberTravelCache_ttlIsFiveMinutes() {
        // given
        Member member = cachedMember();

        // when
        String key = stringRedisTemplate.keys("cache:memberTravels:*::" + member.getId()).iterator().next();
        Long ttl = stringRedisTemplate.getExpire(key);

        // then
        assertThat(ttl).isBetween(1L, 300L);
    }
}
