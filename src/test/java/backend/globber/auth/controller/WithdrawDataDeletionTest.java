package backend.globber.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;

import backend.globber.auth.domain.Member;
import backend.globber.auth.domain.constant.AuthProvider;
import backend.globber.auth.domain.constant.Role;
import backend.globber.bookmark.domain.Bookmark;
import backend.globber.city.domain.City;
import backend.globber.city.service.RedisWarmUp;
import backend.globber.common.service.UploadedImageValidator;
import backend.globber.diary.domain.Diary;
import backend.globber.diary.domain.Photo;
import backend.globber.diary.repository.DiaryEmojiReactionRepository;
import backend.globber.diary.repository.DiaryEmojiRepository;
import backend.globber.membertravel.domain.MemberTravel;
import backend.globber.membertravel.domain.MemberTravelCity;
import backend.globber.support.PostgresTestConfig;
import backend.globber.support.RedisTestConfig;
import backend.globber.travelinsight.domain.TravelInsight;
import io.restassured.RestAssured;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = RedisTestConfig.Initializer.class)
@Import({PostgresTestConfig.class, RedisTestConfig.class})
@DirtiesContext
class WithdrawDataDeletionTest {

    @MockitoBean
    private RedisWarmUp redisWarmUp;

    @MockitoBean
    private UploadedImageValidator uploadedImageValidator;

    @MockitoBean
    private S3Client s3Client;

    @LocalServerPort
    private int port;

    @Autowired
    private EntityManager em;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private javax.sql.DataSource dataSource;

    @Autowired
    private backend.globber.auth.util.JwtTokenProvider jwtTokenProvider;

    @Autowired
    private DiaryEmojiRepository emojiRepository;

    @Autowired
    private DiaryEmojiReactionRepository reactionRepository;

    @Autowired
    private backend.globber.auth.service.MemberService memberService;

    @Autowired
    private backend.globber.auth.repository.MemberRepository memberRepository;

    private String leaverEmail;
    private Long leaverId;
    private String leaverToken;
    private String leaverUuid;
    private Long otherId;
    private Long leaverDiaryId;
    private Long otherDiaryId;
    private String photoKey;
    private String thumbnailKey;
    private String displayKey;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
        String id = UUID.randomUUID().toString().replace("-", "");
        leaverEmail = "leaver-" + id + "@example.com";
        String otherEmail = "other-" + id + "@example.com";
        photoKey = "travels/1/" + id + ".heic";
        thumbnailKey = "thumbnails/heic/run/" + id + ".webp";
        displayKey = "thumbnails/heic-display/run/" + id + ".webp";

        transactionTemplate.executeWithoutResult(status -> {
            Member leaver = Member.of(leaverEmail, "탈퇴할회원", "password", AuthProvider.KAKAO,
                List.of(Role.ROLE_USER), id.substring(0, 6));
            Member other = Member.of(otherEmail, "다른회원", "password", AuthProvider.KAKAO,
                List.of(Role.ROLE_USER), id.substring(6, 12));
            em.persist(leaver);
            em.persist(other);
            leaver.changeProfileImage("profiles/" + id + "/me.jpg");
            leaverId = leaver.getId();
            otherId = other.getId();
            leaverUuid = leaver.getUuid();

            City city = City.builder().cityName("도시" + id).countryName("대한민국")
                .countryCode("KOR").lat(37.5).lng(127.0).build();
            em.persist(city);

            MemberTravel leaverTravel = MemberTravel.builder().member(leaver).build();
            MemberTravelCity leaverCity = MemberTravelCity.builder().memberTravel(leaverTravel).city(city).build();
            em.persist(leaverTravel);
            em.persist(leaverCity);
            Diary leaverDiary = Diary.builder().memberTravelCity(leaverCity).text("탈퇴할 회원의 기록").build();
            em.persist(leaverDiary);
            em.persist(Photo.builder().photoCode(photoKey).thumbnailCode(thumbnailKey).displayCode(displayKey)
                .width(1L).height(1L).displayOrder(0).diary(leaverDiary).build());
            leaverDiaryId = leaverDiary.getId();

            MemberTravel otherTravel = MemberTravel.builder().member(other).build();
            MemberTravelCity otherCity = MemberTravelCity.builder().memberTravel(otherTravel).city(city).build();
            em.persist(otherTravel);
            em.persist(otherCity);
            Diary otherDiary = Diary.builder().memberTravelCity(otherCity).text("다른 회원의 기록").build();
            em.persist(otherDiary);
            otherDiaryId = otherDiary.getId();

            em.persist(Bookmark.builder().member(leaver).targetMember(other).build());
            em.persist(Bookmark.builder().member(other).targetMember(leaver).build());
            em.persist(TravelInsight.builder().memberId(leaverId).title("인사이트").build());
        });

        // 다른 회원 기록: 탈퇴 회원이 2종류, 다른 회원이 1종류 반응
        react(otherDiaryId, leaverId, "1f600");
        react(otherDiaryId, leaverId, "1f44d");
        react(otherDiaryId, otherId, "1f600");
        // 탈퇴 회원 기록: 다른 회원이 반응
        react(leaverDiaryId, otherId, "1f600");

        leaverToken = jwtTokenProvider.createAccessToken(leaverEmail, List.of(Role.ROLE_USER.name()));
    }

    private void react(Long diaryId, Long memberId, String code) {
        transactionTemplate.executeWithoutResult(status -> {
            emojiRepository.insertIfAbsent(diaryId, code, "x");
            if (reactionRepository.insertIfAbsent(diaryId, memberId, code) == 1) {
                emojiRepository.incrementCount(diaryId, code);
            }
        });
    }

    private long count(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, Long.class, args);
    }

    private Long emojiCount(Long diaryId, String code) {
        return jdbcTemplate.queryForObject(
            "select count from diary_emoji where diary_id = ? and code = ?", Long.class, diaryId, code);
    }

    private void withdraw() {
        RestAssured.given()
            .header("Authorization", leaverToken)
            .when()
            .delete("/api/v1/auth/withdraw")
            .then()
            .statusCode(200);
    }

    @Test
    @DisplayName("탈퇴하면 그 회원의 기록·사진·이모지·여행 지도·북마크(양방향)·인사이트가 모두 지워진다")
    void withdraw_deletesOwnData() {
        // when
        withdraw();

        // then
        assertThat(count("select count(*) from diary where id = ?", leaverDiaryId)).isZero();
        assertThat(count("select count(*) from photo where photo_code = ?", photoKey)).isZero();
        assertThat(count("select count(*) from diary_emoji where diary_id = ?", leaverDiaryId)).isZero();
        assertThat(count("select count(*) from diary_emoji_reaction where diary_id = ?", leaverDiaryId)).isZero();
        assertThat(count("select count(*) from member_travel where member_id = ?", leaverId)).isZero();
        assertThat(count("""
            select count(*) from member_travel_city c join member_travel t on c.member_travel_id = t.id
            where t.member_id = ?""", leaverId)).isZero();
        assertThat(count("select count(*) from bookmark where member_id = ? or target_member_id = ?",
            leaverId, leaverId)).isZero();
        assertThat(count("select count(*) from travel_insight where member_id = ?", leaverId)).isZero();
        // 다른 회원의 데이터는 그대로다
        assertThat(count("select count(*) from diary where id = ?", otherDiaryId)).isEqualTo(1);
        assertThat(count("select count(*) from member_travel where member_id = ?", otherId)).isEqualTo(1);
    }

    @Test
    @DisplayName("탈퇴 회원이 다른 사람 기록에 남긴 반응은 지워지고, 그 기록의 이모지 개수가 탈퇴 회원 몫만큼 줄어든다")
    void withdraw_removesReactionsOnOthersDiaries() {
        // given
        assertThat(emojiCount(otherDiaryId, "1f600")).isEqualTo(2L);
        assertThat(emojiCount(otherDiaryId, "1f44d")).isEqualTo(1L);

        // when
        withdraw();

        // then
        assertThat(count("select count(*) from diary_emoji_reaction where member_id = ?", leaverId)).isZero();
        assertThat(emojiCount(otherDiaryId, "1f600")).isEqualTo(1L);
        assertThat(emojiCount(otherDiaryId, "1f44d")).isZero();
        assertThat(count("select count(*) from diary_emoji_reaction where member_id = ?", otherId)).isEqualTo(1);
    }

    @Test
    @DisplayName("탈퇴 회원 행은 닉네임을 알아볼 수 없게 바꾸고 프로필 이미지 키를 비운다")
    void withdraw_anonymizesMemberRow() {
        // when
        withdraw();

        // then
        var row = jdbcTemplate.queryForMap(
            "select name, profile_image_key, email, deleted from member where id = ?", leaverId);
        assertThat(row.get("name")).isEqualTo("탈퇴한 사용자");
        assertThat(row.get("profile_image_key")).isNull();
        assertThat((String) row.get("email")).startsWith("deleted_");
        assertThat(row.get("deleted")).isEqualTo(true);
    }

    @Test
    @DisplayName("탈퇴하면 사진 원본·썸네일·표시용 이미지와 프로필 이미지 S3 객체를 모두 커밋 뒤 삭제한다")
    void withdraw_deletesAllImageObjects() {
        // when
        withdraw();

        // then
        ArgumentCaptor<DeleteObjectRequest> captor = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3Client, atLeast(1)).deleteObject(captor.capture());
        assertThat(captor.getAllValues().stream().map(DeleteObjectRequest::key).toList())
            .contains(photoKey, thumbnailKey, displayKey)
            .anyMatch(key -> key.startsWith("profiles/"));
    }

    @Test
    @DisplayName("탈퇴 뒤에는 공개 조회 API에서도 그 회원의 기록이 나오지 않는다")
    void withdraw_hiddenFromPublicApis() {
        // when
        withdraw();

        // then
        RestAssured.given().when().get("/api/v1/diaries/{id}", leaverDiaryId).then().statusCode(404);
        String body = RestAssured.given().queryParam("uuid", leaverUuid).when().get("/api/v1/diaries")
            .then().extract().asString();
        assertThat(body).doesNotContain("탈퇴할 회원의 기록").doesNotContain(photoKey);
    }

    @Test
    @DisplayName("같은 카카오 계정으로 다시 가입하면 새 회원으로 빈 상태에서 시작한다")
    void rejoin_startsEmpty() {
        // given
        withdraw();
        assertThat(memberRepository.existsByEmail(leaverEmail)).isFalse();

        // when: OAuth 로그인과 같은 경로로 가입
        Member rejoined = memberService.registerOAuthMember(Member.of(leaverEmail, "다시가입", null,
            AuthProvider.KAKAO, List.of(Role.ROLE_USER), null));

        // then
        assertThat(rejoined.getId()).isNotEqualTo(leaverId);
        assertThat(count("select count(*) from member_travel where member_id = ?", rejoined.getId())).isZero();
        assertThat(count("select count(*) from bookmark where member_id = ? or target_member_id = ?",
            rejoined.getId(), rejoined.getId())).isZero();
        assertThat(count("select count(*) from travel_insight where member_id = ?", rejoined.getId())).isZero();
    }

    @Test
    @DisplayName("이미 탈퇴한 회원 정리 SQL(sql/cleanup_withdrawn_members.sql)은 남은 데이터를 지우고 두 번 실행해도 결과가 같다")
    void cleanupSql_erasesLeftoversIdempotently() throws Exception {
        // given: 예전 방식으로 탈퇴해 데이터가 남아 있는 회원
        jdbcTemplate.update("update member set deleted = true, email = ? where id = ?",
            "deleted_" + leaverId + "@deleted.com", leaverId);

        // when: 두 번 실행
        for (int i = 0; i < 2; i++) {
            try (java.sql.Connection connection = dataSource.getConnection()) {
                org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,
                    new org.springframework.core.io.FileSystemResource("sql/cleanup_withdrawn_members.sql"));
            }
        }

        // then
        assertThat(count("select count(*) from diary where id = ?", leaverDiaryId)).isZero();
        assertThat(count("select count(*) from photo where photo_code = ?", photoKey)).isZero();
        assertThat(count("select count(*) from diary_emoji_reaction where member_id = ?", leaverId)).isZero();
        assertThat(count("select count(*) from member_travel where member_id = ?", leaverId)).isZero();
        assertThat(count("select count(*) from bookmark where member_id = ? or target_member_id = ?",
            leaverId, leaverId)).isZero();
        assertThat(count("select count(*) from travel_insight where member_id = ?", leaverId)).isZero();
        assertThat(emojiCount(otherDiaryId, "1f600")).isEqualTo(1L);
        assertThat(emojiCount(otherDiaryId, "1f44d")).isZero();
        assertThat(jdbcTemplate.queryForObject("select name from member where id = ?", String.class, leaverId))
            .isEqualTo("탈퇴한 사용자");
        assertThat(count("select count(*) from diary where id = ?", otherDiaryId)).isEqualTo(1);
    }
}
