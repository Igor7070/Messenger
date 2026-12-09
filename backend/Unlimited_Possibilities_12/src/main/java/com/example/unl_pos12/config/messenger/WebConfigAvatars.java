package com.example.unl_pos12.config.messenger;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
//@EnableWebMvc
public class WebConfigAvatars implements WebMvcConfigurer {
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/avatars/**")
                .addResourceLocations(com.example.unl_pos12.service.StoragePaths.avatarsLocation());
        /* Модели перевода и распознавания речи: прежде их отдавал сайт на
           GitHub Pages, но 685 МБ он собирать перестал. Теперь отдаём сами,
           и надолго в кеш браузера — файлы неизменные. */
        registry.addResourceHandler("/models/**")
                .addResourceLocations(com.example.unl_pos12.service.StoragePaths.modelsLocation())
                .setCachePeriod(60 * 60 * 24 * 365);
    }
}
