package com.xiaozhi.platform.device;

import com.xiaozhi.platform.device.DeviceMapper.Credential;
import com.xiaozhi.platform.device.DeviceMapper.Device;
import com.xiaozhi.platform.device.DeviceService.Issued;
import com.xiaozhi.platform.device.DeviceService.Operator;
import com.xiaozhi.platform.device.DeviceService.Page;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/devices")
@SecurityRequirement(name="bearer")
@PreAuthorize("hasAuthority('device:read')")
class DeviceController {
    record Registration(@NotNull @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String deviceId,
                        @NotBlank @Size(max=64) String model, @Size(max=128) String serialNo) {}
    record Metadata(@NotBlank @Size(max=64) String model, @Size(max=128) String serialNo) {}
    record Batch(@NotEmpty @Size(max=100) List<@NotNull @Valid Registration> devices) {}
    record Lifetime(@Min(1) @Max(3650) Integer validDays) {}
    record Rotation(@Min(1) @Max(3650) Integer validDays, @Min(0) @Max(3600) int graceSeconds) {}

    private final DeviceService devices;

    DeviceController(DeviceService devices) {
        this.devices = devices;
    }

    private Operator actor(Principal principal, HttpServletRequest request) {
        return new Operator(Long.parseLong(principal.getName()), request.getRemoteAddr());
    }

    @GetMapping
    public Page<Device> list(@RequestParam(defaultValue="") @Size(max=128) String q,
            @RequestParam(defaultValue="") @Pattern(regexp="|UNBOUND|BOUND|DISABLED") String status,
            @RequestParam(defaultValue="1") @Min(1) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return devices.list(q.trim(), status, page, size);
    }

    @GetMapping("/{id}")
    public Device get(@PathVariable @Positive long id) {
        return devices.get(id);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('device:write')")
    public Device register(@RequestBody @Valid Registration input, Principal principal, HttpServletRequest request) {
        return devices.register(List.of(input), actor(principal, request)).getFirst();
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('device:write')")
    public List<Device> batch(@RequestBody @Valid Batch input, Principal principal, HttpServletRequest request) {
        return devices.register(input.devices(), actor(principal, request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('device:write')")
    public Device update(@PathVariable @Positive long id, @RequestBody @Valid Metadata input,
                         Principal principal, HttpServletRequest request) {
        return devices.update(id, input, actor(principal, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('device:write')")
    public void remove(@PathVariable @Positive long id, Principal principal, HttpServletRequest request) {
        devices.remove(id, actor(principal, request));
    }

    @GetMapping("/{id}/credentials")
    public Page<Credential> credentials(@PathVariable @Positive long id,
            @RequestParam(defaultValue="1") @Min(1) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return devices.credentials(id, page, size);
    }

    @PostMapping("/{id}/credentials")
    @PreAuthorize("hasAuthority('credential:write')")
    public Issued issue(@PathVariable @Positive long id, @Valid @RequestBody(required=false) Lifetime input,
                        Principal principal, HttpServletRequest request) {
        int days = input == null || input.validDays() == null ? 365 : input.validDays();
        return devices.issue(id, null, days, 0, actor(principal, request));
    }

    @PostMapping("/{id}/credentials/{cid}/rotate")
    @PreAuthorize("hasAuthority('credential:write')")
    public Issued rotate(@PathVariable @Positive long id, @PathVariable @Positive long cid,
                         @Valid @RequestBody(required=false) Rotation input, Principal principal, HttpServletRequest request) {
        int days = input == null || input.validDays() == null ? 365 : input.validDays();
        return devices.issue(id, cid, days, input == null ? 0 : input.graceSeconds(), actor(principal, request));
    }

    @DeleteMapping("/{id}/credentials/{cid}")
    @PreAuthorize("hasAuthority('credential:write')")
    public void revoke(@PathVariable @Positive long id, @PathVariable @Positive long cid,
                       Principal principal, HttpServletRequest request) {
        devices.revoke(id, cid, actor(principal, request));
    }
}
