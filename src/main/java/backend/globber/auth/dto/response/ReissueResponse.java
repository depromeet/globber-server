package backend.globber.auth.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 재발급 응답. 리프레시 토큰은 HttpOnly 쿠키로만 내려주고 본문에는 넣지 않는다(GLB-401).
 */
public record ReissueResponse(
    @Schema(description = "새 액세스 토큰(\"Bearer \" 접두어 포함)")
    String accessToken
) {
}
