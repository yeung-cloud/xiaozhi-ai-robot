package com.xiaozhi.platform.config;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@SecurityRequirement(name="bearer")
class FaceController {
    private static final String APP = "/api/app/assets/faces";
    private static final String ADMIN = "/api/admin/assets/faces";
    private static final String ACCESS = "hasRole('APP') or hasAuthority('face:manage')";
    private final FaceLibrary faces;
    private final DeviceConfigService configs;

    FaceController(FaceLibrary faces, DeviceConfigService configs) {
        this.faces = faces;
        this.configs = configs;
    }

    // The security filter already enforces separate JWT realms on the two prefixes.
    private Long owner(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_APP"))
                ? Long.valueOf(auth.getName()) : null;
    }

    @GetMapping({APP,ADMIN})
    @PreAuthorize(ACCESS)
    public FaceLibrary.FacePage list(Authentication auth, @RequestParam(defaultValue="1") @Positive int page,
                                     @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return faces.list(owner(auth),page,size);
    }

    @PostMapping(value={APP,ADMIN},consumes="application/json")
    @PreAuthorize(ACCESS)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required=true,description="tech.stackchan.face v1 JSON, ≤4096 bytes")
    public FaceLibrary.Asset create(Authentication auth, HttpServletRequest request) throws IOException {
        return faces.save(null,owner(auth),Long.parseLong(auth.getName()),request.getInputStream(),request.getRemoteAddr());
    }

    @PutMapping(value={APP+"/{id}",ADMIN+"/{id}"},consumes="application/json")
    @PreAuthorize(ACCESS)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required=true,description="tech.stackchan.face v1 JSON, ≤4096 bytes")
    public FaceLibrary.Asset edit(@PathVariable @Positive long id, Authentication auth, HttpServletRequest request) throws IOException {
        return faces.save(id,owner(auth),Long.parseLong(auth.getName()),request.getInputStream(),request.getRemoteAddr());
    }

    @DeleteMapping({APP+"/{id}",ADMIN+"/{id}"})
    @PreAuthorize(ACCESS)
    public void delete(@PathVariable @Positive long id, Authentication auth, HttpServletRequest request) {
        faces.delete(id,owner(auth),Long.parseLong(auth.getName()),request.getRemoteAddr());
    }

    record Review(@NotNull @Pattern(regexp="APPROVED|REJECTED") String status,
                  @NotNull @Pattern(regexp="[a-fA-F0-9]{64}") String sha256) {}

    @PostMapping(ADMIN+"/{id}/review")
    @PreAuthorize("hasAuthority('face:manage')")
    public void review(@PathVariable @Positive long id, @Valid @RequestBody Review review, Principal principal,
                       HttpServletRequest request) {
        faces.review(id,review.status(),review.sha256(),Long.parseLong(principal.getName()),request.getRemoteAddr());
    }

    record Apply(@Positive long assetId, @NotNull @PositiveOrZero Long version) {}

    @PostMapping("/api/app/devices/{deviceId}/face")
    public DeviceConfigService.Snapshot apply(@PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String deviceId,
            @Valid @RequestBody Apply apply, Principal principal, HttpServletRequest request) {
        long user = Long.parseLong(principal.getName());
        return configs.apply(deviceId,user,apply.assetId(),apply.version(),request.getRemoteAddr());
    }
}
