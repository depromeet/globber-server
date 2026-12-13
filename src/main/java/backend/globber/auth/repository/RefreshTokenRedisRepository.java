package backend.globber.auth.repository;

import backend.globber.auth.domain.RefreshToken;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
<<<<<<< HEAD
=======
import java.time.Duration;
>>>>>>> origin/main
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.stereotype.Repository;

/**
 * 회원당 리프레시 토큰 하나를 Redis에 보관한다(키: 이메일, 값: 토큰 해시를 담은 JSON).
 * 재발급 때마다 토큰을 교체(로테이션)하고, 직전 토큰은 짧은 유예 시간 동안만 인정한다(GLB-401).
 * <ul>
 *   <li>{@code {email}}: 현재 토큰 해시(JSON). TTL = 리프레시 토큰 수명</li>
 *   <li>{@code refresh:prev:{email}}: 직전 토큰 해시. TTL = 유예 시간</li>
 *   <li>{@code refresh:grace:{email}}: 직전 토큰으로 온 요청에 돌려줄 현재 토큰 원문. TTL = 유예 시간</li>
 * </ul>
 */
@Repository
public class RefreshTokenRedisRepository {

    public enum RotationOutcome { ROTATED, GRACE, MISSING, REUSED }

<<<<<<< HEAD
    public record Rotation(RotationOutcome outcome, String refreshToken) {
    }

    // 현재 토큰과 같으면 교체, 직전 토큰이고 유예 시간 안이면 이미 교체된 토큰을 돌려주고, 그 밖의 토큰이면 재사용으로 보고 모두 지운다.
    // 비교와 교체를 한 번에 처리해 동시 요청이 서로 다른 토큰을 만들지 않게 한다.
    private static final String ROTATE_SCRIPT = """
        local current = redis.call('GET', KEYS[1])
        if not current then
          return {'MISSING'}
        end
        local currentHash = cjson.decode(current)['refreshTokenId']
        if currentHash == ARGV[1] then
          redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[4])
          redis.call('SET', KEYS[2], ARGV[1], 'PX', ARGV[5])
          redis.call('SET', KEYS[3], ARGV[3], 'PX', ARGV[5])
          return {'ROTATED', ARGV[3]}
        end
        local previous = redis.call('GET', KEYS[2])
        if previous and previous == ARGV[1] then
          local graceToken = redis.call('GET', KEYS[3])
          if graceToken then
            return {'GRACE', graceToken}
          end
        end
        redis.call('DEL', KEYS[1], KEYS[2], KEYS[3])
        return {'REUSED'}
        """;

    // 로그인 저장: 직전·유예 기록 삭제와 현재 토큰 저장을 한 번에 실행해, 그 사이에 재발급이 끼어들어 옛 유예 기록이 남지 않게 한다.
    private static final String SAVE_SCRIPT = """
        redis.call('DEL', KEYS[2], KEYS[3])
        redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
        return 1
        """;

    private static final String PREVIOUS_KEY_PREFIX = "refresh:prev:";
    private static final String GRACE_KEY_PREFIX = "refresh:grace:";

    private final RedisTemplate<String, RefreshToken> redisTemplate;
    private final StringRedisTemplate stringRedisTemplate;
    private final Jackson2JsonRedisSerializer<RefreshToken> serializer =
        new Jackson2JsonRedisSerializer<>(RefreshToken.class);
    private final DefaultRedisScript<List> rotateScript = new DefaultRedisScript<>(ROTATE_SCRIPT, List.class);
    private final DefaultRedisScript<Long> saveScript = new DefaultRedisScript<>(SAVE_SCRIPT, Long.class);

    // 리프레시 토큰 수명(밀리초). Redis 보관 기간을 JWT 만료·쿠키 Max-Age와 같게 맞춘다
    private final long refreshExpirationMillis;
    private final long graceMillis;

    public RefreshTokenRedisRepository(
        @Qualifier("redisTemplate1") RedisTemplate<String, RefreshToken> redisTemplate,
        StringRedisTemplate stringRedisTemplate,
        @Value("${jwt.refresh_expiration}") long refreshExpirationMillis,
        @Value("${jwt.refresh-rotation-grace-seconds:30}") long graceSeconds) {
        this.redisTemplate = redisTemplate;
        this.stringRedisTemplate = stringRedisTemplate;
        this.refreshExpirationMillis = refreshExpirationMillis;
        this.graceMillis = Duration.ofSeconds(graceSeconds).toMillis();
    }

    /** 로그인 등으로 새 토큰을 저장한다. 다른 기기의 이전 토큰과 유예 기록은 함께 무효가 된다. */
    public void save(RefreshToken refreshToken) {
        String email = refreshToken.getEmail();
        stringRedisTemplate.execute(
            saveScript,
            List.of(email, previousKey(email), graceKey(email)),
            new String(serializer.serialize(refreshToken), StandardCharsets.UTF_8),
            String.valueOf(refreshExpirationMillis));
=======
    // 리프레시 토큰 수명(밀리초). Redis 보관 기간을 JWT 만료·쿠키 Max-Age와 같게 맞춘다
    private final long refreshExpirationMillis;

    public RefreshTokenRedisRepository(
        @Qualifier("redisTemplate1") RedisTemplate<String, RefreshToken> redisTemplate,
        @Value("${jwt.refresh_expiration}") long refreshExpirationMillis) {
        this.redisTemplate = redisTemplate;
        this.refreshExpirationMillis = refreshExpirationMillis;
    }

    public void save(RefreshToken refreshToken) {
        redisTemplate.opsForValue().set(refreshToken.getEmail(), refreshToken, Duration.ofMillis(refreshExpirationMillis));
>>>>>>> origin/main
    }

    public Optional<RefreshToken> findById(String email) {
        return Optional.ofNullable(redisTemplate.opsForValue().get(email));
    }

    public void delete(RefreshToken refreshToken) {
        deleteAll(refreshToken.getEmail());
    }

    /** 현재 토큰과 직전 토큰·유예 기록을 모두 지운다(로그아웃·탈퇴·재사용 감지). */
    public void deleteAll(String email) {
        stringRedisTemplate.delete(List.of(email, previousKey(email), graceKey(email)));
    }

    /**
     * 요청으로 받은 리프레시 토큰을 검사하고, 현재 토큰이면 새 토큰으로 교체한다.
     *
     * @param presentedToken 요청 쿠키의 리프레시 토큰 원문
     * @param newToken       교체할 새 토큰 원문(교체하지 않으면 쓰이지 않는다)
     */
    @SuppressWarnings("unchecked")
    public Rotation rotate(String email, String presentedToken, String newToken) {
        RefreshToken next = RefreshToken.of(email, newToken);
        List<Object> result = stringRedisTemplate.execute(
            rotateScript,
            List.of(email, previousKey(email), graceKey(email)),
            RefreshToken.hashOf(presentedToken),
            new String(serializer.serialize(next), StandardCharsets.UTF_8),
            newToken,
            String.valueOf(refreshExpirationMillis),
            String.valueOf(graceMillis));
        RotationOutcome outcome = RotationOutcome.valueOf(String.valueOf(result.get(0)));
        String token = result.size() > 1 ? String.valueOf(result.get(1)) : null;
        return new Rotation(outcome, token);
    }

    private static String previousKey(String email) {
        return PREVIOUS_KEY_PREFIX + email;
    }

    private static String graceKey(String email) {
        return GRACE_KEY_PREFIX + email;
    }
}
