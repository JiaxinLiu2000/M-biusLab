package ai.mobiuslab.device;

import ai.mobiuslab.common.MobiusException;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Declarative description of a device: identity, driver, connection parameters and the command catalog
 * (the "hardware standard"). Commands outside the catalog and arguments outside their declared ranges are
 * rejected by {@link #validate} before any safety review or model call.
 *
 * @param id         stable device id
 * @param kind       HARDWARE | SOFTWARE | BROWSER | DATABASE | SERVICE
 * @param name       display name
 * @param driver     driver id (simulated, http, cli, serial)
 * @param type       instrument / software type used for icons, e.g. "spectrophotometer"
 * @param connection driver-specific connection parameters
 * @param commands   command catalog
 */
public record DeviceSpec(String id, String kind, String name, String driver, String type,
                         Map<String, Object> connection, List<CommandSpec> commands) {

    /** Allowed device kinds. */
    public static final Set<String> KINDS = Set.of("HARDWARE", "SOFTWARE", "BROWSER", "DATABASE", "SERVICE");

    /** Normalizes collections and validates the catalog shape. */
    public DeviceSpec {
        if (id == null || id.isBlank() || !id.matches("[A-Za-z0-9_.-]{1,80}")) {
            throw MobiusException.invalid("Device id must match [A-Za-z0-9_.-]{1,80}");
        }
        if (kind == null || !KINDS.contains(kind)) {
            throw MobiusException.invalid("Device kind must be one of " + KINDS);
        }
        if (driver == null || driver.isBlank()) {
            throw MobiusException.invalid("Device driver is required");
        }
        name = name == null || name.isBlank() ? id : name;
        connection = connection == null ? Map.of() : Map.copyOf(connection);
        commands = commands == null ? List.of() : List.copyOf(commands);
        Set<String> seen = new HashSet<>();
        for (CommandSpec c : commands) {
            if (!seen.add(c.name())) {
                throw MobiusException.invalid("Duplicate command " + c.name());
            }
        }
    }

    /** Catalog entry by name, or null. */
    public CommandSpec command(String name) {
        for (CommandSpec c : commands) {
            if (c.name().equals(name)) {
                return c;
            }
        }
        return null;
    }

    /**
     * Hard catalog/range check: returns normalized args (defaults applied) or throws VALIDATION when the
     * command is unknown, a required arg is missing, an unknown arg is passed, or a value is out of range.
     */
    public Map<String, Object> validate(String command, Map<String, Object> args) {
        CommandSpec c = command(command);
        if (c == null) {
            throw MobiusException.invalid("Command '" + command + "' is not in the catalog of device " + id);
        }
        Map<String, Object> in = args == null ? Map.of() : args;
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : in.keySet()) {
            if (c.arg(key) == null) {
                throw MobiusException.invalid("Unknown argument '" + key + "' for " + id + "." + command);
            }
        }
        for (ArgSpec a : c.args()) {
            Object v = in.get(a.name());
            if (v == null) {
                if (a.required()) {
                    throw MobiusException.invalid("Missing argument '" + a.name() + "' for " + id + "." + command);
                }
                continue;
            }
            out.put(a.name(), a.check(v));
        }
        return out;
    }

    /**
     * One catalog command.
     *
     * @param name        command name
     * @param description what it does
     * @param args        argument declarations
     * @param mutating    whether it changes device state (needs CONTROL scope + DEVICE_COMMAND review)
     * @param method      http driver: HTTP method
     * @param path        http driver: path template with {arg} placeholders
     * @param argv        cli driver: argument template tokens with {arg} placeholders
     */
    public record CommandSpec(String name, String description, List<ArgSpec> args, boolean mutating,
                              String method, String path, List<String> argv) {
        /** Validates the name and normalizes collections. */
        public CommandSpec {
            if (name == null || !name.matches("[A-Za-z0-9_]{1,80}")) {
                throw MobiusException.invalid("Command name must match [A-Za-z0-9_]{1,80}");
            }
            args = args == null ? List.of() : List.copyOf(args);
            argv = argv == null ? List.of() : List.copyOf(argv);
        }

        /** Simple command without driver templates. */
        public static CommandSpec of(String name, String description, boolean mutating, ArgSpec... args) {
            return new CommandSpec(name, description, List.of(args), mutating, null, null, null);
        }

        /** Declared argument by name, or null. */
        public ArgSpec arg(String argName) {
            for (ArgSpec a : args) {
                if (a.name().equals(argName)) {
                    return a;
                }
            }
            return null;
        }
    }

    /**
     * One command argument declaration.
     *
     * @param name     argument name
     * @param type     number | integer | string | boolean
     * @param min      inclusive lower bound for numbers
     * @param max      inclusive upper bound for numbers
     * @param values   allowed values for strings (empty = any, max 200 chars)
     * @param required whether the argument must be present
     */
    public record ArgSpec(String name, String type, Double min, Double max, List<String> values, boolean required) {
        /** Normalizes and validates the declaration. */
        public ArgSpec {
            Objects.requireNonNull(name, "name");
            type = type == null ? "string" : type;
            if (!Set.of("number", "integer", "string", "boolean").contains(type)) {
                throw MobiusException.invalid("Unsupported arg type " + type);
            }
            values = values == null ? List.of() : List.copyOf(values);
        }

        /** Required numeric argument with an inclusive range. */
        public static ArgSpec number(String name, double min, double max) {
            return new ArgSpec(name, "number", min, max, null, true);
        }

        /** Required string argument, optionally restricted to an enum. */
        public static ArgSpec string(String name, String... values) {
            return new ArgSpec(name, "string", null, null, List.of(values), true);
        }

        /** Coerces and range-checks one value; throws VALIDATION when it violates the declaration. */
        public Object check(Object v) {
            switch (type) {
                case "number", "integer" -> {
                    double d;
                    if (v instanceof Number n) {
                        d = n.doubleValue();
                    } else {
                        try {
                            d = Double.parseDouble(String.valueOf(v));
                        } catch (NumberFormatException e) {
                            throw MobiusException.invalid("Argument '" + name + "' must be a number");
                        }
                    }
                    if (Double.isNaN(d) || Double.isInfinite(d)) {
                        throw MobiusException.invalid("Argument '" + name + "' must be finite");
                    }
                    if ((min != null && d < min) || (max != null && d > max)) {
                        throw MobiusException.invalid("Argument '" + name + "'=" + d + " outside [" + min + ", " + max + "]");
                    }
                    if ("integer".equals(type)) {
                        if (d != Math.rint(d)) {
                            throw MobiusException.invalid("Argument '" + name + "' must be an integer");
                        }
                        return (long) d;
                    }
                    return d;
                }
                case "boolean" -> {
                    if (v instanceof Boolean b) {
                        return b;
                    }
                    String s = String.valueOf(v);
                    if (!s.equals("true") && !s.equals("false")) {
                        throw MobiusException.invalid("Argument '" + name + "' must be a boolean");
                    }
                    return Boolean.parseBoolean(s);
                }
                default -> {
                    String s = String.valueOf(v);
                    if (s.length() > 200) {
                        throw MobiusException.invalid("Argument '" + name + "' too long");
                    }
                    if (!values.isEmpty() && !values.contains(s)) {
                        throw MobiusException.invalid("Argument '" + name + "' must be one of " + values);
                    }
                    return s;
                }
            }
        }
    }
}
