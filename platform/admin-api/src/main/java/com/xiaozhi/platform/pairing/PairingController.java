package com.xiaozhi.platform.pairing;

import com.xiaozhi.platform.ApiException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
class PairingController {
    private static final String DEVICE_ID = "[A-Za-z0-9_-]{1,64}";
    record Proof(@Pattern(regexp="[A-Za-z0-9_-]{43}") String token,
                 @Pattern(regexp="[0-9]{6}") String shortCode) {}

    private final PairingService service;

    PairingController(PairingService service) {
        this.service = service;
    }

    @PostMapping("/internal/devices/{deviceId}/pairing-sessions")
    @SecurityRequirement(name="gateway")
    public PairingService.Ticket create(@PathVariable @Pattern(regexp=DEVICE_ID) String deviceId,
                                        HttpServletRequest request) {
        return service.create(deviceId, request.getRemoteAddr());
    }

    @GetMapping("/internal/devices/{deviceId}/binding")
    @SecurityRequirement(name="gateway")
    public PairingService.BindingStatus status(@PathVariable @Pattern(regexp=DEVICE_ID) String deviceId) {
        return service.status(deviceId);
    }

    @PostMapping("/api/app/pairing/resolve")
    @SecurityRequirement(name="bearer")
    public PairingService.Preview resolve(@RequestBody @Valid Proof proof, Principal principal, HttpServletRequest request) {
        var result = service.verify(proof, Long.parseLong(principal.getName()), request.getRemoteAddr(), false);
        if (result == null) throw new ApiException(429, "PAIRING_EXHAUSTED", "尝试次数过多，请刷新设备上的配对码");
        return result;
    }

    @PostMapping("/api/app/pairing/confirm")
    @SecurityRequirement(name="bearer")
    public PairingService.Preview confirm(@RequestBody @Valid Proof proof, Principal principal, HttpServletRequest request) {
        return service.verify(proof, Long.parseLong(principal.getName()), request.getRemoteAddr(), true);
    }

    @GetMapping("/api/app/devices")
    @SecurityRequirement(name="bearer")
    public PairingService.OwnedPage devices(Principal principal, @RequestParam(defaultValue="1") @Min(1) int page,
                                            @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return service.devices(Long.parseLong(principal.getName()), page, size);
    }

    @GetMapping("/api/app/devices/{deviceId}")
    @SecurityRequirement(name="bearer")
    public PairingService.Detail detail(@PathVariable @Pattern(regexp=DEVICE_ID) String deviceId, Principal principal) {
        return service.detail(deviceId,Long.parseLong(principal.getName()));
    }

    @DeleteMapping("/api/app/devices/{deviceId}/binding")
    @SecurityRequirement(name="bearer")
    public void unbind(@PathVariable @Pattern(regexp=DEVICE_ID) String deviceId, Principal principal, HttpServletRequest request) {
        service.unbind(deviceId, Long.parseLong(principal.getName()), request.getRemoteAddr());
    }

    @PostMapping("/api/admin/devices/{id}/force-unbind")
    @SecurityRequirement(name="bearer")
    @PreAuthorize("hasAuthority('device:write')")
    public void forceUnbind(@PathVariable @Positive long id, @RequestParam(required=false) @Positive Long ownerId,
                            Principal principal, HttpServletRequest request) {
        service.forceUnbind(id, ownerId, Long.parseLong(principal.getName()), request.getRemoteAddr());
    }
}
