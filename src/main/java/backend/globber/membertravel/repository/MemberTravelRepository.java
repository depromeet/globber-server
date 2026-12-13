package backend.globber.membertravel.repository;

import backend.globber.membertravel.domain.MemberTravel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MemberTravelRepository extends JpaRepository<MemberTravel, Long> {
    Optional<MemberTravel> findByMember_Id(Long memberId); // Member와 1:1 이라면 Optional

    /**
     * 회원의 여행 기록이 없을 때만 만든다. 동시 요청이 와도 unique(member_id) 위반 없이 하나만 생긴다(GLB-403).
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO member_travel (member_id, created_at, updated_at)
            VALUES (:memberId, now(), now())
            ON CONFLICT (member_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("memberId") Long memberId);

    List<MemberTravel> findAllByMember_Id(Long memberId);  // 혹시 여러개 고려할 경우

    Optional<MemberTravel> findByMember_Uuid(String uuid);  // UUID로 조회
}
