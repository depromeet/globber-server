-- GLB-398: 이미 탈퇴한 회원(deleted = true)에게 남아 있는 사용자 데이터 정리 (PostgreSQL)
-- ⚠ 운영 데이터를 지우는 작업이다. 실행 전에 팀장 확인을 받고, 반드시 백업(pg_dump) 후 실행한다.
-- 여러 번 실행해도 결과가 같다(이미 지운 데이터는 다시 지우지 않는다).
-- S3 객체(사진 원본·썸네일·표시용, 프로필)는 이 SQL로 지워지지 않는다. 필요하면 아래 0) 조회 결과의 키로 따로 지운다.
--
-- 0) 실행 전 확인용 (읽기 전용) — 지워질 건수와 S3 키
-- SELECT
--   (SELECT count(*) FROM member WHERE deleted) AS withdrawn_members,
--   (SELECT count(*) FROM diary d JOIN member_travel_city c ON d.member_travel_city_id = c.member_travel_city_id
--      JOIN member_travel t ON c.member_travel_id = t.id JOIN member m ON t.member_id = m.id WHERE m.deleted) AS diaries,
--   (SELECT count(*) FROM diary_emoji_reaction r JOIN member m ON r.member_id = m.id WHERE m.deleted) AS reactions_left,
--   (SELECT count(*) FROM member_travel t JOIN member m ON t.member_id = m.id WHERE m.deleted) AS member_travels,
--   (SELECT count(*) FROM bookmark b JOIN member m ON m.id IN (b.member_id, b.target_member_id) WHERE m.deleted) AS bookmarks,
--   (SELECT count(*) FROM travel_insight i JOIN member m ON i.member_id = m.id WHERE m.deleted) AS insights,
--   (SELECT count(*) FROM member WHERE deleted AND (name <> '탈퇴한 사용자' OR profile_image_key IS NOT NULL)) AS rows_to_anonymize;
-- SELECT p.photo_code, p.thumbnail_code, p.display_code FROM photo p
--   JOIN diary d ON p.diary_id = d.id JOIN member_travel_city c ON d.member_travel_city_id = c.member_travel_city_id
--   JOIN member_travel t ON c.member_travel_id = t.id JOIN member m ON t.member_id = m.id WHERE m.deleted
-- UNION ALL SELECT profile_image_key, NULL, NULL FROM member WHERE deleted AND profile_image_key IS NOT NULL;

BEGIN;

CREATE TEMP TABLE withdrawn ON COMMIT DROP AS SELECT id FROM member WHERE deleted;
CREATE TEMP TABLE withdrawn_diary ON COMMIT DROP AS
  SELECT d.id FROM diary d
  JOIN member_travel_city c ON d.member_travel_city_id = c.member_travel_city_id
  JOIN member_travel t ON c.member_travel_id = t.id
  WHERE t.member_id IN (SELECT id FROM withdrawn);

-- 1) 탈퇴 회원이 남긴 반응만큼 이모지 개수를 줄이고(0 미만 금지) 반응을 지운다
UPDATE diary_emoji e
SET count = GREATEST(e.count - r.cnt, 0)
FROM (SELECT diary_id, code, count(*) AS cnt FROM diary_emoji_reaction
      WHERE member_id IN (SELECT id FROM withdrawn) GROUP BY diary_id, code) r
WHERE e.diary_id = r.diary_id AND e.code = r.code;
DELETE FROM diary_emoji_reaction WHERE member_id IN (SELECT id FROM withdrawn);

-- 2) 탈퇴 회원의 기록과 자식
DELETE FROM diary_emoji_reaction WHERE diary_id IN (SELECT id FROM withdrawn_diary);
DELETE FROM diary_emoji WHERE diary_id IN (SELECT id FROM withdrawn_diary);
DELETE FROM photo WHERE diary_id IN (SELECT id FROM withdrawn_diary);
DELETE FROM diary WHERE id IN (SELECT id FROM withdrawn_diary);

-- 3) 여행 지도
DELETE FROM member_travel_city
WHERE member_travel_id IN (SELECT id FROM member_travel WHERE member_id IN (SELECT id FROM withdrawn));
DELETE FROM member_travel WHERE member_id IN (SELECT id FROM withdrawn);

-- 4) 북마크(양방향), 여행 인사이트
DELETE FROM bookmark WHERE member_id IN (SELECT id FROM withdrawn) OR target_member_id IN (SELECT id FROM withdrawn);
DELETE FROM travel_insight WHERE member_id IN (SELECT id FROM withdrawn);

-- 5) 회원 행 익명화(식별자 익명화·deleted 표시는 이미 되어 있음)
UPDATE member SET name = '탈퇴한 사용자', profile_image_key = NULL
WHERE deleted AND (name <> '탈퇴한 사용자' OR profile_image_key IS NOT NULL);

COMMIT;
