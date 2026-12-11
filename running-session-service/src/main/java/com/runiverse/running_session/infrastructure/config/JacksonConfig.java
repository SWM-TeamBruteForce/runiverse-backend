package com.runiverse.running_session.infrastructure.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ext.javatime.ser.LocalDateTimeSerializer;
import tools.jackson.databind.module.SimpleModule;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

// 메인과 같다 — 응답 시각을 초 단위로 통일한다(api-convention). 앱은 어느 서버가 답했는지 모른다
@Configuration
public class JacksonConfig {

    public static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    @Bean
    JsonMapperBuilderCustomizer localDateTimeSecondsFormat() {
        SimpleModule module = new SimpleModule()
                .addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(SECONDS));
        return builder -> builder.addModule(module);
    }
}
