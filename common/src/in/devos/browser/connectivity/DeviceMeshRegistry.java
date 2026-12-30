package in.devos.browser.connectivity;

import java.util.*;

/**
 * Registry of user-trusted devices (phones, tablets, PCs, self-hosted AI servers)
 * for browserOS Drop and remote inference routing. Supports instant trust revocation.
 */
public final class DeviceMeshRegistry {

    public enum DeviceType { PHONE, TABLET, DESKTOP, SERVER }

    public static final class Device {
        public final String id;
        public final String name;
        public final DeviceType type;
        public final String endpointUrl;
        public final boolean supportsFileTransfer;
        public final boolean supportsRemoteInference;
        public final List<String> models;
        public long lastSeenMs;
        public boolean trusted;

        public Device(String id, String name, DeviceType type, String endpointUrl,
                      boolean supportsFileTransfer, boolean supportsRemoteInference,
                      List<String> models, long lastSeenMs) {
            this.id = id;
            this.name = name == null ? id : name;
            this.type = type == null ? DeviceType.DESKTOP : type;
            this.endpointUrl = endpointUrl == null ? "" : endpointUrl;
            this.supportsFileTransfer = supportsFileTransfer;
            this.supportsRemoteInference = supportsRemoteInference;
            this.models = Collections.unmodifiableList(models == null ? Collections.emptyList() : new ArrayList<>(models));
            this.lastSeenMs = lastSeenMs;
            this.trusted = true;
        }
    }

    private final Map<String, Device> devices = new LinkedHashMap<>();

    public synchronized void pairDevice(Device device) {
        if (device == null || device.id == null || device.id.trim().isEmpty()) return;
        devices.put(device.id, device);
    }

    public synchronized boolean revokeTrust(String deviceId) {
        Device d = devices.get(deviceId);
        if (d == null) return false;
        d.trusted = false;
        return true;
    }

    public synchronized boolean removeDevice(String deviceId) {
        return devices.remove(deviceId) != null;
    }

    public synchronized List<Device> listTrusted() {
        List<Device> out = new ArrayList<>();
        for (Device d : devices.values()) {
            if (d.trusted) out.add(d);
        }
        return out;
    }

    public synchronized List<Device> listAll() {
        return Collections.unmodifiableList(new ArrayList<>(devices.values()));
    }
}
