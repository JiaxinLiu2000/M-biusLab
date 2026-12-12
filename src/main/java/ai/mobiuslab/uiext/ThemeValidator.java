package ai.mobiuslab.uiext;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hard rules for theme and layout documents (frontend/DESIGN.md): allowlisted tokens only, any parseable colour
 * (hex/rgb()/hsl(), no url() or expressions), immutable semantic colours, text tokens (--ink, --ink-2, --muted,
 * --accent) on --surface with WCAG contrast &gt;= 4.5:1, bounded sizes and a layout that keeps the chat panel.
 * Every reason ends with a bracketed rule id.
 */
public final class ThemeValidator {

    /** Theme modes (light "paper", dark "ink"). */
    public static final List<String> MODES = List.of("paper", "ink");
    /** Colour tokens agents may change. */
    public static final Set<String> COLOR_TOKENS = Set.of("--surface", "--surface-2", "--surface-3", "--ink", "--ink-2",
            "--muted", "--line", "--line-strong", "--accent");
    /** Semantic colours; never changeable through proposals. */
    public static final Set<String> PROTECTED_TOKENS = Set.of("--warn", "--alert", "--ok");
    /** Text tokens that must stay legible on --surface. */
    public static final List<String> TEXT_TOKENS = List.of("--ink", "--ink-2", "--muted", "--accent");
    /** Minimum WCAG contrast of each text token on --surface (WCAG AA body text). */
    public static final double MIN_CONTRAST = 4.5;
    /** Layout panel ids that must stay in panelOrder. */
    public static final Set<String> CORE_PANELS = Set.of("chat");

    private static final Map<String, double[]> SIZE_TOKENS = new LinkedHashMap<>();
    private static final Pattern PX = Pattern.compile("^(\\d+(?:\\.\\d+)?)px$");
    private static final Pattern MS = Pattern.compile("^(\\d+)ms$");
    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");
    private static final Pattern HEX = Pattern.compile("^#([0-9a-f]{3,4}|[0-9a-f]{6}|[0-9a-f]{8})$");
    private static final Pattern FN = Pattern.compile("^(rgba?|hsla?)\\(([^)]*)\\)$");

    static {
        for (String r : List.of("--radius-chip", "--radius-control", "--radius-drawer")) {
            SIZE_TOKENS.put(r, new double[]{0, 12});
        }
        for (int i = 1; i <= 8; i++) {
            SIZE_TOKENS.put("--space-" + i, new double[]{0, 64});
        }
        for (String f : List.of("--fs-11", "--fs-12", "--fs-13", "--fs-15", "--fs-20", "--fs-28")) {
            SIZE_TOKENS.put(f, new double[]{10, 32});
        }
    }

    /** Motion duration tokens (ms, 0..600). */
    public static final Set<String> DURATION_TOKENS = Set.of("--dur-fast", "--dur-base", "--dur-slow");

    /** All allowlisted (agent-changeable) token names. */
    public static Set<String> allowedTokens() {
        Set<String> all = new HashSet<>(COLOR_TOKENS);
        all.addAll(SIZE_TOKENS.keySet());
        all.addAll(DURATION_TOKENS);
        return all;
    }

    /** Validates a theme patch shape: known modes, allowlisted names, no protected tokens. */
    public List<String> validateThemePatch(Map<String, Object> patch) {
        List<String> reasons = new ArrayList<>();
        if (patch == null || patch.isEmpty()) {
            reasons.add("theme patch is empty [theme.empty]");
            return reasons;
        }
        Set<String> allowed = allowedTokens();
        patch.forEach((mode, tokens) -> {
            if (!MODES.contains(mode)) {
                reasons.add("unknown theme mode '" + mode + "' (use paper or ink) [theme.mode]");
                return;
            }
            if (!(tokens instanceof Map<?, ?> m)) {
                reasons.add("mode " + mode + " must map token names to values [theme.shape]");
                return;
            }
            m.keySet().forEach(k -> {
                String name = String.valueOf(k);
                if (PROTECTED_TOKENS.contains(name)) {
                    reasons.add(name + " is a semantic colour and cannot be changed [theme.protected]");
                } else if (!allowed.contains(name)) {
                    reasons.add(name + " is not an allowlisted token [theme.token]");
                }
            });
        });
        return reasons;
    }

    /** Validates a full merged theme document (values, colour syntax, text/surface contrast). */
    public List<String> validateTheme(Map<String, Object> theme) {
        List<String> reasons = new ArrayList<>();
        for (String mode : MODES) {
            if (!(theme.get(mode) instanceof Map<?, ?> tokens)) {
                reasons.add("mode " + mode + " is missing [theme.shape]");
                continue;
            }
            tokens.forEach((k, v) -> {
                String name = String.valueOf(k);
                String value = v == null ? "" : String.valueOf(v).trim().toLowerCase(Locale.ROOT);
                if (COLOR_TOKENS.contains(name)) {
                    double[] rgba = parseColor(value);
                    if (rgba == null) {
                        reasons.add(mode + " " + name + ": '" + value + "' is not a colour [theme.color]");
                    }
                } else if (SIZE_TOKENS.containsKey(name)) {
                    Matcher px = PX.matcher(value);
                    double[] b = SIZE_TOKENS.get(name);
                    if (!px.matches() || Double.parseDouble(px.group(1)) < b[0] || Double.parseDouble(px.group(1)) > b[1]) {
                        reasons.add(mode + " " + name + ": '" + value + "' must be " + (int) b[0] + "-" + (int) b[1]
                                + "px [theme.size]");
                    }
                } else if (DURATION_TOKENS.contains(name)) {
                    Matcher ms = MS.matcher(value);
                    if (!ms.matches() || Integer.parseInt(ms.group(1)) > 600) {
                        reasons.add(mode + " " + name + ": '" + value + "' must be 0-600ms [theme.duration]");
                    }
                } else if (!PROTECTED_TOKENS.contains(name)) {
                    reasons.add(mode + " " + name + " is not an allowlisted token [theme.token]");
                }
            });
            double[] surface = parseColor(str(tokens.get("--surface")));
            for (String text : TEXT_TOKENS) {
                double[] fg = parseColor(str(tokens.get(text)));
                if (fg == null || surface == null) {
                    reasons.add(mode + " needs " + text + " and --surface colours [theme.contrast]");
                } else if (fg[3] < 1 || surface[3] < 1) {
                    reasons.add(mode + " " + text + " and --surface must be opaque [theme.opaque]");
                } else {
                    double c = contrast(fg, surface);
                    if (c < MIN_CONTRAST) {
                        reasons.add(String.format(Locale.ROOT, "%s %s on --surface contrast %.2f:1 is below %.1f:1"
                                + " [theme.contrast]", mode, text, c, MIN_CONTRAST));
                    }
                }
            }
        }
        return reasons;
    }

    /** Validates a layout patch and the merged layout. */
    public List<String> validateLayout(Map<String, Object> patch, Map<String, Object> merged) {
        List<String> reasons = new ArrayList<>();
        if (patch == null || patch.isEmpty()) {
            reasons.add("layout patch is empty [layout.empty]");
            return reasons;
        }
        for (String k : patch.keySet()) {
            if (!Set.of("panelOrder", "panels", "dockWidth", "canvasLayers").contains(k)) {
                reasons.add("unknown layout key '" + k + "' [layout.key]");
            }
        }
        List<String> order = ids(merged.get("panelOrder"), "panelOrder", 30, reasons);
        for (String core : CORE_PANELS) {
            if (order != null && !order.contains(core)) {
                reasons.add("core panel '" + core + "' must stay in panelOrder [layout.core-panel]");
            }
        }
        ids(merged.get("canvasLayers"), "canvasLayers", 12, reasons);
        Object panels = merged.get("panels");
        if (panels != null) {
            if (!(panels instanceof Map<?, ?> pm)) {
                reasons.add("panels must be an object [layout.panels]");
            } else {
                pm.forEach((id, st) -> {
                    if (!ID.matcher(String.valueOf(id)).matches()) {
                        reasons.add("panel id '" + id + "' is invalid [layout.id]");
                    }
                    if (!(st instanceof Map<?, ?> sm) || !sm.keySet().stream().allMatch("open"::equals)
                            || !(sm.get("open") instanceof Boolean)) {
                        reasons.add("panel '" + id + "' must be {\"open\": true|false} [layout.panels]");
                    }
                });
            }
        }
        Object w = merged.get("dockWidth");
        if (w != null && (!(w instanceof Number n) || n.intValue() < 240 || n.intValue() > 640)) {
            reasons.add("dockWidth must be 240-640 [layout.dock-width]");
        }
        return reasons;
    }

    private static List<String> ids(Object v, String field, int max, List<String> reasons) {
        if (v == null) {
            return null;
        }
        if (!(v instanceof List<?> list) || list.size() > max) {
            reasons.add(field + " must be a list of at most " + max + " ids [layout.list]");
            return null;
        }
        List<String> out = new ArrayList<>();
        for (Object o : list) {
            String s = String.valueOf(o);
            if (!ID.matcher(s).matches() || out.contains(s)) {
                reasons.add(field + " entry '" + s + "' is invalid or duplicated [layout.id]");
            }
            out.add(s);
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim().toLowerCase(Locale.ROOT);
    }

    /** Parses hex, rgb()/rgba(), hsl()/hsla(), white/black into {r,g,b,a} in 0..1; null when unparseable. */
    public static double[] parseColor(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        switch (v) {
            case "white" -> { return new double[]{1, 1, 1, 1}; }
            case "black" -> { return new double[]{0, 0, 0, 1}; }
            default -> { }
        }
        if (HEX.matcher(v).matches()) {
            String h = v.substring(1);
            if (h.length() <= 4) {
                StringBuilder sb = new StringBuilder();
                for (char c : h.toCharArray()) {
                    sb.append(c).append(c);
                }
                h = sb.toString();
            }
            double a = h.length() == 8 ? Integer.parseInt(h.substring(6, 8), 16) / 255.0 : 1;
            return new double[]{Integer.parseInt(h.substring(0, 2), 16) / 255.0,
                    Integer.parseInt(h.substring(2, 4), 16) / 255.0, Integer.parseInt(h.substring(4, 6), 16) / 255.0, a};
        }
        Matcher m = FN.matcher(v);
        if (!m.matches()) {
            return null;
        }
        String[] parts = m.group(2).replace("/", " ").replace(",", " ").trim().split("\\s+");
        if (parts.length != 3 && parts.length != 4) {
            return null;
        }
        try {
            double a = parts.length == 4 ? fraction(parts[3], 1) : 1;
            if (m.group(1).startsWith("rgb")) {
                return new double[]{fraction(parts[0], 255), fraction(parts[1], 255), fraction(parts[2], 255), a};
            }
            double h = Double.parseDouble(parts[0].replace("deg", "")) / 360.0;
            double s = fraction(parts[1], 100);
            double l = fraction(parts[2], 100);
            return hslToRgb(h, s, l, a);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** WCAG 2 contrast ratio of two opaque colours. */
    public static double contrast(double[] a, double[] b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(double[] c) {
        return 0.2126 * lin(c[0]) + 0.7152 * lin(c[1]) + 0.0722 * lin(c[2]);
    }

    private static double lin(double v) {
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static double fraction(String s, double scale) {
        double v = s.endsWith("%") ? Double.parseDouble(s.substring(0, s.length() - 1)) / 100.0
                : Double.parseDouble(s) / scale;
        if (v < 0 || v > 1) {
            throw new NumberFormatException("out of range: " + s);
        }
        return v;
    }

    private static double[] hslToRgb(double h, double s, double l, double a) {
        double q = l < 0.5 ? l * (1 + s) : l + s - l * s;
        double p = 2 * l - q;
        return new double[]{hue(p, q, h + 1.0 / 3), hue(p, q, h), hue(p, q, h - 1.0 / 3), a};
    }

    private static double hue(double p, double q, double t) {
        t = t - Math.floor(t);
        if (t < 1.0 / 6) {
            return p + (q - p) * 6 * t;
        }
        if (t < 0.5) {
            return q;
        }
        if (t < 2.0 / 3) {
            return p + (q - p) * (2.0 / 3 - t) * 6;
        }
        return p;
    }
}
