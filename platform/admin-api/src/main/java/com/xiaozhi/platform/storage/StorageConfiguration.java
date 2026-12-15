package com.xiaozhi.platform.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

@Configuration
@EnableConfigurationProperties(StorageConfiguration.Settings.class)
class StorageConfiguration {
    enum Type { LOCAL, S3 }

    @ConfigurationProperties("storage")
    record Settings(@DefaultValue("local") Type type, @DefaultValue("objects") Path localDir, S3 s3) {}
    record S3(String endpoint, String region, String bucket, String accessKey, String secretKey, boolean pathStyle) {}

    @Bean
    ObjectStorage objectStorage(Settings settings) throws IOException {
        if (settings.type() == Type.LOCAL) return new LocalObjectStorage(settings.localDir());
        S3 s3 = settings.s3();
        if (s3 == null || !Stream.of(s3.endpoint(), s3.region(), s3.bucket(), s3.accessKey(), s3.secretKey())
                .allMatch(StringUtils::hasText)) {
            throw new IllegalStateException("Missing STORAGE_S3 configuration");
        }
        return new S3ObjectStorage(s3);
    }
}
