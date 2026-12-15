package com.xiaozhi.platform.config;

import com.xiaozhi.platform.ApiException;
import com.xiaozhi.platform.Audit;
import com.xiaozhi.platform.Slice;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@SecurityRequirement(name="bearer")
@PreAuthorize("hasRole('APP') or hasAuthority('persona:manage')")
class PersonaController {
    private static final String ADMIN = "/api/admin/personas";
    private static final String APP = "/api/app/personas";
    private final JdbcTemplate db;
    private final Audit audit;
    private final DeviceConfigService configs;

    PersonaController(JdbcTemplate db, Audit audit, DeviceConfigService configs) {
        this.db = db;
        this.audit = audit;
        this.configs = configs;
    }

    record Template(long id, boolean system, DeviceConfig.Persona persona, DeviceConfig.Voice voice) {}
    record Definition(@NotNull @Valid DeviceConfig.Persona persona, @NotNull @Valid DeviceConfig.Voice voice) {}

    private Long owner(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_APP"))
                ? Long.valueOf(auth.getName()) : null;
    }

    @GetMapping({APP,ADMIN})
    public Slice<Template> list(Authentication auth, @RequestParam(defaultValue="") @Size(max=100) String q,
                                @RequestParam(defaultValue="1") @Positive int page,
                                @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return Slice.of(db.query("""
                SELECT id,owner_user_id IS NULL,name,system_prompt,language,greeting,voice_provider,voice_id
                FROM persona WHERE (owner_user_id IS NULL OR owner_user_id=?) AND LOCATE(?,name)>0
                ORDER BY id DESC LIMIT ? OFFSET ?
                """,(rs,i) -> new Template(rs.getLong(1),rs.getBoolean(2),
                        new DeviceConfig.Persona(rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6)),
                        new DeviceConfig.Voice(rs.getString(7),rs.getString(8))),owner(auth),q,size+1,(page-1L)*size),size);
    }

    @GetMapping("/api/admin/voices")
    public java.util.List<String> voices() {
        return configs.voices();
    }

    private void validate(Definition body) {
        String voice = body.voice().voiceId();
        if (!voice.isEmpty() && !configs.voices().contains(voice))
            throw new ApiException(400,"INVALID_VOICE","音色不可用");
    }

    private void record(Authentication auth, String action, long id, HttpServletRequest request) {
        audit.record(owner(auth)==null ? "ADMIN" : "APP",Long.valueOf(auth.getName()),action,"PERSONA",id,request.getRemoteAddr());
    }

    private ApiException missing() {
        return new ApiException(404,"PERSONA_NOT_FOUND","角色模板不存在");
    }

    @PostMapping({APP,ADMIN})
    @Transactional
    public Template create(@RequestBody @Valid Definition body, Authentication auth, HttpServletRequest request) {
        validate(body);
        var p = body.persona();
        db.update("""
                INSERT INTO persona(owner_user_id,name,system_prompt,language,greeting,voice_provider,voice_id)
                VALUES (?,?,?,?,?,?,?)
                """,owner(auth),p.name(),p.prompt(),p.language(),p.greeting(),body.voice().provider(),body.voice().voiceId());
        long id = db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        record(auth,"PERSONA_CREATE",id,request);
        return new Template(id,owner(auth)==null,p,body.voice());
    }

    @PutMapping({APP+"/{id}",ADMIN+"/{id}"})
    @Transactional
    public void edit(@PathVariable @Positive long id, @RequestBody @Valid Definition body,
                     Authentication auth, HttpServletRequest request) {
        validate(body);
        var p = body.persona();
        if (db.update("""
                UPDATE persona SET name=?,system_prompt=?,language=?,greeting=?,voice_provider=?,voice_id=?
                WHERE id=? AND owner_user_id <=> ?
                """,p.name(),p.prompt(),p.language(),p.greeting(),body.voice().provider(),body.voice().voiceId(),
                id,owner(auth))!=1) throw missing();
        record(auth,"PERSONA_UPDATE",id,request);
    }

    @DeleteMapping({APP+"/{id}",ADMIN+"/{id}"})
    @Transactional
    public void delete(@PathVariable @Positive long id, Authentication auth, HttpServletRequest request) {
        if (db.update("DELETE FROM persona WHERE id=? AND owner_user_id <=> ?",id,owner(auth))!=1) throw missing();
        record(auth,"PERSONA_DELETE",id,request);
    }
}
