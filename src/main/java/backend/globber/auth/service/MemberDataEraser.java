package backend.globber.auth.service;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 탈퇴 회원의 사용자 데이터를 지운다(GLB-398). 탈퇴 트랜잭션 안에서만 호출한다.
 * DB의 ON DELETE CASCADE 유무에 기대지 않고 자식부터 직접 지운다.
 */
@Component
@RequiredArgsConstructor
public class MemberDataEraser {

    private final EntityManager em;

    /**
     * 그 회원 기록 사진의 S3 키(원본·썸네일·표시용)를 돌려준다. 삭제 전에 호출한다.
     */
    public List<String> findImageKeys(Long memberId) {
        List<Object[]> rows = em.createQuery("""
                select p.photoCode, p.thumbnailCode, p.displayCode from Photo p
                where p.diary.memberTravelCity.memberTravel.member.id = :memberId
                """, Object[].class)
            .setParameter("memberId", memberId)
            .getResultList();
        List<String> keys = new ArrayList<>();
        for (Object[] row : rows) {
            for (Object key : row) {
                if (key != null) {
                    keys.add((String) key);
                }
            }
        }
        return keys;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseAll(Long memberId) {
        em.flush();

        // 1) 탈퇴 회원이 남긴 반응: 그 기록의 이모지 개수를 반응 수만큼 줄이고(0 미만 금지) 반응을 지운다
        List<Object[]> reactions = em.createQuery(
                "select r.diary.id, r.code from DiaryEmojiReaction r where r.memberId = :memberId", Object[].class)
            .setParameter("memberId", memberId)
            .getResultList();
        for (Object[] reaction : reactions) {
            em.createQuery("""
                    update DiaryEmoji e set e.count = e.count - 1
                    where e.diary.id = :diaryId and e.code = :code and e.count > 0
                    """)
                .setParameter("diaryId", reaction[0])
                .setParameter("code", reaction[1])
                .executeUpdate();
        }
        em.createQuery("delete from DiaryEmojiReaction r where r.memberId = :memberId")
            .setParameter("memberId", memberId)
            .executeUpdate();

        // 2) 탈퇴 회원의 기록과 그 자식(다른 사람의 반응, 이모지, 사진)
        List<Long> diaryIds = em.createQuery("""
                select d.id from Diary d where d.memberTravelCity.memberTravel.member.id = :memberId
                """, Long.class)
            .setParameter("memberId", memberId)
            .getResultList()
            .stream().filter(Objects::nonNull).toList();
        if (!diaryIds.isEmpty()) {
            em.createQuery("delete from DiaryEmojiReaction r where r.diary.id in :ids")
                .setParameter("ids", diaryIds).executeUpdate();
            em.createQuery("delete from DiaryEmoji e where e.diary.id in :ids")
                .setParameter("ids", diaryIds).executeUpdate();
            em.createQuery("delete from Photo p where p.diary.id in :ids")
                .setParameter("ids", diaryIds).executeUpdate();
            em.createQuery("delete from Diary d where d.id in :ids")
                .setParameter("ids", diaryIds).executeUpdate();
        }

        // 3) 여행 지도
        em.createQuery("""
                delete from MemberTravelCity c
                where c.memberTravel.id in (select t.id from MemberTravel t where t.member.id = :memberId)
                """)
            .setParameter("memberId", memberId)
            .executeUpdate();
        em.createQuery("delete from MemberTravel t where t.member.id = :memberId")
            .setParameter("memberId", memberId)
            .executeUpdate();

        // 4) 북마크(내가 한 것, 나를 한 것), 여행 인사이트
        em.createQuery("delete from Bookmark b where b.member.id = :memberId or b.targetMember.id = :memberId")
            .setParameter("memberId", memberId)
            .executeUpdate();
        em.createQuery("delete from TravelInsight t where t.memberId = :memberId")
            .setParameter("memberId", memberId)
            .executeUpdate();

        em.clear();
    }
}
