package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceSpec;
import com.fazecast.jSerialComm.SerialPort;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Instruments on a serial line (jSerialComm): {@code connection.port} and {@code connection.baud}; line
 * protocol {@code <command> <arg values...>\n} answered by one response line. Fails cleanly when the port is
 * missing. Callers serialize commands per device.
 */
public class SerialDriver implements DeviceDriver {

    /** Driver id. */
    public static final String ID = "serial";

    private volatile SerialPort port;
    private volatile DeviceSpec spec;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public synchronized void connect(DeviceSpec spec) {
        Object name = spec.connection().get("port");
        if (name == null || name.toString().isBlank()) {
            throw MobiusException.invalid("serial driver needs connection.port");
        }
        int baud = Integer.parseInt(String.valueOf(spec.connection().getOrDefault("baud", 9600)));
        SerialPort p;
        try {
            p = SerialPort.getCommPort(name.toString());
        } catch (RuntimeException e) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Serial port not found: " + name, e);
        }
        p.setComPortParameters(baud, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
        if (!p.openPort()) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Cannot open serial port " + name);
        }
        this.port = p;
        this.spec = spec;
    }

    @Override
    public synchronized Map<String, Object> execute(String command, Map<String, Object> args, Duration timeout) {
        SerialPort p = port;
        if (p == null || !p.isOpen()) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Serial port not open");
        }
        StringJoiner line = new StringJoiner(" ");
        line.add(command);
        for (DeviceSpec.ArgSpec a : spec.command(command).args()) {
            Object v = args.get(a.name());
            if (v != null) {
                line.add(String.valueOf(v).replaceAll("\\s", "_"));
            }
        }
        byte[] bytes = (line + "\n").getBytes(StandardCharsets.US_ASCII);
        p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING | SerialPort.TIMEOUT_WRITE_BLOCKING,
                (int) Math.min(Integer.MAX_VALUE, timeout.toMillis()), (int) Math.min(Integer.MAX_VALUE, timeout.toMillis()));
        if (p.writeBytes(bytes, bytes.length) != bytes.length) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Serial write failed");
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] one = new byte[1];
        while (System.nanoTime() < deadline) {
            int n = p.readBytes(one, 1);
            if (n == 1) {
                if (one[0] == '\n') {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("response", buf.toString(StandardCharsets.US_ASCII).trim());
                    return out;
                }
                if (buf.size() < 8192) {
                    buf.write(one[0]);
                }
            } else if (n < 0) {
                throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Serial read failed");
            }
        }
        throw new MobiusException(ErrorCode.TIMEOUT, "No serial response within " + timeout);
    }

    @Override
    public synchronized void disconnect() {
        if (port != null) {
            port.closePort();
            port = null;
        }
    }

    @Override
    public boolean healthy() {
        SerialPort p = port;
        return p != null && p.isOpen();
    }
}
