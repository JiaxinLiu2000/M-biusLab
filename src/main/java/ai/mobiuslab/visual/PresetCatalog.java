package ai.mobiuslab.visual;

import ai.mobiuslab.common.MobiusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The built-in animated icons in {@code classpath:visual/presets/<kind>-<name>.svg}. */
public final class PresetCatalog {

    /** Kind hint of the fallback icon. */
    public static final String GENERIC = "generic";

    /** Every shipped preset kind hint. */
    public static final List<String> KIND_HINTS = List.of("software:browser", "software:database",
            "software:terminal", "software:python", "software:vector-db", "software:knowledge-vault",
            "software:web-search", "hardware:gpu", "hardware:microscope", "hardware:pipette",
            "hardware:spectrophotometer", "hardware:thermal-cycler", "hardware:sensor", "hardware:robot-arm",
            "hardware:serial-device", "hardware:sequencer", "hardware:gene-analyzer", "hardware:qpcr",
            "hardware:stimulus-display", "hardware:two-photon", "hardware:ephys-amp", "agent:master", "agent:sub",
            "agent:referee", GENERIC);

    private static final Pattern TITLE = Pattern.compile("<title>([^<]*)</title>");

    /** One preset file. */
    public record Preset(String kindHint, String iconId, String name, String svg) {
    }

    /** Icon id of the preset for a kind hint, e.g. {@code preset-software-browser}. */
    public static String iconId(String kindHint) {
        return "preset-" + stem(kindHint);
    }

    /** Resource path of the preset for a kind hint. */
    public static String resourcePath(String kindHint) {
        return "visual/presets/" + stem(kindHint) + ".svg";
    }

    /** Loads every preset from the classpath. */
    public static List<Preset> load() {
        return KIND_HINTS.stream().map(PresetCatalog::loadOne).toList();
    }

    /** Loads one preset; NOT_FOUND when the file is missing. */
    public static Preset loadOne(String kindHint) {
        String path = resourcePath(kindHint);
        try (InputStream in = PresetCatalog.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw MobiusException.notFound("icon preset", path);
            }
            String svg = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Matcher m = TITLE.matcher(svg);
            return new Preset(kindHint, iconId(kindHint), m.find() ? m.group(1).strip() : kindHint, svg);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Lower-case file stem of a kind hint ({@code software:browser} -> {@code software-browser}). */
    static String stem(String kindHint) {
        return kindHint.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    private PresetCatalog() {
    }
}
