package com.xiaozhi.platform.config;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Pattern;
import java.security.Principal;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
class DeviceConfigController {
    private static final String ID = "[A-Za-z0-9_-]{1,64}";
    private final DeviceConfigService service;

    DeviceConfigController(DeviceConfigService service) {
        this.service = service;
    }

    @GetMapping("/api/app/voices")
    @SecurityRequirement(name="bearer")
    List<String> voices() {
        return service.voices();
    }

    @GetMapping("/api/app/devices/{deviceId}/config")
    @SecurityRequirement(name="bearer")
    public DeviceConfigService.Snapshot get(@PathVariable @Pattern(regexp=ID) String deviceId, Principal principal) {
        return service.owned(deviceId, Long.parseLong(principal.getName()));
    }

    @PutMapping("/api/app/devices/{deviceId}/config")
    @SecurityRequirement(name="bearer")
    public DeviceConfigService.Snapshot put(@PathVariable @Pattern(regexp=ID) String deviceId, Principal principal,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content=@Content(schema=@Schema(implementation=DeviceConfigService.Snapshot.class)))
            @RequestBody JsonNode body,
            HttpServletRequest request) {
        return service.save(deviceId, Long.parseLong(principal.getName()), body, request.getRemoteAddr());
    }

    @GetMapping("/internal/devices/{deviceId}/config")
    @SecurityRequirement(name="gateway")
    public DeviceConfigService.GatewayConfig gateway(@PathVariable @Pattern(regexp=ID) String deviceId) {
        return service.gateway(deviceId);
    }
}
