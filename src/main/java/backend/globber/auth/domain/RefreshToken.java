package backend.globber.auth.domain;

import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.redis.core.RedisHash;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@NoArgsConstructor
@RedisHash(value = "RefreshToken", timeToLive = 60 * 60 * 24 * 7)
@Getter
public class RefreshToken {

    @Id
    private String email;
    private String refreshTokenId;

    public static RefreshToken of(String email, String refreshTokenId) {
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.email = email;
        refreshToken.refreshTokenId = hash(refreshTokenId);
        return refreshToken;
    }
    // 저장된 값은 해시이므로, 요청으로 받은 원문을 같은 방식으로 해시해 비교한다
    public boolean matches(String rawRefreshToken) {
        return rawRefreshToken != null && MessageDigest.isEqual(
            hash(rawRefreshToken).getBytes(StandardCharsets.UTF_8),
            refreshTokenId.getBytes(StandardCharsets.UTF_8));
    }

<<<<<<< HEAD
    /** 저장·비교에 쓰는 해시. 로테이션 스크립트가 같은 값으로 비교한다. */
    public static String hashOf(String raw) {
        return hash(raw);
    }

=======
>>>>>>> origin/main
    private static String hash(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
            }
        catch (Exception e) {
            throw new IllegalStateException("Failed to hash refresh token id", e);
            }
        }
}
