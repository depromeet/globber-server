package backend.globber.membertravel.config;

import org.apache.commons.logging.LogFactory;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import backend.globber.membertravel.controller.dto.response.MemberTravelAllResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

@Configuration
@EnableCaching
public class MemberTravelCacheManagerConfig implements CachingConfigurer {

    /**
     * 캐시 저장소(Redis) 오류는 경고 로그만 남기고 넘어간다. 조회는 DB에서 읽고, 수정·삭제·탈퇴 요청은 실패하지 않는다.
     */
    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler(LogFactory.getLog(MemberTravelCacheManagerConfig.class), false);
    }

    @Bean(name = "memberTravelCacheManager")
    public CacheManager MemberTravelCacheManager(
        @Qualifier("redisTemplate4") RedisTemplate<String, MemberTravelAllResponse> redisTemplate4) {

        return RedisCacheManager.RedisCacheManagerBuilder
            .fromConnectionFactory(redisTemplate4.getConnectionFactory())
            .cacheDefaults(RedisCacheConfiguration.defaultCacheConfig()
                .serializeValuesWith(
                    RedisSerializationContext.SerializationPair.fromSerializer(
                        new Jackson2JsonRedisSerializer<>(MemberTravelAllResponse.class)
                    )
                )
                .prefixCacheNameWith("cache:memberTravels:")
                // 무효화와 늦은 조회 저장이 엇갈리면 이전 값이 남을 수 있어, 남더라도 최대 5분이 되도록 짧게 둔다
                .entryTtl(Duration.ofMinutes(5))
            )
            // 저장·비우기를 트랜잭션 커밋 뒤에 실행해, 커밋 전 데이터가 캐시에 다시 들어가지 않게 한다
            .transactionAware()
            .build();
    }
}

