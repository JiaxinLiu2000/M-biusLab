package ai.mobiuslab.device;

import java.util.Set;

/**
 * Summary of a device for the canvas.
 *
 * @param kind            HARDWARE | SOFTWARE | BROWSER | DATABASE | SERVICE
 * @param status          REGISTERED | CONNECTED | DISCONNECTED | ERROR
 * @param grantedAgentIds agents holding an unexpired GRANTED grant
 */
public record DeviceInfo(String id, String kind, String name, String driver, String status, String iconId,
                         Set<String> grantedAgentIds) {
}
