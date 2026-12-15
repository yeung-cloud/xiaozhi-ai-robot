package com.xiaozhi.platform.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.xiaozhi.platform.ApiException;
import com.xiaozhi.platform.Audit;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DeviceConfigService {
    record Snapshot(@NotNull @PositiveOrZero Long version, @Valid @NotNull DeviceConfig config) {}
    record GatewayConfig(long version, DeviceConfig config, String status, long bindingId) {}
    private record Device(long id, long version, int limit, String status, String json, Long owner, long bindingId) {}

    private final JdbcTemplate db;
    private final Audit audit;
    private final FaceLibrary faces;
    private final ObjectMapper json;
    private final Validator validator;
    private final List<String> voices;

    List<String> voices() {
        return voices;
    }

    DeviceConfigService(JdbcTemplate db, Audit audit, FaceLibrary faces, ObjectMapper mapper, Validator validator,
                        @Value("${DEVICE_VOICES:Tina}") List<String> voices) {
        this.db = db;
        this.audit = audit;
        this.faces = faces;
        this.validator = validator;
        this.voices = List.copyOf(voices);
        if (voices.stream().anyMatch(v -> !v.matches("[A-Za-z][A-Za-z0-9_-]{0,63}")))
            throw new IllegalArgumentException("Invalid DEVICE_VOICES");
        // Restrict coercion to this endpoint without changing existing clients.
        json = mapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        json.coercionConfigFor(LogicalType.Integer).setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        for (var shape : List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean))
            json.coercionConfigFor(LogicalType.Textual).setCoercion(shape, CoercionAction.Fail);
    }

    private Device find(String deviceId, Long user, boolean lock) {
        String sql = """
                SELECT d.id,d.config_version,d.max_control_bytes,d.status,c.config_json,d.owner_user_id,
                    (SELECT MAX(h.id) FROM device_binding_history h WHERE h.device_id=d.id)
                FROM device d LEFT JOIN device_config c ON c.device_id=d.id AND c.version=d.config_version
                WHERE d.device_id=?
                """;
        if (user != null) sql += " AND d.owner_user_id=? AND d.status='BOUND'";
        if (lock) sql += " FOR UPDATE";
        return db.query(sql, (rs,i) -> new Device(rs.getLong(1),rs.getLong(2),rs.getInt(3),
                rs.getString(4),rs.getString(5),rs.getObject(6,Long.class),rs.getLong(7)), user == null ? new Object[]{deviceId} : new Object[]{deviceId,user})
                .stream().findFirst().orElseThrow(() -> new ApiException(404,"DEVICE_NOT_FOUND","设备不存在"));
    }

    private DeviceConfig read(Device device) {
        if (device.json() == null || !"BOUND".equals(device.status())) return DeviceConfig.DEFAULT;
        try {
            return json.readValue(device.json(), DeviceConfig.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("INVALID_STORED_CONFIG");
        }
    }

    Snapshot owned(String deviceId, long user) {
        var device = find(deviceId, user, false);
        return new Snapshot(device.version(), read(device));
    }

    GatewayConfig gateway(String deviceId) {
        var device = find(deviceId, null, false);
        return new GatewayConfig(device.version(), read(device), device.status(), device.bindingId());
    }

    Long historyOwner(String deviceId, Long bindingId) {
        var device = find(deviceId,null,true);
        if (!"BOUND".equals(device.status()) || (bindingId != null && bindingId != device.bindingId())) return null;
        return read(device).chatHistory().enabled() ? device.owner() : null;
    }

    private Snapshot validate(JsonNode body) {
        Snapshot value;
        try {
            value = json.convertValue(body, Snapshot.class);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (value == null || !validator.validate(value).isEmpty()) throw invalid();
        String voice = value.config().voice().voiceId();
        if (!voice.isEmpty() && !voices.contains(voice)) throw invalid();
        return value;
    }

    private ApiException invalid() {
        return new ApiException(400,"INVALID_CONFIG","请检查配置字段、音色、长度和取值范围");
    }

    private byte[] encode(Object value) {
        try {
            return json.writeValueAsBytes(value);
        } catch (JsonProcessingException e) {
            throw invalid();
        }
    }

    @Transactional
    public Snapshot save(String deviceId, long user, JsonNode body, String ip) {
        Device device = find(deviceId, user, true);
        // Older clients omit this field. Never silently re-enable an opted-out device.
        if (body.path("config") instanceof com.fasterxml.jackson.databind.node.ObjectNode config) {
            if (!config.has("chatHistory")) config.set("chatHistory",json.valueToTree(read(device).chatHistory()));
            if (!config.at("/chatHistory/enabled").isBoolean()) throw invalid();
        }
        return persist(device,user,validate(body),ip);
    }

    @Transactional
    public Snapshot apply(String deviceId, long user, long assetId, long version, String ip) {
        var device = find(deviceId,user,true);
        var current = read(device);
        var asset = faces.applicable(assetId,user).content();
        var colors = json.convertValue(asset.get("colors"),DeviceConfig.Colors.class);
        var face = new DeviceConfig.Face(asset.get("emotion").asText(),colors);
        var config = new DeviceConfig(current.nickname(),current.persona(),current.voice(),current.audio(),
                face,current.chatHistory());
        return persist(device,user,new Snapshot(version,config),ip);
    }

    @Transactional
    public Snapshot rename(String deviceId, long user, long version, String nickname, String ip) {
        var device = find(deviceId,user,true);
        var c = read(device);
        var config = new DeviceConfig(nickname,c.persona(),c.voice(),c.audio(),c.face(),c.chatHistory());
        return persist(device,user,new Snapshot(version,config),ip);
    }

    private Snapshot persist(Device device, long user, Snapshot input, String ip) {
        if (input.version() != device.version())
            throw new ApiException(409,"CONFIG_CONFLICT","配置已更新，请重新加载后编辑");
        var config = input.config();
        var next = new Snapshot(device.version()+1, config);
        // Budget both the full saved snapshot and the actual downlink with a maximum length session ID.
        var push = Map.of("type","device.config.push","sessionId","s".repeat(64),"version",next.version(),
                "config",Map.of("audio",config.audio(),"face",config.face()));
        if (encode(next).length >= device.limit() || encode(push).length >= device.limit())
            throw new ApiException(400,"CONFIG_TOO_LARGE","配置需小于 " + device.limit() + " 字节，请缩短内容");
        db.update("UPDATE device SET config_version=?, nickname=NULLIF(?,'') WHERE id=?",
                next.version(),config.nickname(),device.id());
        db.update("INSERT INTO device_config(device_id,version,config_json,updated_by) VALUES (?,?,?,?)",
                device.id(),next.version(),new String(encode(config),StandardCharsets.UTF_8),"APP:"+user);
        audit.record("APP",user,"CONFIG_UPDATE","DEVICE",device.id(),ip);
        return next;
    }
}
