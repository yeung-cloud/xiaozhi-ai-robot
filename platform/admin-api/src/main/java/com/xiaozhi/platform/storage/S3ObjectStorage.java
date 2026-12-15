package com.xiaozhi.platform.storage;

import java.net.URI;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

final class S3ObjectStorage implements ObjectStorage, AutoCloseable {
    private final String bucket;
    private final S3Client client;

    S3ObjectStorage(StorageConfiguration.S3 config) {
        bucket = config.bucket();
        client = S3Client.builder()
                .endpointOverride(URI.create(config.endpoint()))
                .region(Region.of(config.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(config.accessKey(), config.secretKey())))
                .forcePathStyle(config.pathStyle())
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .build();
    }

    @Override
    public void put(String key, byte[] bytes) {
        client.putObject(b -> b.bucket(bucket).key(ObjectStorage.checkKey(key)), RequestBody.fromBytes(bytes));
    }

    @Override
    public byte[] get(String key) {
        return client.getObjectAsBytes(b -> b.bucket(bucket).key(ObjectStorage.checkKey(key))).asByteArray();
    }

    @Override
    public void delete(String key) {
        client.deleteObject(b -> b.bucket(bucket).key(ObjectStorage.checkKey(key)));
    }

    @Override
    public void close() {
        client.close();
    }
}
