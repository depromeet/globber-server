package backend.globber.auth.service.impl;

import backend.globber.auth.service.MemberDataEraser;

import backend.globber.auth.domain.Member;
import backend.globber.auth.domain.RefreshToken;
import backend.globber.auth.dto.response.JwtTokenResponse;
import backend.globber.auth.repository.MemberRepository;
import backend.globber.auth.repository.RefreshTokenRedisRepository;
import backend.globber.auth.repository.RefreshTokenRedisRepository.Rotation;
import backend.globber.auth.service.TokenService;
import backend.globber.auth.util.AccessTokenBlacklist;
import backend.globber.auth.util.JwtTokenProvider;
import backend.globber.common.service.S3ObjectDeleter;
import backend.globber.exception.spec.CustomAuthException;
import backend.globber.exception.spec.CustomTokenException;
import backend.globber.exception.spec.UsernameNotFoundException;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;


@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class TokenServiceImpl implements TokenService {

    private final MemberRepository memberRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenRedisRepository refreshTokenRepository;
    private final S3ObjectDeleter s3ObjectDeleter;
    private final AccessTokenBlacklist accessTokenBlacklist;
    private final MemberDataEraser memberDataEraser;

    static final String WITHDRAWN_NAME = "탈퇴한 사용자";

    // todo: specify error handler
    @Override
    public void updateRefreshToken(String email, String refreshTokenID) {
        // 사용자 체크
        if (memberRepository.existsByEmail(email)) {
            refreshTokenRepository.save(RefreshToken.of(email, refreshTokenID));
        } else {
            throw new UsernameNotFoundException("해당 이메일을 가진 사용자가 존재하지 않습니다.");
        }
    }

    // todo: specify error handler
    @Override
    public JwtTokenResponse updateAccessToken(String accessToken, String refreshToken) {
        // 재발급은 만료된 액세스 토큰으로 요청하므로 서명만 검증하고 만료는 허용한다
        Claims accessClaims = jwtTokenProvider.getClaimsAllowingExpired(
                jwtTokenProvider.resolveBearerToken(accessToken));
        // 사용자 체크
        Member member = memberRepository.findByEmail(accessClaims.getSubject()).orElseThrow(
                () -> new UsernameNotFoundException("해당 이메일을 가진 사용자가 존재하지 않습니다.")
        );
        // 토큰 유효여부 체크 (서명·만료)
        jwtTokenProvider.validateToken(refreshToken);

<<<<<<< HEAD
        // 현재 토큰이면 새 토큰으로 교체하고, 직전 토큰이면 유예 시간 안에서만 이미 교체된 토큰을 돌려준다(GLB-401)
        Rotation rotation = refreshTokenRepository.rotate(
                member.getEmail(), refreshToken, jwtTokenProvider.createRefreshToken());
        switch (rotation.outcome()) {
            case MISSING -> throw new CustomTokenException("해당 이메일을 가진 사용자의 RefreshToken이 존재하지 않습니다.");
            case REUSED -> {
                log.warn("이미 교체된 리프레시 토큰이 다시 사용되어 회원의 리프레시 토큰을 모두 무효화함: memberId={}", member.getId());
                throw new CustomTokenException("RefreshToken이 일치하지 않습니다.");
            }
            default -> {
            }
        }
=======
        // 토큰 동일여부 체크
        if (!refreshTokenEntity.matches(refreshToken)) {
            throw new CustomTokenException("RefreshToken이 일치하지 않습니다.");
        }
        // 토큰 갱신
>>>>>>> origin/main
        List<String> roles = accessClaims.get("role", List.class);
        String newAccessToken = jwtTokenProvider.createAccessToken(member.getEmail(), roles);
        return JwtTokenResponse.toResponse(newAccessToken, rotation.refreshToken());
    }

    @Override
    public void logout(String accessToken) {
        // Bearer 형식 확인 및 토큰 유효여부 체크 (이미 로그아웃한 토큰이면 여기서 401)
        String rawToken = jwtTokenProvider.resolveBearerToken(accessToken);
        Claims claims = jwtTokenProvider.getClaims(rawToken);
        // RefreshToken이 없어도 로그아웃은 성공으로 처리한다
<<<<<<< HEAD
        // 현재 토큰과 로테이션 유예 기록까지 모두 지운다
        refreshTokenRepository.deleteAll(claims.getSubject());
=======
        refreshTokenRepository.findById(claims.getSubject()).ifPresent(refreshTokenRepository::delete);
>>>>>>> origin/main
        // 남은 만료 시간 동안 같은 액세스 토큰을 쓰지 못하게 한다
        accessTokenBlacklist.add(rawToken, claims.getExpiration());
    }

    @Override
    public Long getMemberIdFromAccessToken(String accessToken) {
        // Bearer 형식 확인 및 토큰 유효여부 체크
        if (!jwtTokenProvider.validateToken(jwtTokenProvider.resolveBearerToken(accessToken))) {
            throw new CustomTokenException("토큰이 유효하지 않습니다.");
        }
        // 사용자 체크
        Member member = memberRepository.findByEmail(
                jwtTokenProvider.getEmailForAccessToken(accessToken)).orElseThrow(
                () -> new UsernameNotFoundException("해당 이메일을 가진 사용자가 존재하지 않습니다.")
        );
        return member.getId();
    }

    @Override
    @Transactional
    @CacheEvict(value = "memberTravels", key = "#memberId", cacheManager = "memberTravelCacheManager")
    public void deleteMember(Long memberId) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new CustomAuthException("해당 회원을 찾을 수 없습니다."));

        // 탈퇴한 회원의 기록 사진(원본·썸네일·표시용)과 프로필 이미지는 커밋 뒤 S3에서 지운다
        List<String> objectKeys = new ArrayList<>(memberDataEraser.findImageKeys(memberId));
        if (member.getProfileImageKey() != null) {
            objectKeys.add(member.getProfileImageKey());
        }
        s3ObjectDeleter.deleteAfterCommit(objectKeys);

        // 기록·사진·이모지·반응·여행 지도·북마크·인사이트를 지운다(GLB-398)
        memberDataEraser.eraseAll(memberId);

        // eraseAll이 영속성 컨텍스트를 비우므로 회원을 다시 읽어 익명화한다
        Member erased = memberRepository.findById(memberId)
                .orElseThrow(() -> new CustomAuthException("해당 회원을 찾을 수 없습니다."));
        String randomSuffix = UUID.randomUUID().toString();
        String newEmail = "deleted_" + randomSuffix + "@deleted.com";
        erased.updateEmail(newEmail);
        erased.changeName(WITHDRAWN_NAME);
        erased.changeProfileImage(null);
        erased.setDeleted(true);
        erased.setDeletedAt(LocalDateTime.now());
    }
}
