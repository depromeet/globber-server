package backend.globber.auth.service;

import backend.globber.auth.dto.response.JwtTokenResponse;

public interface TokenService {

    // RefreshToken을 저장하는 메소드
    void updateRefreshToken(String Email, String uuid);

    // AccessToken, RefreshToken을 업데이트하는 메소드
    /**
     * 액세스 토큰을 재발급하고 리프레시 토큰을 교체한다(GLB-401). 반환값의 refreshToken은 쿠키로 내려줄 값이다.
     */
    JwtTokenResponse updateAccessToken(String accessToken, String refreshToken);

    void logout(String accessToken);

    Long getMemberIdFromAccessToken(String refreshToken);

    void deleteMember(Long memberId);
}
