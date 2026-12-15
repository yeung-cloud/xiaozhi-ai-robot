package com.xiaozhi.platform.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.networknt.schema.*;
import com.xiaozhi.platform.ApiException;
import com.xiaozhi.platform.Audit;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FaceLibrary {
    record Asset(long id, boolean system, String status, String sha256, JsonNode content) {}
    record FacePage(List<Asset> items, boolean more) {}
    private static final int LIMIT = 4096;
    private static final String SELECT = """
            SELECT id,owner_user_id IS NULL,status,HEX(sha256),content_json
            FROM asset WHERE type='FACE_JSON'
            """;
    private final JdbcTemplate db;
    private final Audit audit;
    private final ObjectMapper json;
    private final JsonSchema schema;

    FaceLibrary(JdbcTemplate db, Audit audit, ObjectMapper mapper) throws IOException {
        this.db = db;
        this.audit = audit;
        json = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        try (var stream = getClass().getResourceAsStream("/face-v1.schema.json")) {
            schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7).getSchema(stream);
        }
    }

    private ApiException invalid() {
        return new ApiException(400,"INVALID_FACE","请检查 v1 表情格式、颜色、画布和五官尺寸");
    }

    private JsonNode parse(String text) {
        try {
            return json.readTree(text);
        } catch (IOException e) {
            throw invalid();
        }
    }

    private double n(JsonNode obj, String key) {
        return obj.get(key).doubleValue();
    }

    // JSON Schema covers the closed object shapes. Geometry also depends on sibling fields.
    private void validate(JsonNode value) {
        if (!schema.validate(value).isEmpty() || value.get("name").asText().isBlank()) throw invalid();
        var canvas = value.get("canvas");
        double w = n(canvas,"width"), h = n(canvas,"height");
        if (w+n(canvas,"left") > 320 || h+n(canvas,"top") > 240) throw invalid();
        for (var eye : value.at("/shape/eyes")) {
            double ew = n(eye,"eyelidWidth"), eh = n(eye,"eyelidHeight");
            double x = n(eye,"x"), y = n(eye,"y");
            if (ew > w || eh > h || x < ew/2 || x > w-ew/2 || y < eh/2 || y > h-eh/2) throw invalid();
            if (eye.has("radius")) {
                if (2*n(eye,"radius") > Math.min(ew,eh)) throw invalid();
            } else if (n(eye,"width") > ew || n(eye,"height") > eh ||
                    2*n(eye,"r") > Math.min(n(eye,"width"),n(eye,"height"))) throw invalid();
        }
        var mouth = value.at("/shape/mouth");
        if (n(mouth,"x") > w || n(mouth,"y") > h || n(mouth,"maxWidth") > w || n(mouth,"maxHeight") > h ||
                n(mouth,"minWidth") > n(mouth,"maxWidth") || n(mouth,"minHeight") > n(mouth,"maxHeight")) throw invalid();
    }

    private Asset map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Asset(rs.getLong(1),rs.getBoolean(2),rs.getString(3),rs.getString(4),parse(rs.getString(5)));
    }

    FacePage list(Long user, int page, int size) {
        String sql = SELECT + (user == null ? "" : " AND (owner_user_id=? OR (owner_user_id IS NULL AND status='APPROVED'))")
                + " ORDER BY id DESC LIMIT ? OFFSET ?";
        long offset = (page-1L)*size;
        var items = db.query(sql, this::map, user == null ? new Object[]{size+1,offset} : new Object[]{user,size+1,offset});
        return new FacePage(items.stream().limit(size).toList(),items.size()>size);
    }

    private ApiException missing() {
        return new ApiException(404,"FACE_NOT_FOUND","表情不存在或不可用");
    }

    Asset applicable(long id, long user) {
        return db.query(SELECT + """
                AND id=? AND ((owner_user_id=? AND status<>'REJECTED')
                  OR (owner_user_id IS NULL AND status='APPROVED')) FOR UPDATE
                """,this::map,id,user).stream().findFirst().orElseThrow(this::missing);
    }

    @Transactional
    public Asset save(Long id, Long user, long actor, InputStream in, String ip) throws IOException {
        byte[] raw = in.readNBytes(LIMIT+1);
        if (raw.length > LIMIT) throw new ApiException(413,"FACE_TOO_LARGE","表情 JSON 不能超过 4096 字节");
        JsonNode value = parse(new String(raw,StandardCharsets.UTF_8));
        validate(value);
        String text = value.toString();
        String name = value.get("name").asText();
        String status = user == null ? "APPROVED" : "PENDING";
        boolean create = id == null;
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        if (create) {
            db.update("""
                    INSERT INTO asset(owner_user_id,type,name,content_json,sha256,size_bytes,status)
                    VALUES (?,'FACE_JSON',?,?,UNHEX(SHA2(?,256)),?,?)
                    """,user,name,text,text,bytes,status);
            id = db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        } else if (db.update("""
                UPDATE asset SET name=?,content_json=?,sha256=UNHEX(SHA2(?,256)),size_bytes=?,status=?
                WHERE id=? AND type='FACE_JSON' AND owner_user_id <=> ?
                """,name,text,text,bytes,status,id,user) != 1) throw missing();
        audit.record(user == null ? "ADMIN" : "APP",actor,create ? "FACE_CREATE" : "FACE_UPDATE","ASSET",id,ip);
        return db.queryForObject(SELECT+" AND id=?",this::map,id);
    }

    @Transactional
    public void delete(long id, Long user, long actor, String ip) {
        if (db.update("DELETE FROM asset WHERE id=? AND type='FACE_JSON' AND owner_user_id <=> ?",id,user)!=1)
            throw missing();
        audit.record(user == null ? "ADMIN" : "APP",actor,"FACE_DELETE","ASSET",id,ip);
    }

    @Transactional
    public void review(long id, String status, String sha256, long admin, String ip) {
        if (db.update("""
                UPDATE asset SET status=? WHERE id=? AND owner_user_id IS NOT NULL AND type='FACE_JSON'
                AND sha256=UNHEX(?)
                """,status,id,sha256)!=1) throw new ApiException(409,"FACE_CHANGED","表情已更改，请刷新");
        audit.admin(admin,"FACE_"+status,"ASSET",id,ip);
    }
}
