package ai.mobiuslab.device.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.device.DeviceCommand;
import ai.mobiuslab.device.DeviceGrant;
import ai.mobiuslab.device.DeviceInfo;
import ai.mobiuslab.device.DeviceService;
import ai.mobiuslab.device.DeviceSpec;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** REST API for devices, operation-right grants and device commands. */
@RestController
@RequestMapping("/api/devices")
public class DeviceController {

    private final DeviceService devices;

    /** Creates the controller. */
    public DeviceController(DeviceService devices) {
        this.devices = devices;
    }

    /** Access request body. */
    public record AccessBody(@NotBlank String agentId, DeviceGrant.Scope scope, String reason, String boardId) {
    }

    /** Command body. */
    public record CommandBody(@NotBlank String agentId, @NotBlank String command, Map<String, Object> args,
                              String commandId) {
    }

    /** Device detail: summary plus full spec. */
    public record DeviceDetail(DeviceInfo info, DeviceSpec spec) {
    }

    /** All devices. */
    @GetMapping
    public List<DeviceInfo> list() {
        return devices.list();
    }

    /** Registers (or updates) a device as the user. */
    @PostMapping
    public DeviceInfo register(@RequestBody DeviceSpec spec) {
        return devices.register(spec, Actor.USER);
    }

    /** One device with its spec. */
    @GetMapping("/{id}")
    public DeviceDetail get(@PathVariable String id) {
        return new DeviceDetail(devices.get(id), devices.spec(id));
    }

    /** Requests access for an agent (safety review, then user decision). */
    @PostMapping("/{id}/access")
    public DeviceGrant access(@PathVariable String id, @Valid @RequestBody AccessBody body) {
        return devices.requestAccess(id, body.agentId(), body.scope(), body.reason(), Actor.agent(body.agentId()),
                body.boardId());
    }

    /** One grant. */
    @GetMapping("/grants/{grantId}")
    public DeviceGrant grant(@PathVariable String grantId) {
        return devices.grant(grantId);
    }

    /** Applies an answered user decision to a pending grant (idempotent). */
    @PostMapping("/grants/{grantId}/resolve")
    public DeviceGrant resolve(@PathVariable String grantId) {
        return devices.resolve(grantId);
    }

    /** Revokes a grant as the user. */
    @PostMapping("/grants/{grantId}/revoke")
    public DeviceGrant revoke(@PathVariable String grantId) {
        return devices.revoke(grantId, Actor.USER);
    }

    /** Executes a command as an agent. */
    @PostMapping("/{id}/commands")
    public DeviceCommand execute(@PathVariable String id, @Valid @RequestBody CommandBody body) {
        return devices.execute(id, body.agentId(), body.command(), body.args(), body.commandId());
    }

    /** Command journal page, newest first; pass the last seq as cursor. */
    @GetMapping("/{id}/commands")
    public List<DeviceCommand> commands(@PathVariable String id, @RequestParam(defaultValue = "0") long cursor,
                                        @RequestParam(defaultValue = "50") int limit) {
        return devices.commands(id, cursor, limit);
    }
}
