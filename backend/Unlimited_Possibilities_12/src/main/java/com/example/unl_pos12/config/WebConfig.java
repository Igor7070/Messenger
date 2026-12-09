package com.example.unl_pos12.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**") // Позволяет запросы ко всем эндпоинтам
                .allowedOrigins("https://unlimitedpossibilities12.org",
                        "https://igor7070.github.io",   // сайт на Pages: иначе fetch к /models/ упирался в 403
                        "http://localhost:3000")
                .allowedMethods("DELETE", "GET", "POST", "PUT", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true);
    }
}
