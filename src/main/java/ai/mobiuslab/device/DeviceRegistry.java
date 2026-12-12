package ai.mobiuslab.device;

import java.util.List;

/** Read view of registered devices for the canvas and other modules. */
public interface DeviceRegistry {

    /** All non-deleted devices, ordered by id. */
    List<DeviceInfo> list();

    /** One device; throws MobiusException(NOT_FOUND) when unknown. */
    DeviceInfo get(String deviceId);
}
