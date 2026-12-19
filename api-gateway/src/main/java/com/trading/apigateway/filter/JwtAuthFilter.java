package com.trading.apigateway.filter;


import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.security.Key;


//JWT Authentication Filter
//Applied to all routes except /api/v1/auth/**

//Flow - 1) Extract JWT from Authorization Header
//2) Validate JWT signature and expiry
//3) Extract userId from token claims
//4) Add userId to request header for downstream services
//5) Forward request to correct services
@Component
@Slf4j
public class JwtAuthFilter extends AbstractGatewayFilterFactory<JwtAuthFilter.Config> {

    @Value("${jwt.secret}")
    private String secret;

    public JwtAuthFilter() {
        super(Config.class);
    }

    @Override
    public GatewayFilter apply(Config config) {
        return ((exchange, chain) -> {

            ServerHttpRequest request = exchange.getRequest();
            String path=request.getPath().toString();

            //skip JWT for public endpoints
            if(isPublicEndpoint(path)){
                log.debug("Public endpoint - skipping JWT: {}",path);
                return chain.filter((exchange));
            }

            if (request.getHeaders().getFirst("Authorization") == null) {
                log.warn("Missing Authorization header: {}", path);

                return unauthorizedResponse(exchange, "Authorization header missing");
            }

            String authHeader = request.getHeaders()
                    .getFirst("Authorization");

            //No token - Reject
            if(authHeader ==null || !authHeader.startsWith("Bearer ")){
                log.warn("Missing or invalid Authorization Header");
                return unauthorizedResponse(exchange,"Invalid Authorization format");
            }

            String token = authHeader.substring(7);

            try {
                Claims claims = extractClaims(token);
                String userId =claims.get("userId",String.class);
                String email =claims.getSubject();

                log.debug("userId: {} email: {} ",userId,email);

                //Add userId to request header for downstream services
                ServerHttpRequest modifiedrequest = request
                        .mutate()
                        .header("X-User-Id", userId)
                        .build();
                return chain.filter(
                        exchange.mutate()
                                .request(modifiedrequest)
                                .build());

            } catch (Exception e) {
                log.error("Invalid JWT Token: {}",e.getMessage());
                return unauthorizedResponse(exchange,"Invalid JWT Token");
            }

        });
    }

    private boolean isPublicEndpoint(String path) {
        return path.contains("/register") ||
                path.contains("/login") ||
                path.contains("/health") ||
                path.contains("/ws");
    }

    private Mono<Void> unauthorizedResponse(ServerWebExchange exchange, String message) {
        log.warn("Unauthorized: {}",message);

        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        return exchange.getResponse().setComplete();
    }

    private Claims extractClaims(String token) {
        return Jwts.parser()
                .setSigningKey(getSignInKey())
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

    private Key getSignInKey() {
        byte[] keyBytes = Decoders.BASE64.decode(secret);
        return Keys.hmacShaKeyFor(keyBytes);
    }
    

    public static class Config{
        //for filter factory
    }
}

