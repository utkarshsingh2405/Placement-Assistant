package com.placementassist.portal.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.concurrent.TimeUnit;

@Configuration
public class PortalWebMvcConfig implements WebMvcConfigurer {

    @Override
    public void configurePathMatch(PathMatchConfigurer configurer) {
        configurer.addPathPrefix("/institute", HandlerTypePredicate.forBasePackage("com.placementassist.institute"));
        configurer.addPathPrefix("/placement", HandlerTypePredicate.forBasePackage("com.placementassist.placement"));
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        CacheControl assetCache = CacheControl.noCache().mustRevalidate();

        // Always revalidate static CSS, JS, icons, and brand assets so deployments take effect immediately
        registry.addResourceHandler("/css/**")
                .addResourceLocations("classpath:/static/css/")
                .setCacheControl(assetCache);
        registry.addResourceHandler("/js/**")
                .addResourceLocations("classpath:/static/js/")
                .setCacheControl(assetCache);
        registry.addResourceHandler("/icons/**")
                .addResourceLocations("classpath:/static/icons/")
                .setCacheControl(assetCache);
        registry.addResourceHandler("/textures/**")
                .addResourceLocations("classpath:/static/textures/")
                .setCacheControl(assetCache);

        // Forward /pages/** to Institute's static pages folder (preserving old Gateway behavior)
        registry.addResourceHandler("/pages/**")
                .addResourceLocations("classpath:/static/institute/pages/");

        // Portal static root resources (index, login, register, etc.)
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/");
    }
}
