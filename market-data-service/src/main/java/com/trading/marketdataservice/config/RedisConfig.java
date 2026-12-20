package com.trading.marketdataservice.config;

import com.trading.marketdataservice.dto.StockPrice;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import tools.jackson.databind.ObjectMapper;

@Configuration
public class RedisConfig {

    @Bean
    public RedisTemplate<String, Object> redisTemplate(
            RedisConnectionFactory connectionFactory) {

        RedisTemplate<String, Object> template =
                new RedisTemplate<>();

        template.setConnectionFactory(connectionFactory);

        template.setKeySerializer(
                new StringRedisSerializer()
        );

        JacksonJsonRedisSerializer<StockPrice> serializer =
                new JacksonJsonRedisSerializer<>(
                        new ObjectMapper(),
                        StockPrice.class
                );

        template.setValueSerializer(serializer);

        template.afterPropertiesSet();

        return template;
    }
}