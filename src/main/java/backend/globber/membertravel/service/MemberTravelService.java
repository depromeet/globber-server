package backend.globber.membertravel.service;

import backend.globber.auth.domain.Member;
import backend.globber.auth.repository.MemberRepository;
import backend.globber.city.domain.City;
import backend.globber.city.repository.CityRepository;
import backend.globber.exception.spec.TravelNotFoundException;
import backend.globber.exception.spec.UsernameNotFoundException;
import backend.globber.membertravel.controller.dto.request.CreateMemberTravelRequest;
import backend.globber.membertravel.controller.dto.response.MemberTravelAllResponse;
import backend.globber.membertravel.domain.MemberTravel;
import backend.globber.membertravel.domain.MemberTravelCity;
import backend.globber.membertravel.repository.MemberTravelCityRepository;
import backend.globber.membertravel.repository.MemberTravelRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class MemberTravelService {

    private final MemberRepository memberRepository;
    private final CityRepository cityRepository;
    private final MemberTravelRepository memberTravelRepository;
    private final MemberTravelCityRepository memberTravelCityRepository;

    @CacheEvict(value = "memberTravels", key = "#memberId", cacheManager = "memberTravelCacheManager")
    @Transactional
    public MemberTravelAllResponse createMemberTravel(Long memberId,
                                                      List<CreateMemberTravelRequest> requests) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new UsernameNotFoundException("존재하지 않는 멤버입니다."));

        // 지구본 생성 시 Member의 FirstLogin 여부를 false로 반환한다.
        if (member.isFirstLogin()) {
            member.changeFirstLogin();
        }

        // MemberTravel이 이미 있으면 재사용, 없으면 생성.
        // 동시 요청(중복 클릭 등)에도 unique 위반 예외가 나지 않도록 ON CONFLICT DO NOTHING으로 만든다(GLB-403).
        // PostgreSQL은 제약 위반이 나면 트랜잭션 전체가 중단되므로, 예외를 잡고 다시 조회하는 방식은 쓸 수 없다.
        memberTravelRepository.insertIfAbsent(memberId);
        MemberTravel memberTravel = memberTravelRepository.findByMember_Id(memberId)
                .orElseThrow(() -> new IllegalStateException("여행 기록을 만들지 못했습니다."));

        for (CreateMemberTravelRequest req : requests) {
            City city = findOrCreateCity(req);
            // 이미 추가한 도시면 건너뛴다(같은 요청 안의 중복, 동시 요청 포함)
            memberTravelCityRepository.insertIfAbsent(memberTravel.getId(), city.getCityId());
        }

        return MemberTravelAllResponse.from(memberId,
                memberTravelRepository.findAllByMember_Id(memberId));
    }

    /**
     * 국가 코드 + 도시명으로 도시를 찾고, 없으면 만든다.
     * 다른 회원이 같은 도시를 동시에 만들어도 unique(country_code, city_name) 위반 없이 하나만 생긴다(GLB-403).
     */
    private City findOrCreateCity(CreateMemberTravelRequest req) {
        return cityRepository.findByCountryCodeAndCityName(req.countryCode(), req.cityName())
                .orElseGet(() -> {
                    cityRepository.upsertCity(req.cityName(), req.countryName(), req.lat(), req.lng(), req.countryCode());
                    return cityRepository.findByCountryCodeAndCityName(req.countryCode(), req.cityName())
                            .orElseThrow(() -> new IllegalStateException("도시를 만들지 못했습니다."));
                });
    }

    @Cacheable(value = "memberTravels", key = "#memberId", cacheManager = "memberTravelCacheManager")
    @Transactional(readOnly = true)
    public MemberTravelAllResponse retrieveMemberTravel(Long memberId) {
        memberRepository.findById(memberId)
                .orElseThrow(() -> new UsernameNotFoundException("존재하지 않는 멤버입니다."));

        List<MemberTravel> travels = memberTravelRepository.findAllByMember_Id(memberId);
        return MemberTravelAllResponse.from(memberId, travels);
    }

    @CacheEvict(value = "memberTravels", key = "#memberId", cacheManager = "memberTravelCacheManager")
    @Transactional
    public void deleteTravelRecord(Long memberId, Long cityId) {
        int deletedCount = memberTravelCityRepository.deleteByMemberIdAndCityId(memberId, cityId);

        if (deletedCount == 0) {
            throw new TravelNotFoundException("내 여행지에 해당 도시가 없습니다.");
        }
    }
}
