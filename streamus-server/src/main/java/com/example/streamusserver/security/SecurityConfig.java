package com.example.streamusserver.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableWebSecurity
public class SecurityConfig implements WebMvcConfigurer {

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @Value("${file.path}")
    private String filePath;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/**").permitAll()
                        .requestMatchers("/public/**").permitAll()
                        .requestMatchers("/static/**").permitAll()
                        .requestMatchers("/**/*.jpg").permitAll()
                        .requestMatchers("/**/*.jpeg").permitAll()
                        .requestMatchers("/**/*.png").permitAll()
                        .requestMatchers("/**/*.gif").permitAll()
                        .requestMatchers("/**/*.mp4").permitAll()
                        .requestMatchers("/**/*.mp3").permitAll()
                        .requestMatchers("/uploads/**", "/stories/**").permitAll()
                        .requestMatchers("/**/*.webp", "/**/*.heic", "/**/*.mov", "/**/*.JPG", "/**/*.JPEG", "/**/*.PNG", "/**/*.MP4").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated()
                )
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .headers(headers -> headers
                        .frameOptions(frameOptions -> frameOptions.disable())
                        .cacheControl(cache -> cache.disable())
                );

        return http.build();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String uploadLocation = java.nio.file.Paths.get(filePath)
                .toAbsolutePath()
                .normalize()
                .toUri()
                .toString();
        if (!uploadLocation.endsWith("/")) {
            uploadLocation += "/";
        }

        registry.addResourceHandler("/public/**")
                .addResourceLocations(uploadLocation, "file:public/", "file:streamus-server/public/")
                .setCachePeriod(0);

        // Раздача изображений, загруженных в чат (ChatController)
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:uploads/", uploadLocation)
                .setCachePeriod(0);

        registry.addResourceHandler("/static/**")
                .addResourceLocations("classpath:/static/")
                .setCachePeriod(0);
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration) throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CommandLineRunner fixStoryConstraint(JdbcTemplate jdbcTemplate) {
        return args -> {
            jdbcTemplate.execute("ALTER TABLE stories_viewed_by DROP CONSTRAINT IF EXISTS stories_viewed_by_viewed_by_id_key");
        };
    }
}