package com.xiaozhi.platform.device;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
interface DeviceMapper {
    record Device(long id, String deviceId, String serialNo, String model, String status, String nickname,
                  String modVersion, String firmwareVersion, Instant lastSeenAt, String lastIp,
                  Instant createdAt, long activeCredentials, boolean online) {}
    record Credential(long id, Instant notBefore, Instant expiresAt, Instant revokedAt, Instant rotatedAt,
                      long createdBy, Instant createdAt, String status) {}

    String DEVICE = """
            SELECT d.id,d.device_id,d.serial_no,d.model,d.status,d.nickname,d.mod_version,d.firmware_version,
                   d.last_seen_at,d.last_ip,d.created_at,
                   (SELECT COUNT(*) FROM device_credential c WHERE c.device_id=d.id AND c.revoked_at IS NULL
                       AND c.not_before<=NOW(3) AND c.expires_at>NOW(3)) AS active_credentials,
                   COALESCE(d.online_until>NOW(3), FALSE) AS online
            FROM device d
            """;
    String FILTER = """
            WHERE (#{status}='' OR d.status=#{status})
              AND (#{q}='' OR LOCATE(#{q},d.device_id)>0 OR LOCATE(#{q},d.serial_no)>0 OR LOCATE(#{q},d.model)>0)
            """;
    String CREDENTIAL = """
            SELECT id,not_before,expires_at,revoked_at,rotated_at,created_by,created_at,
                CASE WHEN revoked_at IS NOT NULL THEN 'REVOKED'
                     WHEN expires_at<=NOW(3) THEN 'EXPIRED'
                     WHEN not_before>NOW(3) THEN 'PENDING'
                     WHEN rotated_at IS NOT NULL THEN 'RETIRING'
                     ELSE 'ACTIVE' END AS status
            FROM device_credential WHERE device_id=#{id}
            """;

    @Select(DEVICE + FILTER + " ORDER BY d.id DESC LIMIT #{size} OFFSET #{offset}")
    List<Device> list(String q, String status, int size, long offset);

    @Select("SELECT COUNT(*) FROM device d " + FILTER)
    long count(String q, String status);

    @Select(DEVICE + " WHERE d.id=#{id}")
    Device find(long id);

    @Select(CREDENTIAL + " AND id=#{cid}")
    Credential credential(long id, long cid);

    @Select(CREDENTIAL + " ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<Credential> credentials(long id, int size, long offset);

    @Select("SELECT COUNT(*) FROM device_credential WHERE device_id=#{id}")
    long credentialCount(long id);
}
