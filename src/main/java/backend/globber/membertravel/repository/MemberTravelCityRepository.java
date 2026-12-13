package backend.globber.membertravel.repository;

import backend.globber.city.domain.City;
import backend.globber.membertravel.domain.MemberTravelCity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MemberTravelCityRepository extends JpaRepository<MemberTravelCity, Long> {
    List<MemberTravelCity> findByMemberTravel_Id(Long memberTravelId);

    boolean existsByMemberTravel_IdAndCity_CityId(Long memberTravelId, Long cityId);

    /**
     * 여행지에 도시가 없을 때만 추가한다. 같은 도시를 동시에 추가해도 unique 위반 없이 한 번만 들어간다(GLB-403).
     * 영속성 컨텍스트를 비워, 이어지는 조회가 새로 추가된 도시까지 읽게 한다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO member_travel_city (member_travel_id, city_id)
            VALUES (:memberTravelId, :cityId)
            ON CONFLICT (member_travel_id, city_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("memberTravelId") Long memberTravelId, @Param("cityId") Long cityId);

    Optional<MemberTravelCity> findByMemberTravel_IdAndCity_CityId(Long memberTravelId, Long cityId);

    @Query("""
                select distinct c
                from MemberTravelCity mtc
                join mtc.city c
                join mtc.memberTravel mt
                where mt.member.id = :memberId
            """)
    List<City> findVisitedCities(@Param("memberId") Long memberId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
                delete from MemberTravelCity mtc
                where mtc.city.cityId = :cityId
                  and mtc.memberTravel.id in (
                      select mt.id
                      from MemberTravel mt
                      where mt.member.id = :memberId
                  )
            """)
    int deleteByMemberIdAndCityId(@Param("memberId") Long memberId, @Param("cityId") Long cityId);
}
