package com.marketai.backend.config;

import com.marketai.backend.security.JwtAuthenticationFilter;
import com.marketai.backend.security.TeamSecurityFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    private final TeamSecurityFilter teamSecurityFilter;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> {})
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // 认证接口放行
                .requestMatchers("/api/v1/auth/register", "/api/v1/auth/login").permitAll()
                // Swagger / Actuator 放行
                .requestMatchers(
                    "/swagger-ui/**",
                    "/v3/api-docs/**",
                    "/swagger-ui.html",
                    "/actuator/**"
                ).permitAll()
                // WebSocket 握手由 WebSocketAuthInterceptor 负责认证
                .requestMatchers("/ws/**").permitAll()
                // 公开分享页与导出下载：分享依赖 shareToken，下载依赖不可猜的 downloadToken
                .requestMatchers("/api/v2/share/**",
                        "/api/v2/reports/exports/*/download").permitAll()
                // 邀请预览公开, /api/v2/invitations/accept 仍需登录
                .requestMatchers(HttpMethod.GET, "/api/v2/invitations/*").permitAll()
                // 其余需要认证
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(teamSecurityFilter, JwtAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}